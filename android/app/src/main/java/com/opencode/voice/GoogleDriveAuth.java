package com.opencode.voice;

import android.accounts.Account;
import android.content.Context;

import com.google.android.gms.auth.GoogleAuthUtil;
import com.google.android.gms.auth.api.signin.GoogleSignIn;
import com.google.android.gms.auth.api.signin.GoogleSignInClient;
import com.google.android.gms.auth.api.signin.GoogleSignInOptions;
import com.google.android.gms.common.api.Scope;

/** Google Sign-In and short-lived access tokens for the Drive MCP server. */
public final class GoogleDriveAuth {
    public static final String SCOPE_DRIVE_READONLY =
            "https://www.googleapis.com/auth/drive.readonly";
    public static final String SCOPE_DRIVE_FILE =
            "https://www.googleapis.com/auth/drive.file";

    private static final String OAUTH_SCOPE =
            "oauth2:" + SCOPE_DRIVE_READONLY + " " + SCOPE_DRIVE_FILE;

    private GoogleDriveAuth() {
    }

    public static GoogleSignInClient client(Context context) {
        GoogleSignInOptions options = new GoogleSignInOptions.Builder(
                GoogleSignInOptions.DEFAULT_SIGN_IN)
                .requestEmail()
                .requestScopes(new Scope(SCOPE_DRIVE_READONLY),
                        new Scope(SCOPE_DRIVE_FILE))
                .build();
        return GoogleSignIn.getClient(context.getApplicationContext(), options);
    }

    public static String token(Context context, String email) throws Exception {
        if (email == null || email.isEmpty()) {
            throw new IllegalStateException("аккаунт Google не подключён");
        }
        Account account = new Account(email, "com.google");
        return GoogleAuthUtil.getToken(context.getApplicationContext(), account, OAUTH_SCOPE);
    }
}
