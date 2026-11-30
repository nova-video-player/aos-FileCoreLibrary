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

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** A discovered share must be opened on the port its server advertised. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24, 34})
public class ShareUriTest {

    @Test
    public void namedShareKeepsAdvertisedPort() {
        assertEquals("smb://NAS:1445/", new Share("NAS", "smb://[fd00::5]:1445/", "nogroup").toUri().toString());
        assertEquals("smb://NAS:1445/", new Share("NAS", "smb://192.168.1.10:1445/", "nogroup").toUri().toString());
    }

    @Test
    public void nameWithUriDelimiterOpensTheAddress() {
        assertEquals("smb://[fd00::5]:1445/", new Share("STUDIO #2", "smb://[fd00::5]:1445/", "nogroup").toUri().toString());
        assertEquals("smb://192.168.1.10/", new Share("A/B", "smb://192.168.1.10/", "nogroup").toUri().toString());
    }

    @Test
    public void nameWithSpaceIsKept() {
        assertEquals("smb://MY NAS:1445/", new Share("MY NAS", "smb://192.168.1.10:1445/", "nogroup").toUri().toString());
    }

    @Test
    public void defaultPortStaysImplicit() {
        assertEquals("smb://NAS/", new Share("NAS", "smb://[fd00::5]/", "nogroup").toUri().toString());
    }

    @Test
    public void unnamedShareUsesItsAddress() {
        assertEquals("smb://[fd00::5]:1445/", new Share("", "smb://[fd00::5]:1445/", "nogroup").toUri().toString());
    }
}
