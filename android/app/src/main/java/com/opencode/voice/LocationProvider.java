package com.opencode.voice;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Looper;

import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * One-shot location lookup for MCP tools.
 */
public final class LocationProvider {
    public static class Info {
        public double latitude;
        public double longitude;
        public String city = "";
        public String country = "";
        public float accuracy;

        public String describe() {
            StringBuilder out = new StringBuilder();
            out.append(String.format(Locale.ROOT, "Широта: %.5f, долгота: %.5f",
                    latitude, longitude));
            if (!city.isEmpty()) out.append("\nГород: ").append(city);
            if (!country.isEmpty()) out.append("\nСтрана: ").append(country);
            if (accuracy > 0) {
                out.append(String.format(Locale.ROOT, "\nТочность: %.0f м", accuracy));
            }
            return out.toString();
        }
    }

    private LocationProvider() {
    }

    public static Info get(Context context, long timeoutMs) throws Exception {
        boolean fine = ContextCompat.checkSelfPermission(context,
                Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        boolean coarse = ContextCompat.checkSelfPermission(context,
                Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        if (!fine && !coarse) {
            throw new Exception("нет разрешения на геоданные — разрешите доступ к местоположению");
        }
        LocationManager manager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        if (manager == null) throw new Exception("геолокация недоступна на устройстве");

        Location best = null;
        for (String provider : providers(manager)) {
            try {
                Location last = manager.getLastKnownLocation(provider);
                if (last != null && (best == null || last.getTime() > best.getTime())) {
                    best = last;
                }
            } catch (Exception ignored) {
                // provider not permitted
            }
        }
        if (best == null) {
            best = requestCurrent(manager, timeoutMs);
        }
        if (best == null) {
            throw new Exception("не удалось определить местоположение — проверьте GPS/сеть");
        }

        Info info = new Info();
        info.latitude = best.getLatitude();
        info.longitude = best.getLongitude();
        info.accuracy = best.getAccuracy();
        try {
            Geocoder geocoder = new Geocoder(context, Locale.getDefault());
            if (Geocoder.isPresent()) {
                List<Address> addresses = geocoder.getFromLocation(
                        info.latitude, info.longitude, 1);
                if (addresses != null && !addresses.isEmpty()) {
                    Address address = addresses.get(0);
                    info.city = firstNonEmpty(address.getLocality(),
                            address.getSubAdminArea(), address.getAdminArea());
                    info.country = firstNonEmpty(address.getCountryName(), "");
                }
            }
        } catch (Exception ignored) {
            // coordinates are still useful without reverse geocoding
        }
        return info;
    }

    private static List<String> providers(LocationManager manager) {
        ArrayList<String> result = new ArrayList<>();
        for (String provider : new String[]{LocationManager.NETWORK_PROVIDER,
                LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER}) {
            try {
                if (manager.getAllProviders().contains(provider) && manager.isProviderEnabled(provider)) {
                    result.add(provider);
                }
            } catch (Exception ignored) {
                // skip unavailable provider
            }
        }
        return result;
    }

    @SuppressLint("MissingPermission")
    private static Location requestCurrent(LocationManager manager, long timeoutMs) throws Exception {
        List<String> providers = providers(manager);
        if (providers.isEmpty()) return null;
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<Location> found = new AtomicReference<>();
        final ArrayList<Object> cleanups = new ArrayList<>();
        long waitMs = Math.max(2000, timeoutMs);

        for (String provider : providers) {
            try {
                if (Build.VERSION.SDK_INT >= 30) {
                    CancellationSignal signal = new CancellationSignal();
                    cleanups.add(signal);
                    manager.getCurrentLocation(provider, signal, command -> {
                        Thread thread = new Thread(command, "location-callback");
                        thread.setDaemon(true);
                        thread.start();
                    }, location -> {
                        if (location != null && found.compareAndSet(null, location)) {
                            latch.countDown();
                        }
                    });
                } else {
                    LocationListener listener = new LocationListener() {
                        @Override
                        public void onLocationChanged(Location location) {
                            if (location != null && found.compareAndSet(null, location)) {
                                latch.countDown();
                            }
                        }

                        @Override
                        public void onStatusChanged(String provider, int status, Bundle extras) {
                        }

                        @Override
                        public void onProviderEnabled(String provider) {
                        }

                        @Override
                        public void onProviderDisabled(String provider) {
                        }
                    };
                    manager.requestSingleUpdate(provider, listener, Looper.getMainLooper());
                    cleanups.add(new Object[]{provider, listener});
                }
            } catch (Exception ignored) {
                // try next provider
            }
        }
        try {
            latch.await(waitMs, TimeUnit.MILLISECONDS);
        } finally {
            for (Object cleanup : cleanups) {
                try {
                    if (cleanup instanceof CancellationSignal) {
                        ((CancellationSignal) cleanup).cancel();
                    } else if (cleanup instanceof Object[]) {
                        Object[] item = (Object[]) cleanup;
                        manager.removeUpdates((LocationListener) item[1]);
                    }
                } catch (Exception ignored) {
                    // already cleaned
                }
            }
        }
        return found.get();
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) return value.trim();
        }
        return "";
    }
}
