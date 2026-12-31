// Copyright 2026 Courville Software
// SPDX-License-Identifier: Apache-2.0

package com.archos.filecorelibrary.jcifs;

import org.junit.After;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24, 34})
public class JcifsConfigurationTest extends JcifsConfigurationChecks {
    @After
    public void releaseApplication() {
        // Robolectric replaces the Application and its preference store between test methods.
        ReflectionHelpers.setStaticField(JcifsUtils.class, "mContext", null);
    }
}
