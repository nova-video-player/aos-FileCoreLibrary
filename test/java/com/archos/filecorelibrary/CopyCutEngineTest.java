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

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Set;
import java.util.TreeSet;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "en")
public class CopyCutEngineTest {
    @Test
    public void batchNamesRespectExistingFilesAndEarlierItems() {
        CopyCutEngine engine = new CopyCutEngine(RuntimeEnvironment.getApplication());
        Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        names.add("episode.mkv");
        names.add("Episode (copy 2).mkv");
        assertEquals("Episode (copy).mkv", engine.reserveCopyName("Episode.mkv", names));
        assertEquals("Episode (copy 3).mkv", engine.reserveCopyName("Episode.mkv", names));
        assertEquals("Episode (copy 4).mkv", engine.reserveCopyName("Episode (copy).mkv", names));
        assertEquals("01.mp4", engine.reserveCopyName("01.mp4", names));
        assertEquals("01 (copy).mp4", engine.reserveCopyName("01.mp4", names));
    }
}
