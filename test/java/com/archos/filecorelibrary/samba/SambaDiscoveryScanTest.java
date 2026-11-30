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

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

/** A refreshed server address must not be overwritten by a late result of an older scan. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24, 34})
public class SambaDiscoveryScanTest {

    private final Context context = ApplicationProvider.getApplicationContext();
    private SambaDiscovery samba;

    /** Probe that does nothing by itself: the test delivers its results and its end. */
    private static class FakeDiscovery implements InternalDiscovery {
        @Override public void start() { }
        @Override public void run_blocking() { }
        @Override public void abort() { }
        @Override public boolean isAlive() { return false; }
    }

    @Before
    public void setUp() {
        SambaDiscovery.flushShareNameResolver();
        samba = new SambaDiscovery(context);
    }

    @After
    public void tearDown() {
        samba.abort();
        SambaDiscovery.flushShareNameResolver();
    }

    // what start() does once it knows which probes run
    private FakeDiscovery scan() {
        samba.abort();
        FakeDiscovery discovery = new FakeDiscovery();
        samba.startDiscoveries(List.of(discovery));
        return discovery;
    }

    @Test
    public void timedOutScanStillPublishesUntilRefresh() {
        FakeDiscovery first = scan();
        samba.onInternalDiscoveryEnd(first, false);
        samba.onShareFound(first, "nogroup", "NAS", "smb://[fd00::1]/");
        assertEquals("fd00::1", SambaDiscovery.getIpFromShareName("NAS"));
    }

    @Test
    public void refreshAfterTimeoutIgnoresOldScan() {
        FakeDiscovery first = scan();
        // the timeout removes the scan from the running probes, so the refresh cannot abort it
        samba.onInternalDiscoveryEnd(first, false);
        FakeDiscovery second = scan();
        samba.onShareFound(second, "nogroup", "NAS", "smb://[fd00::2]/");
        samba.onShareFound(first, "nogroup", "NAS", "smb://[fd00::1]/");
        assertEquals("fd00::2", SambaDiscovery.getIpFromShareName("NAS"));
        assertEquals(1, samba.getmWorkgroups().get("nogroup").getShares().size());
        assertEquals("smb://[fd00::2]/", samba.getmWorkgroups().get("nogroup").getShares().get(0).getAddress());
    }

    @Test
    public void abortDuringCallbackDropsResult() {
        FakeDiscovery first = scan();
        // a callback that already passed its own checks publishes after abort() returned
        samba.abort();
        samba.onShareFound(first, "nogroup", "NAS", "smb://[fd00::1]/");
        assertNull(SambaDiscovery.getIpFromShareName("NAS"));
        assertNull(samba.getmWorkgroups().get("nogroup"));
    }
}
