// Copyright 2026 Courville Software
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//      http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.archos.filecorelibrary.samba;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.archos.filecorelibrary.samba.NetworkCredentialsDatabase.Credential;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** Credential selection through the public lookup, across entry point spellings. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24, 34})
public class NetworkCredentialsDatabaseLookupTest {

    private NetworkCredentialsDatabase db;

    @Before
    public void setUp() {
        db = new NetworkCredentialsDatabase();
    }

    private void add(String user, String uri) {
        db.addCredential(new Credential(user, "pass", uri, "", true));
    }

    private String userFor(String uri) {
        Credential cred = db.getCredential(uri);
        return cred == null ? null : cred.getUsername();
    }

    @Test
    public void folderCredentialWinsOverRootAcrossPortSpellings() {
        add("root", "webdav://[::1]/");
        add("movies", "webdav://[::1]:80/movies/");
        assertEquals("movies", userFor("webdav://[::1]/movies/title"));
        assertEquals("movies", userFor("webdav://[0:0::1]:80/movies/"));
        assertEquals("root", userFor("webdav://[::1]/music/"));
        assertEquals("root", userFor("webdav://[::1]/moviesbis/"));
    }

    @Test
    public void pastedShortcutFindsFormCredential() {
        // server form key: canonical host, explicit default port, unencoded path
        add("form", "webdav://[200:db8::1]:8080/My Movies/");
        assertEquals("form", userFor("webdav://[0200:0db8:0:0:0:0:0:1]:8080/My%20Movies/film.mkv"));
        assertNull(userFor("webdav://[200:db8::1]/My%20Movies/"));
        add("ftp", "ftp://[200:db8::1]:21/");
        assertEquals("ftp", userFor("ftp://[200:db8::1]/pub/"));
    }

    @Test
    public void encodedSlashIsNotAFolderBoundary() {
        add("ab", "webdav://nas/a%2Fb/");
        assertNull(userFor("webdav://nas/a/b/c"));
        assertEquals("ab", userFor("webdav://nas/a%2Fb/c"));
    }

    @Test
    public void reenteredCredentialSupersedesEquivalentSpelling() {
        add("old", "ftp://nas%3A21/Movies/");
        add("new", "ftp://nas:21/Movies/");
        assertEquals("new", userFor("ftp://nas:21/Movies/film.mkv"));
        assertEquals("new", userFor("ftp://nas/Movies/"));
        add("other", "ftp://nas:21/Music/");
        assertEquals("other", userFor("ftp://nas/Music/a.mp3"));
        assertEquals("new", userFor("ftp://nas/Movies/"));
    }

    @Test
    public void reenteredCredentialSupersedesAfterReload() {
        android.content.Context context = androidx.test.core.app.ApplicationProvider.getApplicationContext();
        db.loadCredentials(context);
        db.saveCredential(new Credential("old", "pass", "ftp://nas%3A21/Movies/", "", false));
        db.saveCredential(new Credential("new", "pass", "ftp://nas:21/Movies/", "", false));
        assertEquals("new", userFor("ftp://nas:21/Movies/film.mkv"));
        NetworkCredentialsDatabase reloaded = new NetworkCredentialsDatabase();
        reloaded.loadCredentials(context);
        assertEquals("new", reloaded.getCredential("ftp://nas:21/Movies/film.mkv").getUsername());
        assertEquals(1, reloaded.getAllPersistentCredentials().size());
    }

    @Test
    public void savingAfterTemporaryUseReplacesStoredRow() {
        android.content.Context context = androidx.test.core.app.ApplicationProvider.getApplicationContext();
        db.loadCredentials(context);
        db.saveCredential(new Credential("old", "pass", "ftp://nas%3A21/Movies/", "", false));
        // temporary login first: replaces the old spelling in memory only
        db.addCredential(new Credential("temp", "pass", "ftp://nas:21/Movies/", "", true));
        db.saveCredential(new Credential("new", "pass", "ftp://nas:21/Movies/", "", false));
        NetworkCredentialsDatabase reloaded = new NetworkCredentialsDatabase();
        reloaded.loadCredentials(context);
        assertEquals("new", reloaded.getCredential("ftp://nas:21/Movies/film.mkv").getUsername());
        assertEquals(1, reloaded.getAllPersistentCredentials().size());
    }

