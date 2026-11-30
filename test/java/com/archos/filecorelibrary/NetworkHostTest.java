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

package com.archos.filecorelibrary;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.net.Uri;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24, 34})
public class NetworkHostTest {

    @Test
    // SDK 24 stands for the API 23 floor: android.net.Uri splits the host at the first ':' up to Android 9
    public void parsesBracketedIPv6WithPortOnEverySdk() {
        Uri uri = Uri.parse("webdav://[200:db8::1]:8080/dir/");
        assertEquals("200:db8::1", NetworkHost.host(uri));
        assertEquals("[200:db8::1]", NetworkHost.uriHost(uri));
        assertEquals(8080, NetworkHost.port(uri));
    }

    @Test
    public void parsesBracketedIPv6WithoutPortOnEverySdk() {
        Uri uri = Uri.parse("webdav://[200:db8::1]/");
        assertEquals("200:db8::1", NetworkHost.host(uri));
        assertEquals(-1, NetworkHost.port(uri));
    }

    @Test
    public void parsesUserInfoBeforeBracketedHost() {
        Uri uri = Uri.parse("sftp://us%3Aer%40x@[::1]:2222/");
        NetworkHost.HostPort hp = NetworkHost.parse(uri);
        assertEquals("us%3Aer%40x", hp.userInfo);
        assertEquals("::1", hp.host);
        assertEquals(2222, hp.port);
    }

    @Test
    public void parsesIPv4AndNames() {
        assertEquals("192.168.1.2", NetworkHost.host(Uri.parse("smb://192.168.1.2:445/share/")));
        assertEquals(445, NetworkHost.port(Uri.parse("smb://192.168.1.2:445/share/")));
        assertEquals("nas.lan", NetworkHost.host(Uri.parse("ftp://nas.lan/")));
        assertEquals(-1, NetworkHost.port(Uri.parse("ftp://nas.lan/")));
    }

    @Test
    public void canonicalizesIPv6TextForms() {
        assertEquals("::1", NetworkHost.normalize("::1"));
        assertEquals("::1", NetworkHost.normalize("[::1]"));
        assertEquals("200:db8::1", NetworkHost.normalize("200:db8::1"));
        assertEquals("200:db8::1", NetworkHost.normalize("0200:0DB8:0:0:0:0:0:1"));
        assertEquals("0:1:2:3:4:5:6:7", NetworkHost.normalize("::1:2:3:4:5:6:7"));
        assertEquals("1:2:3:4:5:6:7:0", NetworkHost.normalize("1:2:3:4:5:6:7::"));
        assertEquals("::ffff:192.0.2.1", NetworkHost.normalize("::ffff:192.0.2.1"));
        assertEquals("::ffff:192.0.2.1", NetworkHost.normalize("[::ffff:c000:201]"));
        assertEquals("2001:db8::1:0:0:1", NetworkHost.normalize("2001:db8:0:0:1:0:0:1"));
        assertEquals("::", NetworkHost.normalize("0:0:0:0:0:0:0:0"));
    }

    @Test
    public void replacesBareOrBracketedLeadingHost() {
        assertEquals("NAS/share", NetworkHost.replaceLeadingHost("10.0.0.1/share", "10.0.0.1", "NAS"));
        assertEquals("NAS/share", NetworkHost.replaceLeadingHost("[2001:db8::5]/share", "2001:db8::5", "NAS"));
        assertEquals("NAS", NetworkHost.replaceLeadingHost("2001:db8::5", "2001:db8::5", "NAS"));
        assertEquals("other/share", NetworkHost.replaceLeadingHost("other/share", "2001:db8::5", "NAS"));
    }

    @Test
    public void recognizesScopedIPv6InUri() {
        assertTrue(NetworkHost.isScopedIPv6Uri("webdav://[fe80::1%25wlan0]/Movies/"));
        assertTrue(NetworkHost.isScopedIPv6Uri("smb://user@[fe80::1%25wlan0]:445/share/"));
        assertFalse(NetworkHost.isScopedIPv6Uri("webdav://[fd00::5]/Movies/"));
        assertFalse(NetworkHost.isScopedIPv6Uri("smb://nas/[fe80::1%25wlan0]/"));
        assertFalse(NetworkHost.isScopedIPv6Uri("smb://"));
        assertFalse(NetworkHost.isScopedIPv6Uri(null));
    }

