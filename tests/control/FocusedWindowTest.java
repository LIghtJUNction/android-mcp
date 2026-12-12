package io.github.lightjunction.androidmcp.core.control;

import java.io.BufferedReader;
import java.io.StringReader;

public final class FocusedWindowTest {
    private static final String DUMP = """
            Display: mDisplayId=70 (organized)
              mCurrentFocus=Window{ee u0 other.app/other.app.Main}
            Display: mDisplayId=0 (organized)
              mCurrentFocus=Window{34ac u0 app.test/app.test.Main}
            WINDOW MANAGER WINDOWS (dumpsys window windows)
              Window #14 Window{123 u0 other.app/other.app.Main}:
                fl=SECURE
              Window #15 Window{34ac u0 app.test/app.test.Main}:
                mDisplayId=0 taskId=403
                mAttrs={(0,0)(fillxfill) ty=BASE_APPLICATION wanim=0x03}
                  fl=LAYOUT_IN_SCREEN HARDWARE_ACCELERATED
                mViewVisibility=0x0 mHaveFrame=true mObscured=false
                Surface: shown=true mDrawState=HAS_DRAWN mLastHidden=false
              mTopFocusedDisplayId=0
            """;
    static void check(String dump, boolean expected) throws Exception {
        if (FocusedWindow.ordinary(new BufferedReader(new StringReader(dump)), "app.test") != expected)
            throw new AssertionError();
    }
    public static void main(String[] args) throws Exception {
        check(DUMP, true);
        for (String s : new String[]{"SECURE", "SECURE LAYOUT_IN_SCREEN", "NOT_TOUCHABLE", "0x2000", ""})
            check(DUMP.replace("LAYOUT_IN_SCREEN HARDWARE_ACCELERATED", s), false);
        for (String s : new String[]{"mTopFocusedDisplayId=0", "mDisplayId=0 taskId", "mObscured=false",
                "shown=true", "HAS_DRAWN", "ty=BASE_APPLICATION", "Window #15", "mCurrentFocus=Window{34ac",
                "u0 app.test/", "mViewVisibility=0x0", "WINDOW MANAGER WINDOWS"})
            check(DUMP.replace(s, "--"), false);
        System.out.println("FocusedWindowTest OK");
    }
}