    @Test
    public void temporaryLoginBeforeLoadingSurvivesOlderSavedRow() {
        android.content.Context context = androidx.test.core.app.ApplicationProvider.getApplicationContext();
        db.loadCredentials(context);
        db.saveCredential(new Credential("saved", "pass", "webdav://[::1]:80/Movies/", "", false));
        db.saveCredential(new Credential("music", "pass", "webdav://[::1]/Music/", "", false));
        NetworkCredentialsDatabase startup = new NetworkCredentialsDatabase();
        startup.addCredential(new Credential("temp", "pass", "webdav://[::1]/Movies/", "", true));
        assertEquals("temp", startup.getCredential("webdav://[::1]/Movies/film.mkv").getUsername());
        startup.loadCredentials(context);
        assertEquals("temp", startup.getCredential("webdav://[::1]/Movies/film.mkv").getUsername());
        assertEquals("temp", startup.getCredential("webdav://[::1]:80/Movies/film.mkv").getUsername());
        // rows for other folders still load
        assertEquals("music", startup.getCredential("webdav://[::1]/Music/a.mp3").getUsername());
    }

    // Robolectric does not deliver FileObserver events: signal the change the observer would report
    private static void legacySettingsChanged() {
        try {
            java.lang.reflect.Field checkerField = SambaConfigurationCache.class.getDeclaredField("mChecker");
            checkerField.setAccessible(true);
            Object checker = checkerField.get(SambaConfigurationCache.INSTANCE);
            java.lang.reflect.Field changed = checker.getClass().getDeclaredField("mHasChanged");
            changed.setAccessible(true);
            ((java.util.concurrent.atomic.AtomicBoolean) changed.get(checker)).set(true);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    public void temporaryLoginBeforeLoadingSurvivesLegacySmbImport() {
        android.content.Context context = androidx.test.core.app.ApplicationProvider.getApplicationContext();
        new java.io.File(SambaConfiguration.configFile).getParentFile().mkdirs();
        SambaSingleSetting legacy = new SambaSingleSetting("nas", "Movies");
        legacy.setUsername("legacy");
        legacy.setPassword("pass");
        SambaConfiguration.setSingleSetting(legacy);
        legacySettingsChanged();
        assertEquals(1, SambaConfiguration.getSingleSettingList().size());
        db.addCredential(new Credential("temp", "pass", "smb://nas:445/Movies/", "", true));
        db.loadCredentials(context);
        legacySettingsChanged();
        assertTrue(SambaConfiguration.getSingleSettingList().isEmpty());
        assertEquals("temp", userFor("smb://nas:445/Movies/film.mkv"));
        assertEquals("temp", userFor("smb://nas/Movies/film.mkv"));
        // the migrated account is still persisted for the next start
        NetworkCredentialsDatabase reloaded = new NetworkCredentialsDatabase();
        reloaded.loadCredentials(context);
        assertEquals("legacy", reloaded.getCredential("smb://nas/Movies/film.mkv").getUsername());
    }

    @Test
    public void legacySmbImportKeepsSavedAccountUnderOtherSpelling() {
        android.content.Context context = androidx.test.core.app.ApplicationProvider.getApplicationContext();
        db.loadCredentials(context);
        db.saveCredential(new Credential("saved", "pass", "smb://nas:445/Movies/", "", false));
        new java.io.File(SambaConfiguration.configFile).getParentFile().mkdirs();
        SambaSingleSetting legacy = new SambaSingleSetting("nas", "Movies");
        legacy.setUsername("legacy");
        legacy.setPassword("pass");
        SambaConfiguration.setSingleSetting(legacy);
        legacySettingsChanged();
        NetworkCredentialsDatabase upgraded = new NetworkCredentialsDatabase();
        upgraded.loadCredentials(context);
        legacySettingsChanged();
        assertTrue(SambaConfiguration.getSingleSettingList().isEmpty());
        assertEquals("saved", upgraded.getCredential("smb://nas:445/Movies/").getUsername());
        assertEquals("legacy", upgraded.getCredential("smb://nas/Movies").getUsername());
        NetworkCredentialsDatabase restarted = new NetworkCredentialsDatabase();
        restarted.loadCredentials(context);
        assertEquals("saved", restarted.getCredential("smb://nas:445/Movies/").getUsername());
        assertEquals("legacy", restarted.getCredential("smb://nas/Movies").getUsername());
        assertEquals(2, restarted.getAllPersistentCredentials().size());
        // a later save by the user still replaces both spellings
        restarted.saveCredential(new Credential("new", "pass", "smb://nas/Movies/", "", false));
        NetworkCredentialsDatabase again = new NetworkCredentialsDatabase();
        again.loadCredentials(context);
        assertEquals("new", again.getCredential("smb://nas:445/Movies/").getUsername());
        assertEquals(1, again.getAllPersistentCredentials().size());
    }

    @Test
    public void trailingSlashSpellingsReplaceEachOtherInBothOrders() {
        android.content.Context context = androidx.test.core.app.ApplicationProvider.getApplicationContext();
        db.loadCredentials(context);
        db.saveCredential(new Credential("music", "pass", "ftp://nas/Music/", "", false));
        db.saveCredential(new Credential("slash", "pass", "ftp://nas/Movies/", "", false));
        db.saveCredential(new Credential("noslash", "pass", "ftp://nas/Movies", "", false));
        NetworkCredentialsDatabase reloaded = new NetworkCredentialsDatabase();
        reloaded.loadCredentials(context);
        assertEquals("noslash", reloaded.getCredential("ftp://nas/Movies/film.mkv").getUsername());
        db.saveCredential(new Credential("slash2", "pass", "ftp://nas:21/Movies/", "", false));
        reloaded = new NetworkCredentialsDatabase();
        reloaded.loadCredentials(context);
        assertEquals("slash2", reloaded.getCredential("ftp://nas/Movies").getUsername());
        assertEquals("music", reloaded.getCredential("ftp://nas/Music/a.mp3").getUsername());
        assertEquals(2, reloaded.getAllPersistentCredentials().size());
    }

    @Test
    public void upgradedDuplicateSpellingsFollowTheRequestedUri() throws Exception {
        android.content.Context context = androidx.test.core.app.ApplicationProvider.getApplicationContext();
        db.loadCredentials(context); // creates the schema
        // rows an older version could store side by side for the same folder
        seedLegacyRows(context, new String[][]{{"encoded", "ftp://nas%3A21/Movies/"}, {"plain", "ftp://nas:21/Movies/"}});
        for (int i = 0; i < 2; i++) {
            NetworkCredentialsDatabase upgraded = new NetworkCredentialsDatabase();
            upgraded.loadCredentials(context);
            assertEquals(2, upgraded.getAllPersistentCredentials().size());
            assertEquals("plain", upgraded.getCredential("ftp://nas:21/Movies/").getUsername());
            assertEquals("plain", upgraded.getCredential("ftp://nas:21/Movies/film.mkv").getUsername());
            assertEquals("encoded", upgraded.getCredential("ftp://nas%3A21/Movies/").getUsername());
            assertEquals("encoded", upgraded.getCredential("ftp://nas%3A21/Movies/film.mkv").getUsername());
            // other spellings resolve deterministically, still to a folder credential
            assertEquals("encoded", upgraded.getCredential("ftp://nas/Movies/film.mkv").getUsername());
        }
    }

    // rows an older version could store side by side, written straight to SQLite
    private static void seedLegacyRows(android.content.Context context, String[][] rows) throws Exception {
        java.lang.reflect.Method encrypt = NetworkCredentialsDatabase.class.getDeclaredMethod("encrypt", String.class);
        encrypt.setAccessible(true);
        try (android.database.sqlite.SQLiteDatabase sql = android.database.sqlite.SQLiteDatabase.openDatabase(
                context.getDatabasePath("credentials_db").getPath(), null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE)) {
            for (String[] row : rows) {
                android.content.ContentValues cv = new android.content.ContentValues();
                cv.put("path", row[1]);
                cv.put("username", row[0]);
                cv.put("domain", "");
                cv.put("password", (String) encrypt.invoke(null, "pass"));
                sql.insert("credentials_table", null, cv);
            }
        }
    }

    @Test
    public void exactLegacySpellingWinsOverTrailingSlashVariant() throws Exception {
        android.content.Context context = androidx.test.core.app.ApplicationProvider.getApplicationContext();
        db.loadCredentials(context);
        seedLegacyRows(context, new String[][]{{"noslash", "ftp://nas/Movies"}, {"slash", "ftp://nas/Movies/"}});
        NetworkCredentialsDatabase upgraded = new NetworkCredentialsDatabase();
        upgraded.loadCredentials(context);
        assertEquals("slash", upgraded.getCredential("ftp://nas/Movies/").getUsername());
        assertEquals("noslash", upgraded.getCredential("ftp://nas/Movies").getUsername());
        assertEquals("noslash", upgraded.getCredential("ftp://nas/Movies/film.mkv").getUsername());
    }

    private static java.lang.reflect.Field credentialsField() throws Exception {
        java.lang.reflect.Field field = NetworkCredentialsDatabase.class.getDeclaredField("mCredentials");
        field.setAccessible(true);
        return field;
    }

    @Test
    public void readerPausedMidScanNeverReturnsParent() throws Exception {
        add("root", "ftp://nas/");
        add("old", "ftp://nas%3A21/Movies/");
        add("zz", "ftp://other/");
        java.util.concurrent.CountDownLatch readerPaused = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch resumeReader = new java.util.concurrent.CountDownLatch(1);
        Thread[] reader = new Thread[1];
        java.util.concurrent.ConcurrentHashMap<String, Credential> spy = new java.util.concurrent.ConcurrentHashMap<String, Credential>() {
            @Override
            public java.util.Collection<Credential> values() {
                java.util.Collection<Credential> values = super.values();
                if (Thread.currentThread() != reader[0]) return values;
                return new java.util.AbstractCollection<Credential>() {
                    @Override
                    public java.util.Iterator<Credential> iterator() {
                        java.util.Iterator<Credential> it = values.iterator();
                        return new java.util.Iterator<Credential>() {
                            boolean paused;
                            @Override
                            public boolean hasNext() { return it.hasNext(); }
                            @Override
                            public Credential next() {
                                Credential c = it.next();
                                if (!paused) {
                                    paused = true;
                                    readerPaused.countDown();
                                    try { resumeReader.await(5, java.util.concurrent.TimeUnit.SECONDS); }
                                    catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                                }
                                return c;
                            }
                        };
                    }
                    @Override
                    public int size() { return values.size(); }
                };
            }
        };
        java.lang.reflect.Field field = credentialsField();
        @SuppressWarnings("unchecked")
        java.util.Map<String, Credential> current = (java.util.Map<String, Credential>) field.get(db);
        spy.putAll(current);
        field.set(db, spy);
        String[] readerResult = new String[1];
        reader[0] = new Thread(() -> readerResult[0] = userFor("ftp://nas/Movies/film.mkv"));
        reader[0].start();
        org.junit.Assert.assertTrue(readerPaused.await(5, java.util.concurrent.TimeUnit.SECONDS));
        Thread writer = new Thread(() -> add("new", "ftp://nas:21/Movies/"));
        writer.start();
        writer.join(300); // the replacement waits for the reader's lock
        org.junit.Assert.assertTrue("replacement must not run during a lookup", writer.isAlive());
        resumeReader.countDown();
        reader[0].join(5000);
        writer.join(5000);
        assertEquals("old", readerResult[0]);
        assertEquals("new", userFor("ftp://nas/Movies/film.mkv"));
    }

    @Test
    public void overlappingReplacementsKeepAFolderCredential() throws Exception {
        add("root", "ftp://nas/");
        add("old", "ftp://nas/Movies/");
        // without serialization both writers insert, then each removes the other's entry
        java.util.concurrent.CyclicBarrier bothInserted = new java.util.concurrent.CyclicBarrier(2);
        java.util.concurrent.ConcurrentHashMap<String, Credential> spy = new java.util.concurrent.ConcurrentHashMap<String, Credential>() {
            @Override
            public Credential put(String k, Credential v) {
                Credential previous = super.put(k, v);
                if (k.contains("Movies")) {
                    try { bothInserted.await(300, java.util.concurrent.TimeUnit.MILLISECONDS); }
                    catch (Exception e) { /* serialized writers never meet here */ }
                }
                return previous;
            }
        };
        java.lang.reflect.Field field = credentialsField();
        @SuppressWarnings("unchecked")
        java.util.Map<String, Credential> current = (java.util.Map<String, Credential>) field.get(db);
        spy.putAll(current);
        field.set(db, spy);
        Thread first = new Thread(() -> add("first", "ftp://nas%3A21/Movies/"));
        Thread second = new Thread(() -> add("second", "ftp://nas:21/Movies"));
        first.start();
        second.start();
        first.join(5000);
        second.join(5000);
        String user = userFor("ftp://nas/Movies/film.mkv");
        org.junit.Assert.assertTrue("folder credential lost: " + user, "first".equals(user) || "second".equals(user));
        int folderEntries = 0;
        for (String k : spy.keySet()) if (k.contains("Movies")) folderEntries++;
        assertEquals(1, folderEntries);
    }

    @Test
    public void lookupDuringReplacementNeverFallsBackToParent() throws Exception {
        add("root", "ftp://nas/");
        add("old", "ftp://nas%3A21/Movies/");
        java.util.List<String> seen = new java.util.ArrayList<>();
        java.util.concurrent.ConcurrentHashMap<String, Credential> spy = new java.util.concurrent.ConcurrentHashMap<String, Credential>() {
            @Override
            public Credential remove(Object k) {
                seen.add(userFor("ftp://nas/Movies/film.mkv")); // a reader interleaved with the update
                return super.remove(k);
            }
            @Override
            public Credential put(String k, Credential v) {
                seen.add(userFor("ftp://nas/Movies/film.mkv"));
                return super.put(k, v);
            }
        };
        java.lang.reflect.Field field = NetworkCredentialsDatabase.class.getDeclaredField("mCredentials");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        java.util.Map<String, Credential> current = (java.util.Map<String, Credential>) field.get(db);
        spy.putAll(current);
        field.set(db, spy);
        seen.clear();
        add("new", "ftp://nas:21/Movies/");
        assertEquals("new", userFor("ftp://nas/Movies/film.mkv"));
        assertEquals(false, seen.isEmpty());
        for (String user : seen) assertEquals(true, "old".equals(user) || "new".equals(user));
    }

    @Test
    public void literalHashFolderDoesNotWidenScope() {
        // key built by the server form from the folder "/Films/#Archive/"
        add("archive", "webdav://nas/Films/%23Archive/");
        assertEquals("archive", userFor("webdav://nas/Films/%23Archive/a.mkv"));
        assertNull(userFor("webdav://nas/Films/Other/"));
        // raw key stored by older versions keeps the same narrow scope
        add("raw", "webdav://nas2/Films/#Archive/");
        assertEquals("raw", userFor("webdav://nas2/Films/%23Archive/a.mkv"));
        assertNull(userFor("webdav://nas2/Films/Other/"));
    }

    @Test
    public void legacyKeysStillMatchOrAreIgnored() {
        add("encoded", "ftp://nas.lan%3A2121/");
        assertEquals("encoded", userFor("ftp://nas.lan:2121/dir/"));
        add("host", "smb://NAS/share");
        assertEquals("host", userFor("smb://nas:445/share/sub"));
        // an unbracketed IPv6 key saved by older versions is never returned, even on exact match
        add("broken", "webdav://200:db8::1:8080/");
        assertNull(userFor("webdav://200:db8::1:8080/"));
        assertNull(userFor("webdav://[200:db8::1]:8080/"));
    }
}
