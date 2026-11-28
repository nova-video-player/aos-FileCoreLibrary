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
import static org.junit.Assert.assertNull;

import android.net.Uri;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class FileUtilsUriTest {

    @Test
    public void testUriWithHashInPathAndFilename() {
        // Test parent URL and child URI building with '#' in folder and filename
        Uri videoUri = Uri.parse("smb://server/download/%23/%23Alive.mkv");
        Uri parentUri = FileUtils.getParentUrl(videoUri);
        assertEquals("smb://server/download/%23/", parentUri.toString());

        Uri nfoUri = FileUtils.buildChildUri(parentUri, "#Alive.archos.nfo");
        assertEquals("smb://server/download/%23/%23Alive.archos.nfo", nfoUri.toString());

        Uri posterUri = FileUtils.buildChildUri(parentUri, "#Alive-poster.archos.jpg");
        assertEquals("smb://server/download/%23/%23Alive-poster.archos.jpg", posterUri.toString());

        // Test decoding for jcifs SmbFile
        String decoded = FileUtils.decodeUri(nfoUri);
        assertEquals("smb://server/download/#/#Alive.archos.nfo", decoded);
    }

    @Test
    public void testUriWithHashInFilenameOnly() {
        Uri videoUri = Uri.parse("smb://server/download/agent%23823.mkv");
        Uri parentUri = FileUtils.getParentUrl(videoUri);
        assertEquals("smb://server/download/", parentUri.toString());

        Uri nfoUri = FileUtils.buildChildUri(parentUri, "agent#823.archos.nfo");
        assertEquals("smb://server/download/agent%23823.archos.nfo", nfoUri.toString());

        String decoded = FileUtils.decodeUri(nfoUri);
        assertEquals("smb://server/download/agent#823.archos.nfo", decoded);
    }

    @Test
    public void testRemoveLastSegmentRootAndAncestors() {
        // Server root has no parent segment
        assertNull(FileUtils.removeLastSegment(Uri.parse("smb://10.0.2.3/")));
        assertNull(FileUtils.removeLastSegment(Uri.parse("smb://10.0.2.3")));
        assertNull(FileUtils.removeLastSegment(Uri.parse("smb:///")));
        assertNull(FileUtils.removeLastSegment(Uri.parse("file:///")));

        // Share root returns server root
        assertEquals("smb://10.0.2.3/", FileUtils.removeLastSegment(Uri.parse("smb://10.0.2.3/share/")).toString());
        assertEquals("smb://10.0.2.3/", FileUtils.removeLastSegment(Uri.parse("smb://10.0.2.3/share")).toString());

        // Subdirectory returns parent directory
        assertEquals("smb://10.0.2.3/share/", FileUtils.removeLastSegment(Uri.parse("smb://10.0.2.3/share/sub/")).toString());
        assertEquals("smb://10.0.2.3/share/sub/", FileUtils.removeLastSegment(Uri.parse("smb://10.0.2.3/share/sub/file.mkv")).toString());
    }

    @Test
    public void testEncodeAndDecodeEmptyAndRootUris() {
        assertEquals("smb://10.0.2.3/", FileUtils.encodeUri(Uri.parse("smb://10.0.2.3/")).toString());
        assertEquals("smb://10.0.2.3", FileUtils.encodeUri(Uri.parse("smb://10.0.2.3")).toString());
        assertEquals("smb://", FileUtils.encodeUri(Uri.parse("smb://")).toString());

        assertEquals("smb://10.0.2.3/", FileUtils.decodeUri(Uri.parse("smb://10.0.2.3/")));
        assertEquals("smb://10.0.2.3", FileUtils.decodeUri(Uri.parse("smb://10.0.2.3")));
        assertEquals("smb://", FileUtils.decodeUri(Uri.parse("smb://")));
    }

    @Test
    public void testUriWithCustomPort() {
        Uri uri = Uri.parse("smb://10.0.2.3:4455/share/dir/%23Alive.mkv");
        assertEquals("smb://10.0.2.3:4455/share/dir/", FileUtils.getParentUrl(uri).toString());
        assertEquals("smb://10.0.2.3:4455/share/", FileUtils.getParentUrl(FileUtils.getParentUrl(uri)).toString());
        assertEquals("smb://10.0.2.3:4455/", FileUtils.getParentUrl(FileUtils.getParentUrl(FileUtils.getParentUrl(uri))).toString());
        assertNull(FileUtils.getParentUrl(FileUtils.getParentUrl(FileUtils.getParentUrl(FileUtils.getParentUrl(uri)))));

        Uri parent = Uri.parse("smb://10.0.2.3:4455/share/dir/");
        Uri child = FileUtils.buildChildUri(parent, "#Alive.archos.nfo");
        assertEquals("smb://10.0.2.3:4455/share/dir/%23Alive.archos.nfo", child.toString());

        String decoded = FileUtils.decodeUri(child);
        assertEquals("smb://10.0.2.3:4455/share/dir/#Alive.archos.nfo", decoded);
    }

    @Test
    public void testSpacesAndBracketsStayLiteral() {
        // spaces and brackets are valid in a path and must not be percent-encoded, otherwise the
        // same file gets a second, different URI in the media database
        assertEquals("smb://server/download/the test/",
                FileUtils.getParentUrl(Uri.parse("smb://server/download/the test/my movie.mkv")).toString());
        assertEquals("smb://server/download/the test/",
                FileUtils.removeLastSegment(Uri.parse("smb://server/download/the test/my movie.mkv")).toString());

        Uri parent = Uri.parse("smb://server/download/the test/");
        Uri child = FileUtils.buildChildUri(parent, "My Movie [1080p].mkv");
        assertEquals("smb://server/download/the test/My Movie [1080p].mkv", child.toString());
        assertEquals("My Movie [1080p].mkv", FileUtils.getName(child));

        // '#' and '?' must still be escaped so the path survives a parse/format round trip
        Uri hashChild = FileUtils.buildChildUri(parent, "#Alive.mkv");
        assertEquals("smb://server/download/the test/%23Alive.mkv", hashChild.toString());
        assertEquals("#Alive.mkv", FileUtils.getName(hashChild));
        assertEquals("smb://server/download/the test/#Alive.mkv", FileUtils.decodeUri(hashChild));

        // the folder path shown to the user is decoded so a folder named '#' is not displayed as %23
        assertEquals("smb://server/download/#", FileUtils.decodeUri(Uri.parse("smb://server/download/%23")));
    }

    @Test
    public void testPercentInName() {
        Uri parent = Uri.parse("smb://server/share/Movies/");
        Uri child = FileUtils.buildChildUri(parent, "Movie 100% Quality #1.mkv");
        assertEquals("smb://server/share/Movies/Movie 100%25 Quality %231.mkv", child.toString());
        assertEquals("Movie 100% Quality #1.mkv", FileUtils.getName(child));
        assertEquals("smb://server/share/Movies/Movie 100% Quality #1.mkv", FileUtils.decodeUri(child));
        assertEquals("smb://server/share/Movies/Movie%20100%25%20Quality%20%231.mkv",
                FileUtils.encodeUri(child).toString());

        Uri percentOnly = FileUtils.buildChildUri(parent, "100%.mkv");
        assertEquals("smb://server/share/Movies/100%25.mkv", percentOnly.toString());
        assertEquals("100%.mkv", FileUtils.getName(percentOnly));
        assertEquals("Movie 100% Quality.mkv",
                FileUtils.getName(Uri.parse("smb://server/share/Movies/Movie 100% Quality.mkv")));

        Uri existingEscape = FileUtils.buildChildUri(parent, "100%25.mkv");
        assertEquals("smb://server/share/Movies/100%2525.mkv", existingEscape.toString());
        assertEquals("100%25.mkv", FileUtils.getName(existingEscape));

        Uri oneHexDigit = FileUtils.buildChildUri(parent, "100%2.mkv");
        assertEquals("smb://server/share/Movies/100%252.mkv", oneHexDigit.toString());
        assertEquals("100%2.mkv", FileUtils.getName(oneHexDigit));

        Uri hexPair = FileUtils.buildChildUri(parent, "50%50.mkv");
        assertEquals("smb://server/share/Movies/50%2550.mkv", hexPair.toString());
        assertEquals("50%50.mkv", FileUtils.getName(hexPair));

        String localPath = "/storage/Movie 100% Quality.mkv";
        Uri localUri = Uri.parse("file://" + FileUtils.escapeUriPathDelimiters(localPath));
        assertEquals("file:///storage/Movie 100%25 Quality.mkv", localUri.toString());
        assertEquals(localPath, localUri.getPath());
        assertEquals(localPath, FileUtils.getMediaDbPath(localUri));
    }

    @Test
    public void testOrdinaryNameStaysLiteral() {
        assertEquals("My Movie [1080p].mkv", FileUtils.escapeUriPathDelimiters("My Movie [1080p].mkv"));
        assertEquals("Amélie.mkv", FileUtils.escapeUriPathDelimiters("Amélie.mkv"));
        assertEquals("My Movie [1080p].mkv", FileUtils.getName(Uri.parse("file:///storage/My Movie [1080p].mkv")));
        assertEquals("/storage/My Movie [1080p].mkv",
                FileUtils.getMediaDbPath(Uri.parse("file:///storage/My%20Movie%20%5B1080p%5D.mkv")));

        String localPath = "/storage/My Movie [1080p].mkv";
        Uri localUri = Uri.parse("file://" + FileUtils.escapeUriPathDelimiters(localPath));
        assertEquals("file:///storage/My Movie [1080p].mkv", localUri.toString());
        assertEquals(localPath, localUri.getPath());
    }

    @Test
    public void testGetMediaDbPath() {
        assertEquals("/storage/emulated/0/Movies/My Movie [1080p].mkv",
                FileUtils.getMediaDbPath(Uri.parse("file:///storage/emulated/0/Movies/My Movie [1080p].mkv")));
        assertEquals("/storage/emulated/0/Movies/Movie 100% Quality.mkv",
                FileUtils.getMediaDbPath(Uri.parse("file:///storage/emulated/0/Movies/Movie 100%25 Quality.mkv")));
        assertEquals("/storage/emulated/0/Movies/Movie 100%25 Quality.mkv",
                FileUtils.getMediaDbPath(Uri.parse("/storage/emulated/0/Movies/Movie 100%25 Quality.mkv")));
        assertEquals("/storage/emulated/0/Movies/50%50.mkv",
                FileUtils.getMediaDbPath(Uri.parse("file:///storage/emulated/0/Movies/50%2550.mkv")));
        assertEquals("/storage/emulated/0/Movies/Movie 100% Quality.mkv",
                FileUtils.getMediaDbPath(Uri.parse("/storage/emulated/0/Movies/Movie 100% Quality.mkv")));
        assertEquals("/storage/emulated/0/Movies/50%50.mkv",
                FileUtils.getMediaDbPath(Uri.parse("/storage/emulated/0/Movies/50%50.mkv")));
        assertEquals("smb://server/share/Movies/Movie 100%25 Quality.mkv",
                FileUtils.getMediaDbPath(Uri.parse("smb://server/share/Movies/Movie 100%25 Quality.mkv")));
    }

    @Test
    public void testGetNameWithQueryParams() {
        Uri contentUri = Uri.parse("content://com.archos.media.videocommunity/external/video/media/12345?blocking=1&orig_id=12345");
        assertEquals("12345", FileUtils.getName(contentUri));

        Uri httpUri = Uri.parse("https://example.com/videos/movie.mp4?token=secret&expires=123456");
        assertEquals("movie.mp4", FileUtils.getName(httpUri));

        Uri smbUri = Uri.parse("smb://server/share/dir/%23Alive.mkv");
        assertEquals("#Alive.mkv", FileUtils.getName(smbUri));
    }
}
