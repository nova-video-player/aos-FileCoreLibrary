// Copyright 2027 Courville Software
// SPDX-License-Identifier: Apache-2.0

package com.archos.filecorelibrary;

import static com.archos.filecorelibrary.ListingEngine.SortOrder.SORT_BY_NAME_ASC;
import static com.archos.filecorelibrary.ListingEngine.SortOrder.SORT_BY_NAME_DESC;
import static org.junit.Assert.assertEquals;

import android.os.Build;

import com.archos.filecorelibrary.localstorage.JavaFile2;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24, 34}, qualifiers = "fr-rFR")
public class FileComparatorTest {

    @Test
    public void frenchNamesGroupAccentsAndIgnoreCase() {
        assertNameOrder("-test", "+test", "A", "À", "à", "az", "B", "Z");
    }

    @Test
    @Config(qualifiers = "sv-rSE")
    public void swedishNamesKeepDistinctLettersAfterZ() {
        assertNameOrder("A", "Z", "Å", "Ä", "Ö");
    }

    @Test
    public void episodeNumbersSortNumericallyWithDeterministicTies() {
        assertNameOrder("S1E1", "S1E02", "S1E2", "S1E10", "S2E1", "S10E1");
    }

    @Test
    @Config(sdk = 24)
    public void api23FallbackUsesLocaleWithLexicalNumberOrder() {
        // Robolectric 4.18 starts at API 24. Exercise the fallback on its oldest runtime.
        int sdk = Build.VERSION.SDK_INT;
        try {
            ReflectionHelpers.setStaticField(Build.VERSION.class, "SDK_INT", 23);
            assertNameOrder("A", "À", "B", "Episode 1", "Episode 10", "Episode 2");
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION.class, "SDK_INT", sdk);
        }
    }

    private static void assertNameOrder(String... names) {
        List<String> expected = new ArrayList<>();
        List<MetaFile2> actual = new ArrayList<>();
        for (String name : names) {
            expected.add(name + ".mkv");
            actual.add(new JavaFile2(new File(name + ".mkv")));
        }
        Collections.reverse(actual);
        FileComparator comparator = new FileComparator();
        Collections.sort(actual, comparator.selectFileComparator(SORT_BY_NAME_ASC));
        assertEquals(expected, actual.stream().map(MetaFile2::getName).collect(Collectors.toList()));
        Collections.sort(actual, comparator.selectFileComparator(SORT_BY_NAME_DESC));
        Collections.reverse(expected);
        assertEquals(expected, actual.stream().map(MetaFile2::getName).collect(Collectors.toList()));
    }
}
