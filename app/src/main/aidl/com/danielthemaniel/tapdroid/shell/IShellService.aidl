package com.danielthemaniel.tapdroid.shell;

interface IShellService {
    void destroy() = 16777114;

    /** Runs a command through sh -c and returns stdout + stderr. */
    String exec(String cmd) = 1;

    /** Raw screencap output (header + pixels) through a pipe. */
    ParcelFileDescriptor screencap() = 2;

    /** Injects a touchscreen MotionEvent built from the given pointers. */
    boolean injectTouch(int action, long downTime, long eventTime, in int[] ids, in float[] xs, in float[] ys) = 3;

    /** Injects a key press (down + up). */
    boolean injectKey(int keyCode) = 4;

    /** Streams raw input_event structs (24 bytes each) from an input device into a pipe. */
    ParcelFileDescriptor streamInput(String devicePath) = 5;

    /** Stops all input streams. */
    void stopStreams() = 6;

    /** Key press with modifier meta state (e.g. Ctrl). */
    boolean injectKeyMeta(int keyCode, int metaState) = 7;
}
