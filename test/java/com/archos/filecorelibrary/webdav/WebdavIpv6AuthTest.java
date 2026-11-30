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

package com.archos.filecorelibrary.webdav;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import android.net.Uri;

import androidx.test.core.app.ApplicationProvider;

import com.archos.filecorelibrary.samba.NetworkCredentialsDatabase;
import com.archos.filecorelibrary.samba.NetworkCredentialsDatabase.Credential;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.net.InetAddress;
import java.util.concurrent.TimeUnit;

import okhttp3.Credentials;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;

/** WebDAV credentials are attached for IPv6 servers, including IPv4-mapped literals. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24, 34})
public class WebdavIpv6AuthTest {

    private static final String EXPECTED = Credentials.basic("user", "secret");

    @Before
    public void setUp() {
        WebdavUtils.getInstance(ApplicationProvider.getApplicationContext());
    }

    @Test
    public void okHttpHostMatchesRequestHost() {
        assertEquals("::1", WebdavUtils.okHttpHost("::1"));
        assertEquals("200:db8::1", WebdavUtils.okHttpHost("0200:0db8::1"));
        assertEquals("192.0.2.1", WebdavUtils.okHttpHost("::ffff:192.0.2.1"));
        assertEquals("nas.lan", WebdavUtils.okHttpHost("NAS.lan"));
    }

    @Test
    public void attachesCredentialToIPv6Loopback() throws Exception {
        assertAuthorized("::1", "[::1]");
    }

    @Test
    public void attachesCredentialToIPv4MappedAddress() throws Exception {
        assertAuthorized("127.0.0.1", "[::ffff:127.0.0.1]");
    }

    private void assertAuthorized(String bindAddress, String uriHost) throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            // getSardine() may probe the server first: answer every request
            server.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) {
                    return new MockResponse().setResponseCode(200).setBody("ok");
                }
            });
            server.start(InetAddress.getByName(bindAddress), 0);
            String root = "webdav://" + uriHost + ":" + server.getPort() + "/";
            NetworkCredentialsDatabase.getInstance().addCredential(new Credential("user", "secret", root, "", true));
            Uri uri = Uri.parse(root + "file.mkv");
            WebdavUtils.peekInstance().getSardine(uri); // creates the client for this credential
            OkHttpClient client = WebdavUtils.peekInstance().getHttpClient(uri);
            String url = WebdavFile2.uriToHttp(uri).toString();
            client.newCall(new Request.Builder().url(url).build()).execute().close();
            RecordedRequest recorded;
            do {
                recorded = server.takeRequest(5, TimeUnit.SECONDS);
                assertNotNull("request for /file.mkv not received", recorded);
            } while (!"/file.mkv".equals(recorded.getPath()));
            assertEquals(EXPECTED, recorded.getHeader("Authorization"));
        }
    }
}
