// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The release list GitHub answers when "latest" does not: this repository publishes pre-releases
 * only, and "latest" leaves those out, so it answers 404 and the list is asked instead.
 */
public final class UpdateCheckTest {
    private static JSONObject release(String tag, boolean draft, String apk) throws Exception {
        JSONObject j = new JSONObject();
        j.put("tag_name", tag);
        j.put("draft", draft);
        j.put("html_url", "https://github.com/Gautier7799/iDroid-pixel-18/releases/tag/" + tag);
        if (apk != null) {
            JSONArray assets = new JSONArray();
            assets.put(new JSONObject().put("name", "notes.txt")
                    .put("browser_download_url", "https://example.invalid/notes.txt"));
            assets.put(new JSONObject().put("name", apk)
                    .put("browser_download_url", "https://example.invalid/" + apk));
            j.put("assets", assets);
        }
        return j;
    }

    public static void main(String[] args) throws Exception {
        JSONArray list = new JSONArray();
        list.put(release("1.0-pixel8-7727cdd", false, "Pixdroid-7727cdd.apk"));
        list.put(release("1.0-pixel8-239b9b8", false, "Pixdroid-239b9b8.apk"));
        JSONObject newest = UpdateCheck.newestRelease(list);
        if (newest == null || !"1.0-pixel8-7727cdd".equals(newest.getString("tag_name")))
            throw new AssertionError("the newest release is the first of the list");

        JSONArray drafts = new JSONArray();
        drafts.put(release("draft-only", true, null));
        drafts.put(release("1.0-pixel8-3b95838", false, "Pixdroid-3b95838.apk"));
        JSONObject published = UpdateCheck.newestRelease(drafts);
        if (published == null || !"1.0-pixel8-3b95838".equals(published.getString("tag_name")))
            throw new AssertionError("a draft is not a release");

        if (UpdateCheck.newestRelease(new JSONArray()) != null)
            throw new AssertionError("no release is not an error");

        // A pre-release tag has numbers only after its model name; the comparison reads them.
        if (UpdateCheck.compare("1.0-pixel8-7727cdd", "1.0-pixel8-239b9b8") <= 0)
            throw new AssertionError("later build compares newer");
        if (UpdateCheck.compare("1.0", "1.0") != 0)
            throw new AssertionError("equal versions compare equal");

        System.out.println("UpdateCheckTest: ok");
    }
}
