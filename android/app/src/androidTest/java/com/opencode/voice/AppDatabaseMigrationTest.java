package com.opencode.voice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

@RunWith(AndroidJUnit4.class)
public class AppDatabaseMigrationTest {
    private Context context;
    private String databaseName;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        databaseName = "migration_test_" + System.nanoTime() + ".db";
        context.deleteDatabase(databaseName);
    }

    @After
    public void tearDown() {
        context.deleteDatabase(databaseName);
    }

    @Test
    public void migratesVersionOneToCurrent() {
        createVersionOneDatabase();
        AppDatabase database = AppDatabase.get(context, databaseName);
        SQLiteDatabase db = database.getWritableDatabase();
        assertEquals(8, db.getVersion());
        assertTable(db, "grants");
        assertTable(db, "permission_rules");
        assertTable(db, "permission_requests");
        assertTable(db, "question_requests");
        assertTable(db, "tool_calls");
        assertTable(db, "terminal_runs");
        assertColumn(db, "messages", "attachments_json");

        List<ChatStore.Session> sessions = database.loadSessions();
        assertEquals(1, sessions.size());
        assertFalse(sessions.get(0).hidden);
        assertEquals(1, sessions.get(0).messages.size());
        assertEquals("hello", sessions.get(0).messages.get(0).content);
        assertTrue(database.loadRules().isEmpty());
        assertTrue(database.loadGrants().isEmpty());
        database.close();
    }


    @Test
    public void rowLevelAppendsAreNotLost() throws Exception {
        AppDatabase database = AppDatabase.get(context, databaseName);
        ChatStore.Session session = new ChatStore.Session("s_concurrent", "Concurrent");
        database.insertSession(session);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        Future<?> first = pool.submit(() -> {
            await(start);
            for (int i = 0; i < 20; i++) {
                database.appendMessage(session.id,
                        new ChatStore.Message("user", "a" + i, System.currentTimeMillis()));
            }
        });
        Future<?> second = pool.submit(() -> {
            await(start);
            for (int i = 0; i < 20; i++) {
                database.appendMessage(session.id,
                        new ChatStore.Message("assistant", "b" + i, System.currentTimeMillis()));
            }
        });
        start.countDown();
        first.get();
        second.get();
        pool.shutdownNow();

        ChatStore.Session loaded = database.loadSession(session.id);
        assertNotNull(loaded);
        assertEquals(40, loaded.messages.size());
        assertEquals(40, loaded.messageCount);
        database.close();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void createVersionOneDatabase() {
        SQLiteDatabase db = context.openOrCreateDatabase(databaseName,
                Context.MODE_PRIVATE, null);
        db.setVersion(1);
        db.execSQL("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT)");
        db.execSQL("CREATE TABLE sessions ("
                + "id TEXT PRIMARY KEY, position INTEGER NOT NULL,"
                + "title TEXT, preview TEXT, message_count INTEGER,"
                + "created_at INTEGER, updated_at INTEGER, loaded INTEGER,"
                + "summary TEXT, summary_up_to INTEGER)");
        db.execSQL("CREATE TABLE messages ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, session_id TEXT NOT NULL,"
                + "position INTEGER NOT NULL, role TEXT, content TEXT, created_at INTEGER,"
                + "attachment_uri TEXT, attachment_name TEXT, attachment_mime TEXT,"
                + "agent_run_id TEXT)");
        db.execSQL("INSERT INTO sessions(id,position,title,preview,message_count,"
                + "created_at,updated_at,loaded,summary,summary_up_to)"
                + " VALUES('s1',0,'Test','hello',1,1,2,1,'',0)");
        db.execSQL("INSERT INTO messages(session_id,position,role,content,created_at)"
                + " VALUES('s1',0,'user','hello',1)");
        db.close();
    }

    private void assertTable(SQLiteDatabase db, String name) {
        try (Cursor cursor = db.rawQuery("SELECT name FROM sqlite_master"
                + " WHERE type='table' AND name=?", new String[]{name})) {
            assertTrue(name, cursor.moveToFirst());
        }
    }

    private void assertColumn(SQLiteDatabase db, String table, String column) {
        try (Cursor cursor = db.rawQuery("PRAGMA table_info(" + table + ")", null)) {
            boolean found = false;
            while (cursor.moveToNext()) {
                if (column.equals(cursor.getString(cursor.getColumnIndexOrThrow("name")))) {
                    found = true;
                    break;
                }
            }
            assertTrue(table + "." + column, found);
        }
    }
}
