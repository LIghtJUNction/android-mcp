package io.github.lightjunction.androidmcp.core.control;

import java.util.Set;
import static android.media.AudioAttributes.*;

public class DisplayAudioTest {
    public static void main(String[] args) {
        if (!DisplayAudio.exclusive(9,Set.of(9))
                || DisplayAudio.exclusive(9,Set.of(9,0))
                || DisplayAudio.exclusive(9,Set.of(10,9))
                || DisplayAudio.exclusive(9,Set.of(10))
                || DisplayAudio.exclusive(0,Set.of(0))
                || DisplayAudio.exclusive(9,null))
            throw new AssertionError("ambiguous display");
        for (int usage : new int[]{USAGE_GAME, USAGE_MEDIA, USAGE_UNKNOWN, USAGE_ASSISTANCE_SONIFICATION})
            if (!DisplayAudio.entertainment(usage)) throw new AssertionError(usage);
        for (int usage : new int[]{USAGE_NOTIFICATION, USAGE_ALARM, USAGE_NOTIFICATION_RINGTONE,
                USAGE_VOICE_COMMUNICATION, USAGE_VOICE_COMMUNICATION_SIGNALLING})
            if (DisplayAudio.entertainment(usage)) throw new AssertionError(usage);
        System.out.println("Display audio ownership and usages OK");
    }
}
