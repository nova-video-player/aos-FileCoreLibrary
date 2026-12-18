// Copyright 2026 Courville Software
// SPDX-License-Identifier: Apache-2.0

package com.archos.filecorelibrary;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.net.Uri;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class FileUtilsGetRealUriTest {

    private static final String AUTHORITY = "tv-filemanager-test";

    // Regression guard for NOVA-VIDEO-PLAYER-16FT: when a video was handed to the player as a
    // content:// URI owned by a third-party app whose provider is not exported, the resolution
    // query throws SecurityException. getRealUriFromVideoURI must fall back to the original
    // content:// URI instead of letting the exception escape (it used to crash the app from the
    // PLAYER_SERVICE_STARTED broadcast receiver).
    @Test
    public void testDeniedProviderFallsBackToContentUri() {
        final boolean[] queried = { false };
        ContentProvider provider = new ContentProvider() {
            @Override public boolean onCreate() { return true; }
            @Override public Cursor query(Uri uri, String[] p, String s, String[] a, String order) {
                queried[0] = true;
                throw new SecurityException("Permission Denial: opening provider ... not exported");
            }
            @Override public String getType(Uri uri) { return null; }
            @Override public Uri insert(Uri uri, ContentValues values) { return null; }
            @Override public int delete(Uri uri, String s, String[] a) { return 0; }
            @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
        };
        ProviderInfo info = new ProviderInfo();
        info.authority = AUTHORITY;
        provider.attachInfo(ApplicationProvider.getApplicationContext(), info);
        ShadowContentResolver.registerProviderInternal(AUTHORITY, provider);

        Context context = ApplicationProvider.getApplicationContext();
        Uri denied = Uri.parse("content://" + AUTHORITY + "/video/1");

        Uri result = FileUtils.getRealUriFromVideoURI(context, denied);

        assertEquals(denied, result);
        // the query must actually have been attempted (authority reached the provider)
        assertTrue(queried[0]);
    }

    // A non-content URI is returned untouched, without consulting any provider.
    @Test
    public void testNonContentUriReturnedUnchanged() {
        Context context = ApplicationProvider.getApplicationContext();
        Uri fileUri = Uri.parse("file:///storage/emulated/0/Movies/movie.mkv");
        assertEquals(fileUri, FileUtils.getRealUriFromVideoURI(context, fileUri));
    }
}
