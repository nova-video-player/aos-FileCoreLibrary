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

import android.content.Context;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

import org.codelibs.jcifs.smb.netbios.UdpDiscovery;

/** Discovery must start mDNS on an IPv6-only network, where the UDP and TCP probes cannot run. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24, 34})
public class SambaDiscoveryStartTest {

    private final Context context = ApplicationProvider.getApplicationContext();

    @Test
    public void ipv4NetworkStartsAllProbes() {
        List<InternalDiscovery> discoveries = new SambaDiscovery(context).createDiscoveries("192.168.1.2");
        assertEquals(3, discoveries.size());
        assertEquals(UdpDiscovery.class, discoveries.get(0).getClass());
        assertEquals(MdnsDiscovery.class, discoveries.get(1).getClass());
        assertEquals(TcpDiscovery.class, discoveries.get(2).getClass());
    }

    @Test
    public void ipv6OnlyNetworkStartsMdns() {
        List<InternalDiscovery> discoveries = new SambaDiscovery(context).createDiscoveries(null);
        assertEquals(1, discoveries.size());
        assertEquals(MdnsDiscovery.class, discoveries.get(0).getClass());
    }

    @Test
    public void ipv6OnlyNetworkWithMdnsDisabledCannotStart() {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                .putBoolean("pref_smb_disable_mdns_discovery", true).commit();
        assertNull(new SambaDiscovery(context).createDiscoveries(null));
    }
}
