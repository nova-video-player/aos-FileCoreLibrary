// Copyright 2019 Courville Software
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

package com.archos.filecorelibrary.jcifs;

import com.archos.filecorelibrary.NetworkHost;

import static com.archos.filecorelibrary.jcifs.NovaSmbFile.getIpUriString;

import android.content.Context;
import android.net.Uri;

import androidx.preference.PreferenceManager;

import com.archos.environment.ArchosUtils;
import com.archos.filecorelibrary.NetworkInitialization;
import com.archos.filecorelibrary.samba.NetworkCredentialsDatabase;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.codelibs.jcifs.smb.CIFSException;
import org.codelibs.jcifs.smb.CIFSContext;
import org.codelibs.jcifs.smb.Configuration;
import org.codelibs.jcifs.smb.SmbTransport;
import org.codelibs.jcifs.smb.config.DelegatingConfiguration;
import org.codelibs.jcifs.smb.config.PropertyConfiguration;
import org.codelibs.jcifs.smb.context.BaseContext;
import org.codelibs.jcifs.smb.context.CIFSContextWrapper;
import org.codelibs.jcifs.smb.impl.NtlmPasswordAuthenticator;
import org.codelibs.jcifs.smb.impl.SmbException;
import org.codelibs.jcifs.smb.impl.SmbTransportInternal;
import org.codelibs.jcifs.smb.util.transport.ConnectionTimeoutException;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.MalformedURLException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;


public class JcifsUtils {

    private static final Logger log = LoggerFactory.getLogger(JcifsUtils.class);

    // Kept for source compatibility. Protocol selection now uses exclusive transport negotiation
    // instead of the old listFiles()-based strict negotiation path.
    @Deprecated
    public final static boolean LIMIT_PROTOCOL_NEGO = false;
    public final static boolean RESOLUTION_CACHE_INJECTION = false;
    @Deprecated
    public final static boolean PREVENT_MULTIPLE_TIME_SERVER_PROBING = true;

    private static final int PROBE_TIMEOUT_MS = 5000;
    private static final int BROWSE_WAIT_MS = 1000;
    private static final long COMPATIBILITY_MODE_CACHE_MS = 5 * 60 * 1000L;
    private static final long UNKNOWN_PROTOCOL_CACHE_MS = 30 * 1000L;

    private static volatile CIFSContext baseContextSmb1, baseContextSmb2, baseContextSmb1Only, baseContextSmb2Only;

    public enum SmbProtocolMode {
        SMB2_OR_LATER,
        SMB2_COMPATIBILITY,
        SMB1,
        SMB1_COMPATIBILITY,
        UNKNOWN
    }

    private static final class SmbEndpoint {
        private static final int DEFAULT_SMB_PORT = 445;

        final String server;
        final int port;

