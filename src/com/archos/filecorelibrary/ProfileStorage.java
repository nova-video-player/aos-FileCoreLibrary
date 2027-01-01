package com.archos.filecorelibrary;

import android.content.Context;
import android.content.Intent;

// A process owns one library for its entire lifetime, including background scans.
public final class ProfileStorage {
    public static final String REGISTRY = "nova_profiles";
    public static final String ACTIVE = "active";
    private static final String EXTRA_PROFILE = "com.archos.extra.PROFILE_ID";
    private static int id;
    private static String remoteId;

    private ProfileStorage() {}

    public static void initialize(Context context) {
        android.content.SharedPreferences prefs = context.getSharedPreferences(REGISTRY, Context.MODE_PRIVATE);
        int active = prefs.getInt(ACTIVE, 0);
        initialize(active, prefs.getString("remote_" + active, "local_" + active));
    }

    static void initialize(int active, String remote) {
        id = active;
        remoteId = remote;
    }

    public static String resumeSuffix() {
        // The same share may be mounted by several independent NOVA installations.
        return id == 0 ? ".archos.resume.xml" : ".archos.resume." + remoteId + ".xml";
    }

    public static int current() {
        return id;
    }

    // Android can redeliver pending work after a restart, when IDs belong to another library.
    public static Intent tagCommand(Intent intent) {
        return intent.putExtra(EXTRA_PROFILE, id);
    }

    public static boolean ownsCommand(Intent intent) {
        // Commands queued before profiles existed belong to the main library.
        return intent.getIntExtra(EXTRA_PROFILE, 0) == id;
    }

    public static boolean ownsDatabase(String file) {
        return id == 0 ? !file.startsWith("profile_") : file.startsWith(name(""));
    }

    public static String name(String original) {
        // Preserve existing installations without copying or migrating their databases.
        return id == 0 ? original : "profile_" + id + "_" + original;
    }
}
