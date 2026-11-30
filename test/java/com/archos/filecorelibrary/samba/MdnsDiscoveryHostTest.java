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
import static org.junit.Assert.assertNull;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;

import androidx.test.core.app.ApplicationProvider;

import com.archos.filecorelibrary.NetworkHost;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowConnectivityManager;
import org.robolectric.shadows.ShadowNetwork;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** mDNS SMB results must become usable smb:// URIs, IPv6-only servers included. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24, 34})
public class MdnsDiscoveryHostTest {

    @Test
    public void ipv4StaysAsIs() throws Exception {
        assertEquals("192.168.1.10", MdnsDiscovery.smbHost(InetAddress.getByName("192.168.1.10")));
    }

    @Test
    public void routableIPv6IsBracketedInTheUri() throws Exception {
        String host = MdnsDiscovery.smbHost(InetAddress.getByName("2001:db8:0:0:0:0:0:5"));
        assertEquals("2001:db8::5", host);
        assertEquals("smb://[2001:db8::5]/", NetworkHost.buildUri("smb", host, -1, "/"));
        assertEquals("fd00::5", MdnsDiscovery.smbHost(InetAddress.getByName("fd00::5")));
    }

    @Test
    public void scopeIdOfRoutableIPv6IsDropped() throws Exception {
        byte[] bytes = InetAddress.getByName("2001:db8::5").getAddress();
        assertEquals("2001:db8::5", MdnsDiscovery.smbHost(Inet6Address.getByAddress(null, bytes, 3)));
    }

    @Test
    public void nonUnicastAddressesAreSkipped() throws Exception {
        for (String address : new String[]{"ff02::1", "::", "::1", "fec0::1", "224.0.0.251", "0.0.0.0", "127.0.0.1"})
            assertNull(address, MdnsDiscovery.smbHost(InetAddress.getByName(address)));
    }

    @Test
    public void dualStackClientPrefersIPv4() throws Exception {
        assertEquals(InetAddress.getByName("fd00::5"),
                MdnsDiscovery.pickAddress(addresses("ff02::1", "fe80::1", "fd00::5"), true));
        assertEquals(InetAddress.getByName("192.168.1.10"),
                MdnsDiscovery.pickAddress(addresses("fd00::5", "224.0.0.251", "192.168.1.10"), true));
        assertNull(MdnsDiscovery.pickAddress(addresses("ff02::1", "fe80::1"), true));
    }

    @Test
    public void ipv6OnlyClientPrefersIPv6() throws Exception {
        assertEquals(InetAddress.getByName("fd00::5"),
                MdnsDiscovery.pickAddress(addresses("192.168.1.10", "ff02::1", "fd00::5"), false));
        // IPv4 stays a fallback: local address detection can miss an IPv4 address
        assertEquals(InetAddress.getByName("192.168.1.10"),
                MdnsDiscovery.pickAddress(addresses("fe80::1", "192.168.1.10"), false));
    }

    @Test
    public void advertisedPortIsKept() throws Exception {
        InetAddress server = InetAddress.getByName("fd00::5");
        assertEquals("smb://[fd00::5]:1445/", MdnsDiscovery.smbUri(server, 1445));
        assertEquals("smb://[fd00::5]/", MdnsDiscovery.smbUri(server, 445));
        assertEquals("smb://[fd00::5]/", MdnsDiscovery.smbUri(server, 0));
        assertEquals("smb://192.168.1.10:1445/", MdnsDiscovery.smbUri(InetAddress.getByName("192.168.1.10"), 1445));
        assertNull(MdnsDiscovery.smbUri(InetAddress.getByName("ff02::1"), 445));
    }

    private static List<InetAddress> addresses(String... literals) throws Exception {
        List<InetAddress> list = new ArrayList<>();
        for (String literal : literals) list.add(InetAddress.getByName(literal));
        return list;
    }

    @Test
    public void linkLocalIPv6IsSkipped() throws Exception {
        assertNull(MdnsDiscovery.smbHost(InetAddress.getByName("fe80::1")));
        byte[] bytes = InetAddress.getByName("fe80::1").getAddress();
        assertNull(MdnsDiscovery.smbHost(Inet6Address.getByAddress(null, bytes, 3)));
        assertNull(MdnsDiscovery.smbHost(null));
    }

    @Test
    public void linkAddressesDecideTheFamily() throws Exception {
        assertTrue(MdnsDiscovery.linkHasIPv4(Arrays.asList(InetAddress.getByName("fd00::8"), InetAddress.getByName("192.168.30.8")), false));
        assertFalse(MdnsDiscovery.linkHasIPv4(Arrays.asList(InetAddress.getByName("fd00::8")), true));
        assertTrue(MdnsDiscovery.linkHasIPv4(new ArrayList<>(), true));
        assertFalse(MdnsDiscovery.linkHasIPv4(null, false));
    }

    // IPv4 on Ethernet must not make a service found on IPv6-only Wi-Fi register its IPv4 address
    @Test
    @Config(sdk = 34)
    public void serviceNetworkDecidesTheFamily() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        Network wifi = ShadowNetwork.newInstance(101);
        LinkProperties lp = new LinkProperties();
        ReflectionHelpers.callInstanceMethod(lp, "addLinkAddress", ClassParameter.from(LinkAddress.class,
                ReflectionHelpers.callConstructor(LinkAddress.class,
                        ClassParameter.from(InetAddress.class, InetAddress.getByName("fd00::8")),
                        ClassParameter.from(int.class, 64))));
        ShadowConnectivityManager shadow = Shadow.extract(context.getSystemService(Context.CONNECTIVITY_SERVICE));
        shadow.setLinkProperties(wifi, lp);

        List<String> found = new ArrayList<>();
        InternalDiscoveryListener listener = new InternalDiscoveryListener() {
            @Override
            public void onShareFound(InternalDiscovery source, String workgroupName, String shareName, String shareAddress) {
                found.add(shareAddress);
            }

            @Override
            public void onInternalDiscoveryEnd(InternalDiscovery discovery, boolean aborted) { }
        };
        // the client-wide preference comes from the IPv4 Ethernet link
        MdnsDiscovery discovery = new MdnsDiscovery(listener, context, 10000, true);
        NsdServiceInfo info = new NsdServiceInfo();
        info.setServiceName("NAS");
        info.setServiceType("_smb._tcp");
        info.setPort(445);
        info.setNetwork(wifi);
        info.setHostAddresses(Arrays.asList(InetAddress.getByName("192.168.50.5"), InetAddress.getByName("fd00::5")));
        resolveListener(discovery, info).onServiceResolved(info);
        assertEquals(List.of("smb://[fd00::5]/"), found);
    }

    private static NsdManager.ResolveListener resolveListener(MdnsDiscovery discovery, NsdServiceInfo info) throws Exception {
        Class<?> type = Class.forName(MdnsDiscovery.class.getName() + "$MdnsResolveListener");
        Constructor<?> constructor = type.getDeclaredConstructor(MdnsDiscovery.class, NsdServiceInfo.class, int.class);
        constructor.setAccessible(true);
        return (NsdManager.ResolveListener) constructor.newInstance(discovery, info, 0);
    }
}
