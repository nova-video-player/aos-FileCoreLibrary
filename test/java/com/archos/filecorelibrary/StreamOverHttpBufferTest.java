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

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.net.Uri;

import androidx.test.core.app.ApplicationProvider;

import com.archos.environment.ArchosUtils;
import com.archos.filecorelibrary.ftp.FTPFile2;
import com.archos.filecorelibrary.ftp.FtpFileEditor;
import com.archos.filecorelibrary.jcifs.JcifsFileEditor;
import com.archos.filecorelibrary.localstorage.JavaFile2;
import com.archos.filecorelibrary.localstorage.LocalStorageFileEditor;
import com.archos.filecorelibrary.sftp.SftpFileEditor;
import com.archos.filecorelibrary.smbj.SmbjFileEditor;
import com.archos.filecorelibrary.sshj.SshjFileEditor;

import org.apache.commons.net.ftp.FTPFile;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.rules.TemporaryFolder;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class StreamOverHttpBufferTest {
    private static final int MIB = 1024 * 1024;
    private static final Uri SMB_URI = Uri.parse("smb://server/share/video.mkv");

    @Rule public TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void playbackBatchesJcifsButMetadataAndSidecarsStaySmall() throws Exception {
        StreamOverHttp playback = new StreamOverHttp(SMB_URI, null, StreamOverHttp.ReadMode.PLAYBACK);
        StreamOverHttp metadata = new StreamOverHttp(SMB_URI, null);
        try {
            FileEditor editor = new JcifsFileEditor(SMB_URI);
            assertFirstReadSize(MIB, playback.upstreamBufferSize(editor, true));
            assertFirstReadSize(65536, playback.upstreamBufferSize(editor, false));
            assertFirstReadSize(65536, metadata.upstreamBufferSize(editor, true));
        } finally {
            playback.close();
            metadata.close();
        }
    }

    @Test
    public void playbackRespectsActualBackendIncludingSmbjWithSmbScheme() throws Exception {
        StreamOverHttp proxy = new StreamOverHttp(SMB_URI, null, StreamOverHttp.ReadMode.PLAYBACK);
        try {
            FileEditor[] editors = {
                    new SmbjFileEditor(SMB_URI),
                    new SftpFileEditor(Uri.parse("sftp://server/video.mkv")),
                    new SshjFileEditor(Uri.parse("sshj://server/video.mkv")),
                    new LocalStorageFileEditor(Uri.parse("file:///video.mkv"), null)
            };
            for (FileEditor editor : editors) {
                assertFirstReadSize(81920, proxy.upstreamBufferSize(editor, true));
            }
        } finally {
            proxy.close();
        }
    }

    @Test
    public void metaFileConstructorPreservesPlaybackIntent() throws Exception {
        MetaFile2 file = new JavaFile2(temporaryFolder.newFile("video.mkv"));
        StreamOverHttp playback = new StreamOverHttp(file, null, StreamOverHttp.ReadMode.PLAYBACK);
        StreamOverHttp metadata = new StreamOverHttp(file, null);
        try {
            FileEditor editor = new JcifsFileEditor(SMB_URI);
            assertFirstReadSize(MIB, playback.upstreamBufferSize(editor, true));
            assertFirstReadSize(65536, metadata.upstreamBufferSize(editor, true));
        } finally {
            playback.close();
            metadata.close();
        }
    }

    @Test
    public void explicitBenchmarkSizeStillAppliesToOtherBackends() throws Exception {
        StreamOverHttp proxy = new StreamOverHttp(SMB_URI, null, 512 * 1024);
        try {
            assertFirstReadSize(512 * 1024, proxy.upstreamBufferSize(new SmbjFileEditor(SMB_URI), true));
        } finally {
            proxy.close();
        }
    }

    @Test
    public void metadataHttpTransferWorksWithSingleCreditBackend() throws Exception {
        assertHttpTransfer(false, StreamOverHttp.ReadMode.DEFAULT, 65536);
    }

    @Test
    public void unknownLengthMetadataHttpTransferWorksWithSingleCreditBackend() throws Exception {
        assertHttpTransfer(true, StreamOverHttp.ReadMode.DEFAULT, 65536);
    }

    @Test
    public void playbackHttpTransferRampsUpToOneMiBRefills() throws Exception {
        assertHttpTransfer(false, StreamOverHttp.ReadMode.PLAYBACK, MIB);
    }

    @Test
    public void unknownLengthPlaybackHttpTransferRampsUpToOneMiBRefills() throws Exception {
        assertHttpTransfer(true, StreamOverHttp.ReadMode.PLAYBACK, MIB);
    }

    private static void assertHttpTransfer(boolean unknownLength, StreamOverHttp.ReadMode mode, int refillSize) throws Exception {
        ArchosUtils.setGlobalContext(ApplicationProvider.getApplicationContext());
        int prefix = mode == StreamOverHttp.ReadMode.PLAYBACK ? 256 * 1024 : 0;
        RecordingInputStream source = new RecordingInputStream(prefix + 10 * MIB + 317);
        source.maxRequest = refillSize;
        StreamOverHttp proxy = new StreamOverHttp(SMB_URI, "video/mp4", mode) {
            @Override MetaFile2 getMetaFile(Uri uri) { return null; }
            @Override FileEditor getFileEditor(Uri uri) {
                return new JcifsFileEditor(uri) {
                    @Override public long length() { return unknownLength ? -1 : source.length; }
                    @Override public InputStream getInputStream(long from) { return source; }
                };
            }
        };
        HttpURLConnection connection = (HttpURLConnection)new URL(proxy.getUri("video.mkv").toString()).openConnection();
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(5000);
        try {
            assertEquals(200, connection.getResponseCode());
            assertEquals(unknownLength ? -1 : source.length, connection.getContentLength());
            try (InputStream input = connection.getInputStream()) {
                assertArrayEquals(expected(source.length), readAll(input));
            }
            for (int i = 0; i < prefix / 65536; i++) {
                assertEquals(Integer.valueOf(65536), source.requests.get(i));
            }
            assertEquals(Integer.valueOf(refillSize), source.requests.get(prefix / 65536));
            if (!unknownLength) assertEquals(Integer.valueOf(317), source.requests.get(source.requests.size() - 1));
        } finally {
            connection.disconnect();
            proxy.close();
        }
    }

    @Test
    public void sshjPlaybackLimitsInitialRequestsOnEachOpenEndedSeek() throws Exception {
        ArchosUtils.setGlobalContext(ApplicationProvider.getApplicationContext());
        Uri uri = Uri.parse("sftp://server/video.mkv");
        List<RecordingInputStream> sources = new ArrayList<>();
        StreamOverHttp proxy = new StreamOverHttp(uri, "video/mp4", StreamOverHttp.ReadMode.PLAYBACK) {
            @Override MetaFile2 getMetaFile(Uri target) { return null; }
            @Override FileEditor getFileEditor(Uri target) {
                return new SshjFileEditor(target) {
                    @Override public long length() { return MIB; }
                    @Override public InputStream getInputStream(long from, ReadOptions options) {
                        RecordingInputStream source = new RecordingInputStream(MIB);
                        source.position = (int) from;
                        sources.add(source);
                        return options.wrap(source);
                    }
                };
            }
        };
        try {
            byte[] data = expected(MIB);
            for (int start : new int[]{123, 4567}) {
                assertHttpResponse(proxy, "video.mkv", "bytes=" + start + "-", 206,
                        Arrays.copyOfRange(data, start, MIB), "bytes " + start + "-" + (MIB - 1) + "/" + MIB);
                assertTrue(proxy.awaitIdle(2000));
                List<Integer> requests = sources.get(sources.size() - 1).requests;
                assertEquals(java.util.Collections.nCopies(32, 8192), requests.subList(0, 32));
                assertEquals(Integer.valueOf(81920), requests.get(32));
            }
        } finally {
            proxy.close();
        }
    }

    @Test
    public void ftpPlaybackReusesKnownSizeAcrossRanges() throws Exception {
        checkFtpSize("ftp", StreamOverHttp.ReadMode.PLAYBACK, 1000, 0);
        checkFtpSize("ftps", StreamOverHttp.ReadMode.PLAYBACK, 1000, 0);
    }

    @Test
    public void ftpStillQueriesMissingSizesAndRefreshesMetadata() throws Exception {
        checkFtpSize("ftp", StreamOverHttp.ReadMode.PLAYBACK, 0, 2);
        checkFtpSize("ftps", StreamOverHttp.ReadMode.PLAYBACK, -1, 2);
        checkFtpSize("ftp", StreamOverHttp.ReadMode.DEFAULT, 800, 2);
    }

    private void checkFtpSize(String scheme, StreamOverHttp.ReadMode mode, long size, int expectedQueries)
            throws Exception {
        ArchosUtils.setGlobalContext(ApplicationProvider.getApplicationContext());
        byte[] content = expected(1000);
        AtomicInteger queries = new AtomicInteger();
        FTPFile entry = new FTPFile();
        entry.setName("video.mkv");
        entry.setType(FTPFile.FILE_TYPE);
        entry.setSize(size);
        FTPFile2 file = new FTPFile2(entry, Uri.parse(scheme + "://server/video.mkv"));
        entry.setName("video.srt");
        entry.setSize(800); // Stale listing. The sidecar still needs an independent lookup.
        FTPFile2 sidecar = new FTPFile2(entry, Uri.parse(scheme + "://server/video.srt"));
        StreamOverHttp proxy = new StreamOverHttp(file, "video/x-matroska", mode) {
            @Override public List<MetaFile2> getSubtitleList(Uri video) {
                return java.util.Collections.singletonList(sidecar);
            }

            @Override FileEditor getFileEditor(Uri uri) {
                return new FtpFileEditor(uri) {
                    @Override public long length() {
                        queries.incrementAndGet();
                        return content.length;
                    }

                    @Override public InputStream getInputStream(long from) {
                        return new ByteArrayInputStream(content, (int) from, content.length - (int) from);
                    }
                };
            }
        };
        try {
            assertHttpResponse(proxy, file.getName(), null, 200, content, null);
            assertHttpResponse(proxy, file.getName(), "bytes=-17", 206,
                    Arrays.copyOfRange(content, 983, 1000), "bytes 983-999/1000");
            assertEquals(expectedQueries, queries.get());
            assertHttpResponse(proxy, sidecar.getName(), null, 200, content, null);
            assertEquals(expectedQueries + 1, queries.get());
        } finally {
            proxy.close();
        }
    }

    @Test
    public void missingJcifsSizeIsRecoveredBeforeSeeking() throws Exception {
        checkJcifsSize(0, 1000, 206, 1);
    }

    @Test
    public void knownJcifsSizeNeedsNoExtraQuery() throws Exception {
        checkJcifsSize(1000, 0, 206, 0);
    }

    @Test
    public void failedJcifsSizeLookupKeepsSequentialPlayback() throws Exception {
        checkJcifsSize(0, -1, 200, 1);
        checkJcifsSize(0, 0, 200, 1);
    }

    private void checkJcifsSize(long listedSize, long remoteSize, int expectedStatus, int expectedQueries)
            throws Exception {
        ArchosUtils.setGlobalContext(ApplicationProvider.getApplicationContext());
        byte[] content = expected(1000);
        int[] queries = {0};
        MetaFile2 file = new JavaFile2(temporaryFolder.newFile()) {
            @Override public Uri getUri() { return SMB_URI; }
            @Override public String getName() { return "video.mkv"; }
            @Override public long length() { return listedSize; }
        };
        StreamOverHttp proxy = new StreamOverHttp(file, "video/x-matroska", StreamOverHttp.ReadMode.PLAYBACK) {
            @Override FileEditor getFileEditor(Uri uri) {
                return new JcifsFileEditor(uri) {
                    @Override public long length() throws IOException {
                        queries[0]++;
                        if (remoteSize < 0) throw new IOException("Size unavailable");
                        return remoteSize;
                    }

                    @Override public InputStream getInputStream(long from) {
                        return new ByteArrayInputStream(content, (int) from, content.length - (int) from);
                    }
                };
            }
        };
        HttpURLConnection connection = (HttpURLConnection) new URL(proxy.getUri("video.mkv").toString()).openConnection();
        connection.setRequestProperty("Range", "bytes=123-139");
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(5000);
        try {
            assertEquals(expectedStatus, connection.getResponseCode());
            boolean partial = expectedStatus == 206;
            assertEquals(partial ? "bytes" : "none", connection.getHeaderField("Accept-Ranges"));
            assertEquals(partial ? "bytes 123-139/1000" : null, connection.getHeaderField("Content-Range"));
            assertEquals(partial ? 17 : -1, connection.getContentLength());
            try (InputStream input = connection.getInputStream()) {
                assertArrayEquals(partial ? Arrays.copyOfRange(content, 123, 140) : content, readAll(input));
            }
            assertEquals(expectedQueries, queries[0]);
        } finally {
            connection.disconnect();
            proxy.close();
        }
    }

    @Test
    public void explicitJcifsBenchmarkSizesAreNotReplacedByProductionDefaults() throws Exception {
        for (int size : new int[] {65536, 81920, 524288, MIB}) {
            StreamOverHttp proxy = new StreamOverHttp(SMB_URI, null, size);
            try {
                assertFirstReadSize(size, proxy.upstreamBufferSize(new JcifsFileEditor(SMB_URI), true));
            } finally { proxy.close(); }
        }
    }

    @Test
    public void shortRangeDoesNotFetchFollowingFileBytes() throws Exception {
        RecordingInputStream source = new RecordingInputStream(2 * MIB);
        InputStream input = StreamOverHttp.bufferResponseInput(source, 317, MIB);
        assertArrayEquals(expected(317), readAll(input));
        assertEquals(Arrays.asList(317), source.requests);
        assertEquals(317, source.position);
    }

    @Test
    public void finalRefillIsLimitedAfterFullPlaybackBlock() throws Exception {
        RecordingInputStream source = new RecordingInputStream(3 * MIB);
        InputStream input = StreamOverHttp.bufferResponseInput(source, MIB + 317, MIB);
        assertArrayEquals(expected(MIB + 317), readAll(input));
        assertEquals(Arrays.asList(MIB, 317), source.requests);
        assertEquals(MIB + 317, source.position);
    }

    @Test
    public void shortBackendReadsRemainBoundedAndPreserveContent() throws Exception {
        RecordingInputStream source = new RecordingInputStream(MIB);
        source.maxResult = 37;
        InputStream input = StreamOverHttp.bufferResponseInput(source, 317, MIB);
        assertArrayEquals(expected(317), readAll(input));
        assertEquals(317, source.position);
        assertEquals(Integer.valueOf(21), source.requests.get(source.requests.size() - 1));
    }

    @Test
    public void emptyResponseDoesNotTouchBackend() throws Exception {
        RecordingInputStream source = new RecordingInputStream(MIB);
        InputStream input = StreamOverHttp.bufferResponseInput(source, 0, MIB);
        assertEquals(0, input.read(new byte[1], 0, 0));
        assertEquals(-1, input.read());
        assertTrue(source.requests.isEmpty());
    }

    @Test
    public void unknownLengthReadsUntilBackendEof() throws Exception {
        RecordingInputStream source = new RecordingInputStream(MIB + 317);
        InputStream input = StreamOverHttp.bufferResponseInput(source, -1, MIB);
        assertArrayEquals(expected(MIB + 317), readAll(input));
        assertEquals(Integer.valueOf(MIB), source.requests.get(0));
    }

    @Test
    public void earlyBackendEofIsNotPaddedToAdvertisedLength() throws Exception {
        RecordingInputStream source = new RecordingInputStream(317);
        InputStream input = StreamOverHttp.bufferResponseInput(source, 500, MIB);
        assertArrayEquals(expected(317), readAll(input));
        assertEquals(Arrays.asList(500, 183), source.requests);
    }

    @Test
    public void realHttpRangeAndFullResponseHaveExactContent() throws Exception {
        ArchosUtils.setGlobalContext(ApplicationProvider.getApplicationContext());
        File file = temporaryFolder.newFile("video.mkv");
        byte[] content = expected(100000);
        Files.write(file.toPath(), content);
        StreamOverHttp proxy = new StreamOverHttp(new JavaFile2(file), "video/x-matroska",
                StreamOverHttp.ReadMode.PLAYBACK);
        try {
            assertHttpResponse(proxy, file.getName(), null, 200, content, null);
            assertHttpResponse(proxy, file.getName(), "bytes=123-439", 206,
                    Arrays.copyOfRange(content, 123, 440), "bytes 123-439/100000");
            assertHttpResponse(proxy, file.getName(), "bytes=-17", 206,
                    Arrays.copyOfRange(content, content.length - 17, content.length), "bytes 99983-99999/100000");
        } finally {
            proxy.close();
        }
    }

    @Test
    public void subtitleRequestsDecodeOnceAndNeverFallThroughToVideo() throws Exception {
        ArchosUtils.setGlobalContext(ApplicationProvider.getApplicationContext());
        String stem = "Film 1+%20";
        File file = temporaryFolder.newFile(stem + ".mkv");
        Files.write(file.toPath(), new byte[]{9});
        Files.write(temporaryFolder.newFile(stem + ".en.srt").toPath(), new byte[]{1});
        Files.write(temporaryFolder.newFile(stem + ".fr.srt").toPath(), new byte[]{2});
        StreamOverHttp proxy = new StreamOverHttp(new JavaFile2(file), "video/x-matroska");
        try {
            assertEquals("/Film%201%2B%2520.mkv", proxy.getEncodedUri(file.getName()).getEncodedPath());
            assertHttpResponse(proxy, stem + ".en.srt", null, 200, new byte[]{1}, null);
            assertMissing(proxy, stem + ".srt");
            assertMissing(proxy, stem + ".de.srt");
            assertMissing(proxy, stem + ".ass");
            assertMissing(proxy, "Film 1+ .srt");
        } finally {
            proxy.close();
        }
    }

    @Test
    public void bareSubtitleRequestCanUseOneMatchingLanguageOnly() throws Exception {
        ArchosUtils.setGlobalContext(ApplicationProvider.getApplicationContext());
        File file = temporaryFolder.newFile("Film 1.mkv");
        Files.write(temporaryFolder.newFile("Film 1.en.srt").toPath(), new byte[]{1});
        Files.write(temporaryFolder.newFile("Film 10.srt").toPath(), new byte[]{2});
        StreamOverHttp proxy = new StreamOverHttp(new JavaFile2(file), "video/x-matroska");
        try {
            assertHttpResponse(proxy, "Film 1.srt", null, 200, new byte[]{1}, null);
            assertMissing(proxy, "Film 10.srt");
            assertMissing(proxy, "Film 1.fr.srt");
        } finally {
            proxy.close();
        }
    }

    private static void assertMissing(StreamOverHttp proxy, String name) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(proxy.getEncodedUri(name).toString()).openConnection();
        connection.setReadTimeout(5000);
        try {
            assertEquals(name, 404, connection.getResponseCode());
        } finally {
            connection.disconnect();
        }
    }

    private static void assertHttpResponse(StreamOverHttp proxy, String name, String range,
            int status, byte[] expected, String contentRange) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(proxy.getEncodedUri(name).toString()).openConnection();
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(5000);
        if (range != null) connection.setRequestProperty("Range", range);
        try {
            assertEquals(status, connection.getResponseCode());
            assertEquals(expected.length, connection.getContentLength());
            assertEquals(contentRange, connection.getHeaderField("Content-Range"));
            try (InputStream input = connection.getInputStream()) {
                assertArrayEquals(expected, readAll(input));
            }
        } finally {
            connection.disconnect();
        }
    }

    private static void assertFirstReadSize(int expectedSize, int bufferSize) throws Exception {
        RecordingInputStream source = new RecordingInputStream(2 * MIB);
        InputStream input = StreamOverHttp.bufferResponseInput(source, 2 * MIB, bufferSize);
        assertEquals(8192, input.read(new byte[8192]));
        assertEquals(Arrays.asList(expectedSize), source.requests);
    }

    private static byte[] readAll(InputStream input) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
        return output.toByteArray();
    }

    private static byte[] expected(int length) {
        byte[] bytes = new byte[length];
        for (int i = 0; i < length; i++) bytes[i] = (byte)(i * 31 + 7);
        return bytes;
    }

    private static final class RecordingInputStream extends InputStream {
        final List<Integer> requests = new ArrayList<>();
        final int length;
        int position;
        int maxResult = Integer.MAX_VALUE;
        int maxRequest = Integer.MAX_VALUE;

        RecordingInputStream(int length) { this.length = length; }

        @Override public int read() {
            requests.add(1);
            return position == length ? -1 : (position++ * 31 + 7) & 255;
        }

        @Override public int read(byte[] bytes, int off, int len) {
            assertTrue("Backend request exceeds limit: " + len, len <= maxRequest);
            requests.add(len);
            if (position == length) return -1;
            int count = Math.min(Math.min(len, maxResult), length - position);
            for (int i = 0; i < count; i++) bytes[off + i] = (byte)(position++ * 31 + 7);
            return count;
        }
    }
}
