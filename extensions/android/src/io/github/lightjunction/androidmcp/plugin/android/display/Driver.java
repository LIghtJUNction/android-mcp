// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.plugin.android.display;

import org.json.JSONObject;

/** Owns the virtual display. Actions must recheck the target window and never fall back to display 0. */
interface Driver {
    JSONObject status() throws Exception;
    interface Background extends Driver {
        /** Local pool lookup. Empty when no virtual display is allocated. */
        String runningPackage();
        void startPackage(String pkg, boolean scheduled) throws Exception;
        record Foreground(int taskId, Object token) {}
        default Foreground foregroundTask(String pkg) throws Exception {
            throw new UnsupportedOperationException("此驱动不支持夺舍");
        }
        default void moveForeground(String pkg, Foreground expected) throws Exception {
            throw new UnsupportedOperationException("此驱动不支持夺舍");
        }
        void tap(Frame f, Frame.Node node) throws Exception;
    }

    void stop() throws Exception;
    Frame frame() throws Exception;
    void click(Frame frame, Frame.Node node) throws Exception;
    void input(Frame frame, Frame.Node node, String text) throws Exception;
    void swipe(Frame frame, int x1, int y1, int x2, int y2, int durationMs) throws Exception;
    void back(Frame frame) throws Exception;
}