    @Test
    public void recognizesScopedIPv6() {
        String[] scoped = {"fe80::1%wlan0", "fe80::1%3", "[fe80::1%25wlan0]", " fe80::1%wlan0 "};
        for (String host : scoped) {
            assertTrue(host, NetworkHost.isScopedIPv6(host));
            assertFalse(host, NetworkHost.isValid(host));
        }
        String[] other = {"fe80::1", "[::1]", "nas%1", "fe80::1%", "%wlan0", "1::2::3%wlan0", null};
        for (String host : other) assertFalse(String.valueOf(host), NetworkHost.isScopedIPv6(host));
    }

    @Test
    public void validatesHosts() {
        String[] valid = {"::1", "[::1]", "200:db8::1", "[200:db8::1]", "::1:2:3:4:5:6:7",
                "1:2:3:4:5:6:7::", "::ffff:192.0.2.1", "[::ffff:192.0.2.1]", "192.168.0.1",
                "nas.lan", "media.example.com", "NAS-01", "my-media-server", "my-media-server1",
                "synology-ds920plus", "xxx.website", "-nas-", "a23456789012345678901234567890123456789012345678901234567890123"};
        for (String host : valid) assertTrue(host, NetworkHost.isValid(host));
        String[] invalid = {"fe80::1%wlan0", "[fe80::1%25wlan0]", "1::2::3", "1:2:3:4:5:6:7:8:9",
                "[::1", "::1]", "[nas.lan]", "12345::1", "::g", "256.1.1.1", "", "nas_1", "-long-media-server-",
                "a234567890123456789012345678901234567890123456789012345678901234"};
        for (String host : invalid) assertFalse(host, NetworkHost.isValid(host));
    }

    @Test
    public void buildsUrisWithBracketsOnlyForIPv6() {
        assertEquals("webdav://[200:db8::1]:8080/dir", NetworkHost.buildUri("webdav", "200:db8::1", 8080, "/dir"));
        assertEquals("webdav://[::1]/", NetworkHost.buildUri("webdav", "[0:0::1]", -1, ""));
        assertEquals("smb://nas/share", NetworkHost.buildUri("smb", "nas", -1, "share"));
        Uri uri = Uri.parse(NetworkHost.buildUri("ftp", "200:db8::1", 21, "/"));
        assertEquals("200:db8::1", NetworkHost.host(uri));
        assertEquals(21, NetworkHost.port(uri));
    }

    @Test
    public void canonicalUriRewritesAuthorityOnly() {
        assertEquals("webdav://[200:db8::1]:8080/a:b/",
                NetworkHost.canonicalUri("webdav://[0200:0db8:0:0:0:0:0:1]:8080/a:b/"));
        assertEquals("ftp://nas.lan:8080/", NetworkHost.canonicalUri("ftp://nas.lan%3A8080/"));
        assertEquals("smb://nas/share/", NetworkHost.canonicalUri("smb://nas/share/"));
    }

    @Test
    public void comparableKeyMatchesSpellingsOfTheSameServer() {
        String formKey = NetworkHost.comparableKey("webdav://[200:db8::1]:80/dir/");
        assertEquals(formKey, NetworkHost.comparableKey("webdav://[0200:0db8::0:1]/dir/"));
        assertEquals(NetworkHost.comparableKey("ftp://nas.lan:21/"), NetworkHost.comparableKey("ftp://nas.lan%3A21/"));
        assertEquals(NetworkHost.comparableKey("ftp://NAS.lan/"), NetworkHost.comparableKey("ftp://nas.lan:21/"));
        assertNull(NetworkHost.comparableKey("webdav://200:db8::1:8080/"));
    }

    @Test
    public void replaceHostIsLiteralAndAuthorityOnly() {
        assertEquals("smb://[200:db8::1]/dir/",
                NetworkHost.replaceHost("smb://[200:db8::1]/dir/", "[200:db8::1]", "[200:db8::1]"));
        assertEquals("smb://10.0.0.1/nas/nas.mkv",
                NetworkHost.replaceHost("smb://nas/nas/nas.mkv", "nas", "10.0.0.1"));
        assertEquals("smb://nas/share/10.0.0.1x/",
                NetworkHost.replaceHost("smb://10.0.0.1/share/10.0.0.1x/", "10.0.0.1", "nas"));
        assertEquals("smb://other/x", NetworkHost.replaceHost("smb://other/x", "10.0.0.1", "nas"));
        assertEquals("nas/", NetworkHost.replaceLeadingHost("10.0.0.1/", "10.0.0.1", "nas"));
        assertEquals("10x0y0z1/", NetworkHost.replaceLeadingHost("10x0y0z1/", "10.0.0.1", "nas"));
    }

    @Test
    public void rejectsNonAsciiDigitsAndZeroPaddedIPv4() {
        assertFalse(NetworkHost.isValid("２００１:db8::1"));
        assertFalse(NetworkHost.isValid("010.000.000.001"));
        assertFalse(NetworkHost.isValid("::ffff:010.0.0.1"));
        assertTrue(NetworkHost.isValid("10.0.0.1"));
        assertTrue(NetworkHost.isValid("0.0.0.0"));
    }

