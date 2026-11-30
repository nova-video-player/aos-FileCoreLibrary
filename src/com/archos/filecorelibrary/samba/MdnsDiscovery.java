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

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import com.archos.filecorelibrary.NetworkHost;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MdnsDiscovery implements InternalDiscovery {

    private static final Logger log = LoggerFactory.getLogger(MdnsDiscovery.class);

    private NsdManager mNsdManager;
    private final ConnectivityManager mConnectivityManager;
    private MdnsListener mMdnsListener;
    // local IPv4 available: false on an IPv6-only network, where IPv6 server addresses go first
    private final boolean mClientHasIPv4;
    // mDNS listens until stopped: it is bounded like the UDP and TCP probes so that discovery
    // finishes and isAlive() reports it running only in between
    private final int mDurationMs;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private volatile boolean mRunning = false;
    // set by abort() only: stops resolve retries. Results are filtered by SambaDiscovery, which
    // drops those of a scan aborted or replaced, and keeps late ones after a plain timeout
    private volatile boolean mAborted = false;
    private final Runnable mTimeout = new Runnable() {
        @Override
        public void run() {
            if (log.isDebugEnabled()) log.debug("run: mdns discovery duration elapsed");
            end(false);
        }
    };
    private InternalDiscoveryListener mSmbListener;
    private boolean mMdnsListenerRegistered = false;

    @SuppressWarnings("deprecation") // getHost() fallback for API < 34
    private InetAddress getResolvedHost(NsdServiceInfo info) {
        if (Build.VERSION.SDK_INT >= 34 && !info.getHostAddresses().isEmpty()) {
            return pickAddress(info.getHostAddresses(), prefersIPv4(info.getNetwork()));
        }
        return info.getHost();
    }

    // Address family preference from the network the service was found on: with Ethernet and
    // Wi-Fi both up, the local IPv4 address used for the UDP and TCP probes may be on the other one
    private boolean prefersIPv4(Network network) {
        if (network == null || mConnectivityManager == null) return mClientHasIPv4;
        LinkProperties lp = mConnectivityManager.getLinkProperties(network);
        if (lp == null) return mClientHasIPv4;
        List<InetAddress> addresses = new ArrayList<>();
        for (LinkAddress linkAddress : lp.getLinkAddresses()) addresses.add(linkAddress.getAddress());
        return linkHasIPv4(addresses, mClientHasIPv4);
    }

    /** Whether a link has a local IPv4 address, or the fallback when its addresses are unknown. */
    static boolean linkHasIPv4(List<InetAddress> linkAddresses, boolean fallback) {
        if (linkAddresses == null || linkAddresses.isEmpty()) return fallback;
        for (InetAddress address : linkAddresses)
            if (address instanceof Inet4Address) return true;
        return false;
    }

    /**
     * First address usable in an smb:// URI in the client's preferred family (IPv4 when it has a
     * local IPv4 address, IPv6 otherwise), else the first usable one of the other family, else
     * null. The other family stays a fallback because local address detection can miss one.
     */
    static InetAddress pickAddress(List<InetAddress> addresses, boolean clientHasIPv4) {
        InetAddress fallback = null;
        for (InetAddress address : addresses) {
            if (smbHost(address) == null) continue;
            if ((address instanceof Inet4Address) == clientHasIPv4) return address;
            if (fallback == null) fallback = address;
        }
        return fallback;
    }

    /**
     * Host literal of a remote server address for an smb:// URI, or null when the address cannot
     * identify one: multicast, unspecified, loopback, or IPv6 link-local and site-local that need
     * a zone ID (zone IDs are not supported in network share URIs).
     */
    static String smbHost(InetAddress address) {
        if (address == null || address.isMulticastAddress() || address.isAnyLocalAddress()
                || address.isLoopbackAddress()) return null;
        if (address instanceof Inet4Address) return address.getHostAddress();
        if (!(address instanceof Inet6Address) || address.isLinkLocalAddress() || address.isSiteLocalAddress()) return null;
        String host = address.getHostAddress();
        int zone = host.indexOf('%');
        return NetworkHost.normalize(zone >= 0 ? host.substring(0, zone) : host);
    }

    /** smb:// URI of a resolved service, keeping its advertised port unless it is the default. */
    static String smbUri(InetAddress address, int port) {
        String host = smbHost(address);
        if (host == null) return null;
        return NetworkHost.buildUri("smb", host, port > 0 && port != NetworkHost.defaultPort("smb") ? port : -1, "/");
    }

    private class MdnsResolveListener implements  NsdManager.ResolveListener {
        private int mFailCount;
        private NsdServiceInfo mInfo;
        private MdnsResolveListener(NsdServiceInfo info, int failCount) {
            mFailCount = failCount;
            mInfo = info;
        }

        @SuppressWarnings("deprecation") // resolveService(NsdServiceInfo, ResolveListener) deprecated API 34; ServiceDiscoveryManager migration is a larger effort
        @Override
        public void onResolveFailed(NsdServiceInfo nsdServiceInfo, int i) {
            if (log.isDebugEnabled()) log.debug("onResolveFailed: Failed resolving {}, error code: {}", nsdServiceInfo, i);
            if (mAborted) return;
            if(mFailCount < 10) {
                mNsdManager.resolveService(nsdServiceInfo, new MdnsResolveListener(mInfo, mFailCount + 1));
            }
        }

        @Override
        public void onServiceResolved(NsdServiceInfo nsdServiceInfo) {
            InetAddress address = getResolvedHost(nsdServiceInfo);
            if (log.isDebugEnabled()) log.debug("onServiceResolved: share found nogroup:{}:{}", nsdServiceInfo.getServiceName(), address != null ? address.getHostAddress() : null);
            String uri = smbUri(address, nsdServiceInfo.getPort());
            if (uri == null) {
                log.warn("onServiceResolved: no address usable in an smb URI (IPv6 link-local needs a zone ID) for mdns SMB {}", nsdServiceInfo.getServiceName());
                return;
            }
            if (log.isDebugEnabled()) log.debug("onServiceResolved: {} -> {}", nsdServiceInfo.getServiceName(), uri);
            mSmbListener.onShareFound(MdnsDiscovery.this, "nogroup", nsdServiceInfo.getServiceName().toUpperCase(Locale.ROOT), uri);
        }
    }

    private class MdnsListener implements NsdManager.DiscoveryListener {

        @Override
        public void onStartDiscoveryFailed(String s, int i) {
            log.warn("onStartDiscoveryFailed: failed starting discovery...{}:{}", s, i);
            // the listener is not registered: end now so that a refresh is possible right away
            synchronized (MdnsDiscovery.this) {
                mMdnsListenerRegistered = false;
            }
            end(false);
        }

        @Override
        public void onStopDiscoveryFailed(String s, int i) {
            if (log.isDebugEnabled()) log.debug("onStopDiscoveryFailed: failed stopping discovery...{}:{}", s, i);
        }

        @Override
        public void onDiscoveryStarted(String s) {
            if (log.isDebugEnabled()) log.debug("onDiscoveryStarted: {}", s);
        }

        @Override
        public void onDiscoveryStopped(String s) {
            if (log.isDebugEnabled()) log.debug("onDiscoveryStopped: {}", s);
        }

        @SuppressWarnings("deprecation") // resolveService(NsdServiceInfo, ResolveListener) deprecated API 34; ServiceDiscoveryManager migration is a larger effort
        @Override
        public void onServiceFound(NsdServiceInfo nsdServiceInfo) {
            if (log.isDebugEnabled()) log.debug("Found service {}", nsdServiceInfo);
            // MdnsResolveListener CAN NOT be reused across services
            mNsdManager.resolveService(nsdServiceInfo, new MdnsResolveListener(nsdServiceInfo, 0));
        }

        @Override
        public void onServiceLost(NsdServiceInfo nsdServiceInfo) {

        }
    }

    public MdnsDiscovery(InternalDiscoveryListener listener, Context ctxt, int socketReadDurationMs, boolean clientHasIPv4) {
        mNsdManager = (NsdManager)ctxt.getApplicationContext().getSystemService(Context.NSD_SERVICE);
        mConnectivityManager = (ConnectivityManager)ctxt.getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);
        mMdnsListener = new MdnsListener();
        if (log.isDebugEnabled()) log.debug("MdnsDiscovery: created mdns discovery");
        mSmbListener = listener;
        mDurationMs = socketReadDurationMs;
        mClientHasIPv4 = clientHasIPv4;
    }

    @Override
    public synchronized void start() {
        if (log.isDebugEnabled()) log.debug("start: starting discovering...");
        if (!mMdnsListenerRegistered) {
            mNsdManager.discoverServices("_smb._tcp", NsdManager.PROTOCOL_DNS_SD, mMdnsListener);
            mMdnsListenerRegistered = true;
            mRunning = true;
            mHandler.postDelayed(mTimeout, mDurationMs);
        } else {
            log.warn("start: listener already registered");
        }
    }

    // Stops listening and reports the end once, like the UDP and TCP probes. Services already
    // being resolved are still reported when their resolution completes.
    private void end(boolean aborted) {
        boolean wasRunning;
        synchronized (this) {
            mHandler.removeCallbacks(mTimeout);
            if (mMdnsListenerRegistered) {
                try {
                    mNsdManager.stopServiceDiscovery(mMdnsListener);
                } catch (IllegalArgumentException e) {
                    log.error("end: caught IllegalArgumentException", e);
                } finally {
                    mMdnsListenerRegistered = false;
                }
            }
            wasRunning = mRunning;
            mRunning = false;
        }
        // outside the lock: the listener may call back into this discovery
        if (wasRunning) mSmbListener.onInternalDiscoveryEnd(this, aborted);
    }

    @Override
    public void run_blocking() {
        log.warn("run_blocking: didn't expect this call");
    }

    @Override
    public void abort() {
        mAborted = true;
        end(true);
    }

    @Override
    public boolean isAlive() {
        return mRunning;
    }
}
