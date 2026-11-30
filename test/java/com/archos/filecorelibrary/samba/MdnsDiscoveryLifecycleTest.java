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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

/** mDNS discovery must report itself running, then end like the UDP and TCP probes. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24, 34})
public class MdnsDiscoveryLifecycleTest {

    private static final int DURATION_MS = 10000;

    private final Context context = ApplicationProvider.getApplicationContext();
    private final List<Boolean> ends = new ArrayList<>();
    private final List<String> found = new ArrayList<>();

    private final InternalDiscoveryListener listener = new InternalDiscoveryListener() {
        @Override
        public void onShareFound(InternalDiscovery source, String workgroupName, String shareName, String shareAddress) {
            found.add(shareName + " " + shareAddress);
        }

        @Override
        public void onInternalDiscoveryEnd(InternalDiscovery discovery, boolean aborted) {
            ends.add(aborted);
        }
    };

    @Test
    public void runsUntilItsDurationThenEnds() {
        MdnsDiscovery discovery = new MdnsDiscovery(listener, context, DURATION_MS, false);
        assertFalse(discovery.isAlive());
        discovery.start();
        assertTrue(discovery.isAlive());
        ShadowLooper.idleMainLooper(DURATION_MS - 1, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertTrue(discovery.isAlive());
        ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertFalse(discovery.isAlive());
        assertEquals(List.of(false), ends);
    }

    @Test
    public void abortEndsOnce() {
        MdnsDiscovery discovery = new MdnsDiscovery(listener, context, DURATION_MS, true);
        discovery.start();
        discovery.abort();
        assertFalse(discovery.isAlive());
        ShadowLooper.idleMainLooper(DURATION_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
        discovery.abort();
        assertEquals(List.of(true), ends);
    }

    @Test
    public void ipv6OnlyDiscoveryKeepsRunningState() {
        SambaDiscovery samba = new SambaDiscovery(context);
        List<InternalDiscovery> discoveries = samba.createDiscoveries(null);
        assertEquals(1, discoveries.size());
        discoveries.get(0).start();
        assertTrue(discoveries.get(0).isAlive());
        discoveries.get(0).abort();
    }

    @Test
    public void startFailureEndsOnce() throws Exception {
        MdnsDiscovery discovery = new MdnsDiscovery(listener, context, DURATION_MS, true);
        discovery.start();
        discoveryListener(discovery).onStartDiscoveryFailed("_smb._tcp", NsdManager.FAILURE_INTERNAL_ERROR);
        assertFalse(discovery.isAlive());
        assertEquals(List.of(false), ends);
        // the timer is cancelled and a later abort reports nothing more
        ShadowLooper.idleMainLooper(DURATION_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
        discovery.abort();
        assertEquals(List.of(false), ends);
    }

    @Test
    public void timedOutScanKeepsLateResolution() throws Exception {
        MdnsDiscovery discovery = new MdnsDiscovery(listener, context, DURATION_MS, true);
        discovery.start();
        NsdManager.ResolveListener pending = resolveListener(discovery, service("NAS", "fd00::1"));
        ShadowLooper.idleMainLooper(DURATION_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertFalse(discovery.isAlive());
        pending.onServiceResolved(service("NAS", "fd00::1"));
        assertEquals(List.of("NAS smb://[fd00::1]/"), found);
    }

    @SuppressWarnings("deprecation") // setHost(): the only setter up to API 33
    private static NsdServiceInfo service(String name, String address) throws Exception {
        NsdServiceInfo info = new NsdServiceInfo();
        info.setServiceName(name);
        info.setServiceType("_smb._tcp");
        info.setPort(445);
        info.setHost(InetAddress.getByName(address));
        return info;
    }

    private static NsdManager.DiscoveryListener discoveryListener(MdnsDiscovery discovery) throws Exception {
        Field field = MdnsDiscovery.class.getDeclaredField("mMdnsListener");
        field.setAccessible(true);
        return (NsdManager.DiscoveryListener) field.get(discovery);
    }

    private static NsdManager.ResolveListener resolveListener(MdnsDiscovery discovery, NsdServiceInfo info) throws Exception {
        Class<?> type = Class.forName(MdnsDiscovery.class.getName() + "$MdnsResolveListener");
        Constructor<?> constructor = type.getDeclaredConstructor(MdnsDiscovery.class, NsdServiceInfo.class, int.class);
        constructor.setAccessible(true);
        return (NsdManager.ResolveListener) constructor.newInstance(discovery, info, 0);
    }
}
