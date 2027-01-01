// Copyright 2026 Courville Software
// SPDX-License-Identifier: Apache-2.0

package com.archos.filecorelibrary.jcifs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import com.archos.filecorelibrary.NetworkInitialization;
import com.archos.filecorelibrary.samba.NetworkCredentialsDatabase;

import org.codelibs.jcifs.smb.Configuration;
import org.codelibs.jcifs.smb.DialectVersion;
import org.codelibs.jcifs.smb.ResolverType;
import org.codelibs.jcifs.smb.impl.NtlmPasswordAuthenticator;
import org.codelibs.jcifs.smb.impl.SmbFile;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.DataInputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

public abstract class JcifsConfigurationChecks {
    private SharedPreferences prefs;
    private static final String SHARE = "smb://nas.invalid:1445/Movies/";

    @Before
    public void setUp() {
        Context context = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(context);
        JcifsUtils.getInstance(context);
    }

    @After
    public void resetPreferences() {
        prefs.edit().remove("pref_smb_resolv").remove("pref_smbv2").apply();
        JcifsUtils.notifyPrefChange();
    }

    @Test
    public void profilesPreserveLegacyServerWorkarounds() {
        Configuration mixed = JcifsUtils.getBaseContext(true).getConfig();
        Configuration legacy = JcifsUtils.getBaseContext(false).getConfig();
        Configuration smb2 = JcifsUtils.getBaseContextOnly(true).getConfig();
        Configuration smb1 = JcifsUtils.getBaseContextOnly(false).getConfig();
        for (Configuration config : Arrays.asList(mixed, legacy, smb2, smb1)) {
            boolean direct = config == smb2;
            boolean modern = direct || config == mixed;
            assertEquals(direct ? DialectVersion.SMB202 : DialectVersion.SMB1, config.getMinimumVersion());
            assertEquals(modern ? DialectVersion.SMB311 : DialectVersion.SMB1, config.getMaximumVersion());
            assertEquals(direct, config.isUseSMB2OnlyNegotiation());
            assertEquals(!direct, config.isUseRawNTLM());
            assertEquals(direct, config.isDisablePlainTextPasswords());
            assertEquals(config != smb1, config.isDfsDisabled());
            assertFalse(config.isIpcSigningEnforced());
            assertFalse(config.isAllowGuestFallback());
            assertEquals(30000, config.getAttributeCacheTimeout());
            assertEquals(30000, config.getResponseTimeout());
            assertEquals(4, config.getBufferCacheSize());
            assertEquals(65535, config.getReceiveBufferSize());
            assertEquals(65535, config.getSendBufferSize());
            if (modern) assertEquals(1024 * 1024, config.getMaximumTransferSize());
        }
    }

    @Test
    public void broadcastPreferenceRebuildsContexts() {
        assertEquals(Arrays.asList(ResolverType.RESOLVER_LMHOSTS, ResolverType.RESOLVER_DNS,
                ResolverType.RESOLVER_BCAST), JcifsUtils.getBaseContext(true).getConfig().getResolveOrder());
        prefs.edit().putBoolean("pref_smb_resolv", true).apply();
        JcifsUtils.notifyPrefChange();
        for (boolean modern : new boolean[]{true, false}) {
            assertEquals(Arrays.asList(ResolverType.RESOLVER_BCAST, ResolverType.RESOLVER_DNS),
                    JcifsUtils.getBaseContext(modern).getConfig().getResolveOrder());
            assertEquals(Arrays.asList(ResolverType.RESOLVER_BCAST, ResolverType.RESOLVER_DNS),
                    JcifsUtils.getBaseContextOnly(modern).getConfig().getResolveOrder());
        }
    }

    @Test
    public void forcedSmb1UsesGuestOrShareCredentialsWithoutProbing() throws Exception {
        prefs.edit().putBoolean("pref_smbv2", false).apply();
        JcifsUtils.notifyPrefChange();
        FutureTask<Void> task = new FutureTask<>(() -> {
            NetworkInitialization.awaitReady(ApplicationProvider.getApplicationContext());
            Uri uri = Uri.parse(SHARE + "Caf%C3%A9%20%231%25.mkv");
            NovaSmbFile guest = JcifsUtils.getSmbFile(uri);
            assertTrue(guest.smbFile.getContext().getCredentials().isGuest());
            assertEquals(DialectVersion.SMB1, guest.smbFile.getContext().getConfig().getMaximumVersion());
            assertEquals(SHARE + "Café #1%.mkv", guest.getCanonicalPath());
            assertEquals("Café #1%.mkv", guest.getName());

            NetworkCredentialsDatabase db = NetworkCredentialsDatabase.getInstance();
            db.addCredential(new NetworkCredentialsDatabase.Credential("viewer", "test", SHARE, "HOME", true));
            try {
                NovaSmbFile named = JcifsUtils.getSmbFile(uri);
                NtlmPasswordAuthenticator auth = (NtlmPasswordAuthenticator) named.smbFile.getContext().getCredentials();
                assertFalse(auth.isGuest());
                assertEquals("HOME", auth.getUserDomain());
                assertEquals("viewer", auth.getUsername());
            } finally {
                db.deleteCredential(SHARE);
            }
            return null;
        });
        new Thread(task).start();
        task.get(40, TimeUnit.SECONDS);
    }

