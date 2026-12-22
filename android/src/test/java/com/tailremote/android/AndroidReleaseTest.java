package com.tailremote.android;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.security.MessageDigest;

import static org.junit.Assert.*;

public class AndroidReleaseTest {
    private static final String HASH = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

    private JSONObject metadata() throws JSONException {
        return new JSONObject().put("applicationId", BuildConfig.APPLICATION_ID)
                .put("versionCode", 2).put("versionName", "0.2.0").put("sha256", HASH);
    }

    @Test public void comparesAndroidCodesIndependentlyOfHostVersion() throws Exception {
        AndroidRelease release = new AndroidRelease(metadata().put("tag_name", "v2.4.1").toString());
        assertTrue(release.isNewerThan(1));
        assertFalse(release.isNewerThan(2));
        assertFalse(release.isNewerThan(3));
    }

    @Test public void rejectsWrongPackageVersionAndDigest() throws Exception {
        for (JSONObject invalid : new JSONObject[] {
                metadata().put("applicationId", "other.app"),
                metadata().put("versionCode", 0),
                metadata().put("versionCode", 2147483648L),
                metadata().put("versionName", "invalid"),
                metadata().put("sha256", "1234"),
                new JSONObject()
        }) {
            assertThrows(JSONException.class, () -> new AndroidRelease(invalid.toString()));
        }
    }

    @Test public void checksAllDigestBytesIncludingLeadingZeroNibbles() throws Exception {
        AndroidRelease release = new AndroidRelease(metadata().toString());
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        assertTrue(release.matchesDigest(sha.digest()));
        assertFalse(release.matchesDigest(sha.digest(new byte[]{1})));
    }
}
