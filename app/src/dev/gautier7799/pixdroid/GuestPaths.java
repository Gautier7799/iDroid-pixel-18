// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

/**
 * The names the app and the guest share: directories in the guest's file system that its
 * daemons and its audio driver read and write (guest/installer/idroid-installd.m,
 * guest/share/main.m, guest/audio/idroid_audio.c), and the driver's own bundle name.
 *
 * They are the guest's, not the app's. A rename of the app stops at them: the guest is built
 * with Xcode from sources that spell these names out, and a build without the iOS SDK ships
 * no daemons at all, so a renamed path here is not a missing file to notice but a handoff
 * that quietly finds nothing - IPAs that never install, shares that never arrive, and iOS
 * with no sound device. GuestPathsTest holds each one to its value.
 */
final class GuestPaths {
    /** Where the installer's daemon takes an IPA, and writes what became of it. */
    static final String INBOX = "root/private/var/mobile/Media/iDroidInbox";
    /** Where the share extension leaves what the user shared, beside the inbox. */
    static final String SHARE = "iDroidShare";
    /** Where an install is handed over to the daemon, one directory per job. */
    static final String TRANSACTIONS = "root/private/var/mobile/Library/iDroidInstallTransactions";
    /** The audio driver's bundle, as build-audio.sh makes it and coreaudiod loads it. */
    static final String AUDIO_DRIVER = "iDroidAudio.driver";

    private GuestPaths() {}
}