    @Test
    public void listedSharesAreBrowsableWithoutOpeningThem() throws Exception {
        for (String share : Arrays.asList("Movies", "C$", "ADMIN$", "Family$")) {
            try (SmbFile file = new SmbFile("smb://192.0.2.1:1445/" + share + "/", JcifsUtils.getBaseContext(true)) {
                @Override public boolean canRead() { throw new AssertionError("Unexpected share read probe"); }
                @Override public boolean canWrite() { throw new AssertionError("Unexpected share write probe"); }
                @Override public int getType() { throw new AssertionError("Share type lookup connects to the share"); }
            }) {
                JcifsFile2 entry = new JcifsFile2(file, "nas.invalid", "192.0.2.1");
                assertTrue(entry.isDirectory());
                assertFalse(entry.isFile());
                assertTrue(entry.canRead());
                assertFalse(entry.canWrite());
                assertEquals(share, entry.getName());
                assertEquals("smb://nas.invalid:1445/" + share + "/", entry.getUri().toString());
            }
        }
    }

    @Test
    public void listedSubdirectoriesStillUseTheirOwnAttributes() throws Exception {
        try (SmbFile file = new SmbFile(SHARE + "Family$/", JcifsUtils.getBaseContext(true)) {
            @Override public boolean isDirectory() { return true; }
            @Override public boolean isFile() { return false; }
            @Override public long lastModified() { return 1234L; }
            @Override public boolean canRead() { return false; }
            @Override public boolean canWrite() { return false; }
        }) {
            JcifsFile2 entry = new JcifsFile2(file, "nas.invalid", null);
            assertEquals("Family$", entry.getName());
            assertEquals(1234L, entry.lastModified());
            assertFalse(entry.canRead());
            assertTrue(entry.canWrite());
        }
    }

    @Test
    public void rejectedProbesTryMixedThenDirectSmb2ThenSmb1() throws Exception {
        // Close each connection after its first negotiate packet. No authentication or LAN access.
        try (ServerSocket server = new ServerSocket(0, 3, InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(15000);
            Uri uri = Uri.parse("smb://127.0.0.1:" + server.getLocalPort() + "/");
            FutureTask<JcifsUtils.SmbProtocolMode> probe = new FutureTask<>(() -> JcifsUtils.getServerProtocolMode(uri));
            new Thread(probe).start();
            String mixed = negotiatePacket(server);
            assertTrue(mixed.startsWith("\u00ffSMB"));
            assertTrue(mixed.contains("NT LM 0.12"));
            assertTrue(mixed.contains("SMB 2.002"));
            assertTrue(negotiatePacket(server).startsWith("\u00feSMB"));
            String legacy = negotiatePacket(server);
            assertTrue(legacy.startsWith("\u00ffSMB"));
            assertTrue(legacy.contains("NT LM 0.12"));
            assertFalse(legacy.contains("SMB 2."));
            assertEquals(JcifsUtils.SmbProtocolMode.UNKNOWN, probe.get(10, TimeUnit.SECONDS));
        }
    }

    @Test
    public void browserCanRetryWhileBackgroundCheckIsStuck() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(15000);
            Uri uri = Uri.parse("smb://127.0.0.1:" + server.getLocalPort() + "/");
            FutureTask<Boolean> background = new FutureTask<>(() -> new JcifsFileEditor(uri).exists());
            new Thread(background).start();
            try (Socket stalled = server.accept()) {
                readNegotiate(stalled);
                // Simulate a VPN coming up. Only connections opened after this point respond.
                FutureTask<NovaSmbFile> browse = new FutureTask<>(
                        () -> JcifsUtils.getSmbFile(uri, JcifsUtils.ProbeUse.BROWSE));
                new Thread(browse).start();
                server.setSoTimeout(3500);
                assertTrue(negotiatePacket(server).contains("SMB 2.002"));
                assertTrue(negotiatePacket(server).startsWith("\u00feSMB"));
                assertFalse(negotiatePacket(server).contains("SMB 2."));
                try (SmbFile file = browse.get(2, TimeUnit.SECONDS).smbFile) {
                    assertEquals(30000, file.getContext().getConfig().getResponseTimeout());
                }
                assertFalse(background.isDone());
                // The old probe times out once. It must neither try another dialect nor
                // start an authenticated exists() with the normal playback timeouts.
                assertFalse(background.get(6, TimeUnit.SECONDS));
                assertNoConnection(server);
                FutureTask<JcifsUtils.SmbProtocolMode> cached = new FutureTask<>(() -> JcifsUtils.getServerProtocolMode(uri));
                new Thread(cached).start();
                assertEquals(JcifsUtils.SmbProtocolMode.UNKNOWN, cached.get(2, TimeUnit.SECONDS));
                assertNoConnection(server);
            }
        }
    }

    @Test
    public void abortStopsListingBeforeAnotherConnection() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 3, InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(15000);
            Uri uri = Uri.parse("smb://127.0.0.1:" + server.getLocalPort() + "/");
            JcifListingEngine listing = new JcifListingEngine(ApplicationProvider.getApplicationContext(), uri);
            listing.start();
            try (Socket stalled = server.accept()) {
                readNegotiate(stalled);
                listing.abort();
                stalled.setSoTimeout(2500);
                assertEquals(-1, stalled.getInputStream().read());
                assertNoConnection(server);
            } finally {
                listing.abort();
            }
        }
    }

    private static void assertNoConnection(ServerSocket server) throws Exception {
        server.setSoTimeout(300);
        try (Socket unexpected = server.accept()) {
            fail("Unexpected extra SMB connection");
        } catch (SocketTimeoutException expected) {
            // No pending connection.
        }
    }

    private static String negotiatePacket(ServerSocket server) throws Exception {
        try (Socket socket = server.accept()) {
            return readNegotiate(socket);
        }
    }

    private static String readNegotiate(Socket socket) throws Exception {
        socket.setSoTimeout(5000);
        DataInputStream input = new DataInputStream(socket.getInputStream());
        int length = input.readInt();
        assertTrue(length > 0 && length < 4096);
        byte[] packet = new byte[length];
        input.readFully(packet);
        return new String(packet, StandardCharsets.ISO_8859_1);
    }
}
