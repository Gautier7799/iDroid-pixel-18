// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

/** One local boot. All timestamps are elapsedRealtime milliseconds. */
final class BootStats {
    final long start;
    long launched = -1, connected = -1, ready = -1, first = -1, last = -1;
    long sampled = -1, fps = -1;
    int displayHz;
    boolean failed, gpu, serviceGpu;
    Process child;

    // A long boot is a reason to offer help, never to decide the guest has hung.
    // First boot builds the LaunchServices database and Home Screen layout.
    enum Waiting { PREPARATION, PANEL, FRAME, HOME }
    private long offerAt = -1;
    private boolean restarting;

    synchronized void watchPhone(boolean firstBoot) {
        offerAt = start + (firstBoot ? 180_000 : 60_000);
    }

    synchronized void dismissHelp() {
        offerAt = -1;
    }

    synchronized Waiting waiting(long now) {
        if (offerAt < 0 || now < offerAt || ready >= 0 || ended()) return null;
        if (launched < 0) return Waiting.PREPARATION;
        if (connected < 0) return Waiting.PANEL;
        return first < 0 ? Waiting.FRAME : Waiting.HOME;
    }

    // A restart may still be in the worker while its replacement is preparing the next boot.
    synchronized Waiting help(long now) {
        return restarting ? null : waiting(now);
    }

    synchronized boolean beginRestart(long now) {
        Waiting stage = help(now);
        if (stage == null || stage == Waiting.PREPARATION) return false;
        restarting = true;
        return true;
    }

    synchronized void endRestart() { restarting = false; }

    // 解码开关由 Kernel 单独提取。其余选项中 --no-qos-nice 不带值，不能跳过下一项。
    static boolean decoderFlag(String option) {
        return "--avc-decoder".equals(option) || "--hevc-decoder".equals(option)
                || "--vp9-decoder".equals(option) || "--av1-decoder".equals(option);
    }

    // Option widths from kernel/main.cpp: how many argv entries an option and its values take.
    // The input-device options take six values.
    static int optionWidth(String arg) {
        if ("--keyboard".equals(arg) || "--mouse".equals(arg) || "--gamepad".equals(arg)) return 7;
        return "--no-qos-nice".equals(arg) || "--sileo".equals(arg) || "--tweaks".equals(arg)
                || decoderFlag(arg) || "--pacga-trap".equals(arg) || "--adaptive-phase".equals(arg)
                || "--no-frame-pace".equals(arg) ? 1 : 2;
    }

    // ikernel takes option/value pairs up to the guest executable (kernel/main.cpp).
    // The only exception is --no-qos-nice, which takes no value.
    static boolean requestsGpu(java.util.List<String> command) {
        boolean gpu = false;
        for (int i = 1; i < command.size(); ) {
            String option = command.get(i++);
            if (!option.startsWith("-")) break;
            int width = optionWidth(option);
            if (width == 1) continue;
            if (i + width - 1 > command.size()) break;
            if (width == 2 && "--gpu".equals(option)) gpu = !command.get(i).isEmpty();
            i += width - 1;
        }
        return gpu;
    }

    synchronized boolean ended() {
        return failed || (child != null && !child.isAlive());
    }
    private long frames, since;

    BootStats(long now, long baseline) {
        start = since = now;
        frames = baseline;
    }

    synchronized void sample(long now, long count, int hz) {
        if (now <= since) return;
        if (count > frames) {
            if (first < 0) first = now;
            last = now;
        }
        if (now - since >= 500 && count >= frames) {
            fps = Math.round((count - frames) * 1000.0 / (now - since));
            sampled = now;
            displayHz = hz;
        }
        frames = count;
        since = now;
    }

    synchronized void resume(long now, long count) {
        // Never pair frames from before a background interval with a new display.
        sampled = fps = -1;
        displayHz = 0;
        since = now;
        frames = count;
    }

    synchronized void connection(long now) {
        if (connected < 0) connected = now;
    }

    synchronized void home(long now) {
        if (ready < 0) ready = now;
    }
}