    @Test
    public void canonicalUriNeverIntroducesDelimiters() {
        // escapes other than the legacy ':' and brackets are rejected, URI left unchanged
        assertEquals("webdav://evil%2Fx/", NetworkHost.canonicalUri("webdav://evil%2Fx/"));
        assertEquals("webdav://a%40b/", NetworkHost.canonicalUri("webdav://a%40b/"));
        assertNull(NetworkHost.parseAuthority("evil%2Fx"));
        assertNull(NetworkHost.parseAuthority("a%40b:80"));
        // user info and path keep their boundaries
        assertEquals("sftp://u%40x:p%2F@[::1]:22/a%2Fb/c",
                NetworkHost.canonicalUri("sftp://u%40x:p%2F@[0::1]:22/a%2Fb/c"));
        assertEquals("ftp://[::1]:21/", NetworkHost.canonicalUri("ftp://%5B::1%5D%3A21/"));
    }

    @Test
    public void comparableKeyIgnoresPathEscapingButKeepsEncodedSlash() {
        assertEquals(NetworkHost.comparableKey("webdav://nas/My Movies/"),
                NetworkHost.comparableKey("webdav://nas/My%20Movies/"));
        assertEquals(NetworkHost.comparableKey("smb://nas/Filmé/"),
                NetworkHost.comparableKey("smb://nas/Film%C3%A9/"));
        assertFalse(NetworkHost.comparableKey("webdav://nas/a%2Fb/")
                .equals(NetworkHost.comparableKey("webdav://nas/a/b/")));
        // '#' and '?' are folder characters in credential keys, never a query or fragment
        assertEquals(NetworkHost.comparableKey("webdav://nas/Films/#Archive/"),
                NetworkHost.comparableKey("webdav://nas/Films/%23Archive/"));
        assertFalse(NetworkHost.comparableKey("webdav://nas/Films/#Archive/")
                .equals(NetworkHost.comparableKey("webdav://nas/Films/")));
        assertEquals(NetworkHost.comparableKey("webdav://nas/What?/"),
                NetworkHost.comparableKey("webdav://nas/What%3F/"));
    }

    @Test
    public void comparableKeyKeepsSupplementaryCharacters() {
        String movie = "🎬";
        String music = "🎵";
        assertEquals(NetworkHost.comparableKey("webdav://nas/" + movie + "%20Night/"),
                NetworkHost.comparableKey("webdav://nas/%F0%9F%8E%AC%20Night/"));
        assertEquals(NetworkHost.comparableKey("webdav://nas/" + movie + "%20Night/"),
                NetworkHost.comparableKey("webdav://nas/" + movie + " Night/"));
        assertFalse(NetworkHost.comparableKey("webdav://nas/" + movie + "%20Night/")
                .equals(NetworkHost.comparableKey("webdav://nas/" + music + "%20Night/")));
        assertTrue(NetworkHost.comparableKey("webdav://nas/" + movie + "%20Night/").contains(movie + " Night"));
    }

    @Test
    public void typedFolderNamesRoundTripThroughFormUris() {
        // the forms receive decoded folder names and escape them with FileUtils.escapeUriPathDelimiters
        String hash = "webdav://nas" + FileUtils.escapeUriPathDelimiters("/Films/#Archive/");
        String percent = "webdav://nas" + FileUtils.escapeUriPathDelimiters("/Films/%23Archive/");
        assertEquals("webdav://nas/Films/%23Archive/", hash);
        assertEquals("webdav://nas/Films/%2523Archive/", percent);
        assertEquals("/Films/#Archive/", Uri.parse(hash).getPath());
        assertEquals("/Films/%23Archive/", Uri.parse(percent).getPath());
        assertFalse(NetworkHost.comparableKey(hash).equals(NetworkHost.comparableKey(percent)));
        assertEquals("webdav://nas/My Movies/", "webdav://nas" + FileUtils.escapeUriPathDelimiters("/My Movies/"));
    }

    @Test
    public void folderKeyIgnoresTrailingSlash() {
        assertEquals(NetworkHost.folderKey("ftp://nas/Movies/"), NetworkHost.folderKey("ftp://nas:21/Movies"));
        assertEquals("ftp://nas:21", NetworkHost.folderKey("ftp://nas/"));
        assertFalse(NetworkHost.folderKey("ftp://nas/Movies").equals(NetworkHost.folderKey("ftp://nas/Movies2")));
    }
}
