// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

/**
 * Which release is the newest: this repository publishes pre-releases only, so "latest" answers
 * 404 and the list is read instead, newest first, drafts left out. org.json is a stub on the host,
 * so the choice is tested as the index it is.
 */
public final class UpdateCheckTest {
    public static void main(String[] args) {
        if (UpdateCheck.newestIndex(new boolean[]{false, false}) != 0)
            throw new AssertionError("the first published release is the newest");
        if (UpdateCheck.newestIndex(new boolean[]{true, false, false}) != 1)
            throw new AssertionError("a draft is not a release");
        if (UpdateCheck.newestIndex(new boolean[]{true, true}) != -1)
            throw new AssertionError("no release is not an error");
        if (UpdateCheck.newestIndex(new boolean[0]) != -1)
            throw new AssertionError("an empty list is not an error");

        // A pre-release tag has numbers only after its model name; the comparison reads them.
        if (UpdateCheck.compare("1.0-pixel8-7727cdd", "1.0-pixel8-239b9b8") <= 0)
            throw new AssertionError("later build compares newer");
        if (UpdateCheck.compare("1.0-pixel8-239b9b8", "1.0-pixel8-7727cdd") >= 0)
            throw new AssertionError("earlier build compares older");
        if (UpdateCheck.compare("1.0", "1.0") != 0)
            throw new AssertionError("equal versions compare equal");
        System.out.println("UpdateCheckTest: ok");
    }
}