        SmbEndpoint(String server, int port) {
            this.server = server.toLowerCase(Locale.ROOT);
            this.port = port > 0 ? port : DEFAULT_SMB_PORT;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof SmbEndpoint)) return false;
            SmbEndpoint endpoint = (SmbEndpoint) other;
            return port == endpoint.port && server.equals(endpoint.server);
        }

        @Override
        public int hashCode() {
            return 31 * server.hashCode() + port;
        }

        @Override
        public String toString() {
            return server + ':' + port;
        }
    }

    enum ProbeUse { FILE, SCAN, BROWSE }

    // Keep the result with its task. An old probe completing after a network change or a
    // foreground retry must never overwrite the new result for the same host and port.
    private static final ConcurrentHashMap<SmbEndpoint, ProtocolProbe> serverProtocolProbes = new ConcurrentHashMap<>();

    private static final class ProtocolProbe extends FutureTask<SmbProtocolMode> {
        private volatile long expiresAt = Long.MAX_VALUE;

        ProtocolProbe(SmbEndpoint endpoint) {
            super(() -> probeServerProtocol(endpoint));
        }

        @Override
        protected void set(SmbProtocolMode mode) {
            if (mode == SmbProtocolMode.UNKNOWN) {
                expiresAt = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(UNKNOWN_PROTOCOL_CACHE_MS);
            } else if (mode == SmbProtocolMode.SMB1_COMPATIBILITY || mode == SmbProtocolMode.SMB2_COMPATIBILITY) {
                expiresAt = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(COMPATIBILITY_MODE_CACHE_MS);
            }
            super.set(mode);
        }
    }

    private static Context mContext;

    private static volatile boolean prefChanged = false;

    // singleton, volatile to make double-checked-locking work correctly
    private static volatile JcifsUtils sInstance;

    private static Context getContext() {
        if (mContext != null) return mContext;
        Context globalContext = ArchosUtils.getGlobalContext();
        if (globalContext != null) {
            mContext = globalContext.getApplicationContext();
            return mContext;
        }
        return null;
    }

    // get the instance, context is used for initial context injection
    public static JcifsUtils getInstance(Context context) {
        if (context == null) context = ArchosUtils.getGlobalContext();
        if (context == null) log.warn("getInstance: context passed is null!!!");
        else if (mContext == null) mContext = context.getApplicationContext();
        if (sInstance == null) {
            synchronized(JcifsUtils.class) {
                if (sInstance == null && context != null) sInstance = new JcifsUtils(context.getApplicationContext());
            }
        }
        return sInstance;
    }

    /** may return null but no Context required */
    public static JcifsUtils peekInstance() {
        return sInstance;
    }

    private JcifsUtils(Context context) {
        mContext = context;
        if (log.isDebugEnabled()) log.debug("JcifsUtils: initializing contexts");
        reCreateAllContexts();
    }

    public static synchronized void reCreateAllContexts() {
        if (log.isDebugEnabled()) log.debug("JcifsUtils: reCreateAllContexts");
        baseContextSmb1 = createContext(Profile.SMB1);
        baseContextSmb2 = createContext(Profile.MIXED);
        baseContextSmb1Only = createContext(Profile.SMB1_ONLY);
        baseContextSmb2Only = createContext(Profile.SMB2_ONLY);
        clearServerProtocolCache();
    }

    private enum Profile {
        MIXED, SMB1, SMB2_ONLY, SMB1_ONLY
    }

    private static CIFSContext createContext(Profile profile) {
        Properties prop = new Properties();
        Properties sysProps = System.getProperties();
        synchronized (sysProps) {
            prop.putAll(sysProps);
        }

        boolean supportsSmb2 = profile == Profile.MIXED || profile == Profile.SMB2_ONLY;
        boolean directSmb2 = profile == Profile.SMB2_ONLY;
        // The mixed probe starts with an SMB1 negotiate so legacy servers can answer.
        prop.setProperty("jcifs.client.minVersion", directSmb2 ? "SMB202" : "SMB1");
        prop.setProperty("jcifs.client.maxVersion", supportsSmb2 ? "SMB311" : "SMB1");
        prop.setProperty("jcifs.client.useSMB2Negotiation", Boolean.toString(directSmb2));
        // The fork already allows 1 MiB SMB2 transfers. Leave the SMB1 send/receive buffers at 64 KiB.
        // Each context retains its own pool of roughly 1 MiB buffers. This only caps idle buffers.
        prop.setProperty("jcifs.maxBuffers", "4");

        if (!directSmb2) {
            // Only SMB1 can use the legacy plaintext password fallback.
            prop.setProperty("jcifs.client.disablePlainTextPasswords", "false");
            // Huawei SMB1 routers need raw NTLM (jcifs-ng #225, #226). Keep SPNEGO for direct SMB2.
            prop.setProperty("jcifs.useRawNTLM", "true");
        }
        if (profile != Profile.SMB1_ONLY) {
            // Windows 10 Microsoft accounts need DFS disabled. Preserve DFS on the dedicated SMB1 path.
            prop.setProperty("jcifs.client.dfs.disabled", "true");
        }

        prop.setProperty("jcifs.client.attrExpirationPeriod", "30000");
        // Windows 10 guest IPC shares (jcifs-ng #40).
        prop.setProperty("jcifs.client.ipcSigningEnforced", "false");
        if (isResolverBcastFirst()) {
            // Prefer a local NetBIOS name over a conflicting public DNS record.
            prop.setProperty("jcifs.resolveOrder", "BCAST,DNS");
        }

        try {
            return new BaseContext(new PropertyConfiguration(prop));
        } catch (CIFSException e) {
            throw new IllegalStateException("Cannot configure SMB profile " + profile, e);
        }
    }

    public static CIFSContext getBaseContext(boolean isSmb2) {
        //return isSmb2 ? baseContextSmb2 : baseContextSmb1;
        checkPrefChange();
        if (isSmb2) {
            if (baseContextSmb2 == null) {
                synchronized (JcifsUtils.class) {
                    if (baseContextSmb2 == null) baseContextSmb2 = createContext(Profile.MIXED);
                }
            }
            return baseContextSmb2;
        } else {
            if (baseContextSmb1 == null) {
                synchronized (JcifsUtils.class) {
                    if (baseContextSmb1 == null) baseContextSmb1 = createContext(Profile.SMB1);
                }
            }
            return baseContextSmb1;
        }
    }

    public static CIFSContext getBaseContextOnly(boolean isSmb2) {
        //return isSmb2 ? baseContextSmb2Only : baseContextSmb1Only;
        checkPrefChange();
        if (isSmb2) {
            if (baseContextSmb2Only == null) {
                synchronized (JcifsUtils.class) {
                    if (baseContextSmb2Only == null) baseContextSmb2Only = createContext(Profile.SMB2_ONLY);
                }
            }
            return baseContextSmb2Only;
        } else {
            if (baseContextSmb1Only == null) {
                synchronized (JcifsUtils.class) {
                    if (baseContextSmb1Only == null) baseContextSmb1Only = createContext(Profile.SMB1_ONLY);
                }
            }
            return baseContextSmb1Only;
        }
    }

    public static void notifyPrefChange() {
        if (log.isDebugEnabled()) log.debug("notifyPrefChange: preference changed");
        prefChanged = true;
        clearServerProtocolCache();
    }

    private static synchronized void checkPrefChange() {
        if (prefChanged) {
            if (log.isDebugEnabled()) log.debug("JcifsUtils: reCreateAllContexts after preference change");
            prefChanged = false;
            reCreateAllContexts();
        }
    }

    public static void clearServerProtocolCache() {
        serverProtocolProbes.clear();
    }

    /** @deprecated protocol modes are now populated from transport negotiation. */
    @Deprecated
    public static void declareServerSmbV2(String server, boolean isSmbV2) {
        if (server == null || server.isEmpty()) return;
        SmbProtocolMode mode = isSmbV2 ? SmbProtocolMode.SMB2_OR_LATER : SmbProtocolMode.SMB1;
        SmbEndpoint endpoint = new SmbEndpoint(server, -1);
        ProtocolProbe probe = new ProtocolProbe(endpoint);
        probe.set(mode);
        serverProtocolProbes.put(endpoint, probe);
    }

    /** @deprecated probes are coalesced internally per server and port. */
    @Deprecated
    public static void declareServerBeingProbed(String server, boolean probed) {
        // No-op retained for source compatibility.
    }

    private static CIFSContext getCifsContext(Uri uri, Boolean isSmbV2) {
        NetworkCredentialsDatabase.Credential cred = NetworkCredentialsDatabase.getInstance().getCredential(uri.toString());
        CIFSContext context = null;
        if (cred != null && ! cred.getUsername().isEmpty()) {
            if (log.isDebugEnabled()) log.debug("getCifsContext using credentials for {}", uri);
            NtlmPasswordAuthenticator auth = new NtlmPasswordAuthenticator(cred.getDomain(), cred.getUsername(), cred.getPassword());
            context = getBaseContext(isSmbV2).withCredentials(auth);
        } else {
            if (log.isDebugEnabled()) log.debug("getCifsContext using NO credentials for {}", uri);
            context = getBaseContext(isSmbV2).withGuestCredentials();
        }
        return context;
    }

    private static CIFSContext getCifsContextOnly(Uri uri, boolean isSmbV2) {
        NetworkCredentialsDatabase.Credential cred = NetworkCredentialsDatabase.getInstance().getCredential(uri.toString());
        CIFSContext context = null;
        if (cred != null && !cred.getUsername().isEmpty()) {
            if (log.isDebugEnabled()) log.debug("getCifsContextOnly using credentials for {}", uri);
            NtlmPasswordAuthenticator auth = new NtlmPasswordAuthenticator(cred.getDomain(), cred.getUsername(), cred.getPassword());
            context = getBaseContextOnly(isSmbV2).withCredentials(auth);
        } else {
            if (log.isDebugEnabled()) log.debug("getCifsContextOnly using NO credentials for {}", uri);
            context = getBaseContextOnly(isSmbV2).withGuestCredentials();
        }
        return context;
    }

    private static SmbEndpoint getEndpoint(Uri uri) throws MalformedURLException {
        Uri resolvedUri = Uri.parse(getIpUriString(uri));
        String server = NetworkHost.uriHost(resolvedUri);
        if (server == null || server.isEmpty()) {
            throw new MalformedURLException("SMB URI has no server: " + uri);
        }
        return new SmbEndpoint(server, NetworkHost.port(resolvedUri));
    }

    private static boolean probeTransport(CIFSContext base, SmbEndpoint endpoint) throws IOException {
        // jCIFS bounds the negotiation worker by responseTimeout, and the socket by connTimeout.
        // Override only the exclusive probe, sharing the existing name service and buffer cache.
        CIFSContext context = new CIFSContextWrapper(base) {
            private final Configuration config = new DelegatingConfiguration(base.getConfig()) {
                @Override public int getConnTimeout() { return PROBE_TIMEOUT_MS; }
                @Override public int getResponseTimeout() { return PROBE_TIMEOUT_MS; }
            };

            @Override public Configuration getConfig() { return config; }
        };
        try (SmbTransport transport = context.getTransportPool().getSmbTransport(
                context, endpoint.server, endpoint.port, true, false)) {
            SmbTransportInternal internal = transport.unwrap(SmbTransportInternal.class);
            internal.ensureConnected();
            return internal.isSMB2();
        }
    }

    // A server rejecting a negotiate packet may need another dialect. A missing route,
    // a refused TCP connection or a timeout is no reason to repeat the same wait.
    private static void rethrowConnectionFailure(IOException error) throws IOException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("SMB probe interrupted");
        }
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConnectionTimeoutException || cause instanceof SocketTimeoutException
                    || cause instanceof ConnectException || cause instanceof NoRouteToHostException
                    || cause instanceof UnknownHostException || cause instanceof InterruptedException) {
                throw error;
            }
        }
    }

    private static SmbProtocolMode probeServerProtocol(SmbEndpoint endpoint) throws IOException {
        IOException mixedFailure;
        try {
            boolean isSmb2 = probeTransport(getBaseContext(true), endpoint);
            return isSmb2 ? SmbProtocolMode.SMB2_OR_LATER : SmbProtocolMode.SMB1;
        } catch (IOException e) {
            rethrowConnectionFailure(e);
            mixedFailure = e;
            if (log.isDebugEnabled()) log.debug("Mixed SMB negotiation failed for {}", endpoint, e);
        }

        // Some non-compliant servers reject the SMB1 multi-protocol negotiate packet.
        // Check direct SMB2 before falling back to direct SMB1 so a transient mixed-mode
        // failure cannot immediately classify an SMB2-capable endpoint as SMB1.
        try {
            if (probeTransport(getBaseContextOnly(true), endpoint)) {
                return SmbProtocolMode.SMB2_COMPATIBILITY;
            }
        } catch (IOException e) {
            rethrowConnectionFailure(e);
            if (log.isDebugEnabled()) log.debug("SMB2-only negotiation failed for {}", endpoint, e);
        }

        try {
            if (!probeTransport(getBaseContextOnly(false), endpoint)) {
                return SmbProtocolMode.SMB1_COMPATIBILITY;
            }
        } catch (IOException e) {
            rethrowConnectionFailure(e);
            if (log.isTraceEnabled()) log.warn("Unable to determine SMB dialect for {}", endpoint, mixedFailure);
            else log.warn("Unable to determine SMB dialect for {}", endpoint);
            return SmbProtocolMode.UNKNOWN;
        }

        return SmbProtocolMode.UNKNOWN;
    }

    private static SmbProtocolMode getServerProtocolMode(SmbEndpoint endpoint, ProbeUse use) throws SmbException {
        // Rebuild first: doing this inside the probe would clear its own cache entry.
        checkPrefChange();
        boolean canRetry = use == ProbeUse.BROWSE;
        while (true) {
            ProtocolProbe probe = serverProtocolProbes.get(endpoint);
            if (probe != null && System.nanoTime() >= probe.expiresAt) {
                serverProtocolProbes.remove(endpoint, probe);
                continue;
            }
            if (Thread.currentThread().isInterrupted()) throw new SmbException("SMB probe interrupted");
            boolean owner = probe == null;
            if (owner) {
                probe = new ProtocolProbe(endpoint);
                if (serverProtocolProbes.putIfAbsent(endpoint, probe) != null) continue;
                probe.run();
            }

            try {
                if (!owner && canRetry) {
                    // A VPN can come up without an Android network event (e.g. on the emulator host).
                    // Allow a fresh connection without cancelling the existing caller's work.
                    return probe.get(BROWSE_WAIT_MS, TimeUnit.MILLISECONDS);
                }
                return probe.get();
            } catch (TimeoutException stale) {
                if (!probe.isDone()) serverProtocolProbes.remove(endpoint, probe);
                canRetry = false;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new SmbException("Interrupted waiting for SMB negotiation", interrupted);
            } catch (ExecutionException failed) {
                serverProtocolProbes.remove(endpoint, probe);
                Throwable cause = failed.getCause();
                // The old connection may have timed out just before our one-second wait ended.
                if (!owner && canRetry) {
                    canRetry = false;
                    continue;
                }
                // If a listing owned the probe and was cancelled, other callers can start their own.
                if (!owner && cause instanceof InterruptedIOException
                        && !(cause instanceof SocketTimeoutException)) continue;
                if (log.isDebugEnabled()) log.debug("SMB protocol probe failed for {}", endpoint, cause);
                // A background availability check or listing must not follow a timed-out probe
                // with a full-length connection attempt. File I/O keeps its normal mixed fallback.
                if (use == ProbeUse.FILE && !Thread.currentThread().isInterrupted()) return SmbProtocolMode.UNKNOWN;
                throw new SmbException("SMB protocol probe failed for " + endpoint, cause);
            }
        }
    }

    public static SmbProtocolMode getServerProtocolMode(Uri uri) throws MalformedURLException, SmbException {
        NetworkInitialization.awaitReady(getContext());
        return getServerProtocolMode(getEndpoint(uri), ProbeUse.FILE);
    }

    // Compatibility API: true means SMB2+, false means SMB1, null means unknown.
    public static Boolean isServerSmbV2(String server, int port) throws MalformedURLException, SmbException {
        NetworkInitialization.awaitReady(getContext());
        if (server == null || server.isEmpty()) {
            throw new MalformedURLException("SMB server is empty");
        }
        SmbProtocolMode mode = getServerProtocolMode(new SmbEndpoint(server, port), ProbeUse.FILE);
        if (mode == SmbProtocolMode.SMB2_OR_LATER || mode == SmbProtocolMode.SMB2_COMPATIBILITY) return true;
        if (mode == SmbProtocolMode.SMB1 || mode == SmbProtocolMode.SMB1_COMPATIBILITY) return false;
        return null;
    }

    public static NovaSmbFile getSmbFile(Uri uri) throws MalformedURLException, SmbException {
        return getSmbFile(uri, ProbeUse.FILE);
    }

    static NovaSmbFile getSmbFile(Uri uri, ProbeUse use) throws MalformedURLException, SmbException {
        NetworkInitialization.awaitReady(getContext());
        if (!isSMBv2Enabled()) {
            return new NovaSmbFile(uri, getCifsContextOnly(uri, false));
        }
        return fileForMode(uri, getServerProtocolMode(getEndpoint(uri), use));
    }

    public static NovaSmbFile getSmbFileStrictNego(Uri uri) throws MalformedURLException, SmbException {
        return fileForMode(uri, getServerProtocolMode(uri));
    }

    private static NovaSmbFile fileForMode(Uri uri, SmbProtocolMode mode) throws MalformedURLException {
        CIFSContext context;
        if (mode == SmbProtocolMode.SMB2_OR_LATER) {
            // Keep multi-protocol negotiation for normal SMB2 servers. Besides being
            // the established path, this preserves server-root share enumeration.
            context = getCifsContext(uri, true);
        } else if (mode == SmbProtocolMode.SMB2_COMPATIBILITY) {
            context = getCifsContextOnly(uri, true);
        } else if (mode == SmbProtocolMode.SMB1 || mode == SmbProtocolMode.SMB1_COMPATIBILITY) {
            context = getCifsContextOnly(uri, false);
        } else {
            context = getCifsContext(uri, true);
        }
        if (log.isDebugEnabled()) log.debug("Using SMB protocol mode {} for {}", mode, uri);
        return new NovaSmbFile(uri, context);
    }

    public static NovaSmbFile getSmbFileAllProtocols(Uri uri, Boolean isSMBv2) throws MalformedURLException, SmbException {
        NetworkInitialization.awaitReady(getContext());
        CIFSContext context = getCifsContext(uri, isSMBv2);
        return new NovaSmbFile(uri, context);
    }

    public static boolean isSMBv2Enabled() {
        Context context = getContext();
        if (context == null) {
            log.warn("isSMBv2Enabled: context is null, returning default true");
            return true;
        }
        if (log.isDebugEnabled()) log.debug("isSMBv2Enabled={}", PreferenceManager.getDefaultSharedPreferences(context).getBoolean("pref_smbv2", true));
        return PreferenceManager.getDefaultSharedPreferences(context).getBoolean("pref_smbv2", true);
    }

    public static boolean isResolverBcastFirst() {
        Context context = getContext();
        if (context == null) {
            log.warn("isResolverBcastFirst: context is null, returning default false");
            return false;
        }
        if (log.isDebugEnabled()) log.debug("isResolverBcastFirst={}", PreferenceManager.getDefaultSharedPreferences(context).getBoolean("pref_smb_resolv", false));
        return PreferenceManager.getDefaultSharedPreferences(context).getBoolean("pref_smb_resolv", false);
    }

}
