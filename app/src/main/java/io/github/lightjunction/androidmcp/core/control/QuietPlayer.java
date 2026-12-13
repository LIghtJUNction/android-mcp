package io.github.lightjunction.androidmcp.core.control;

import android.media.VolumeShaper;
import java.lang.reflect.Method;

final class QuietPlayer {
    // Independent multiplier, never overwrite the user's volume or audio focus ducking.
    private static final int ID = 0x4d4350;
    private final VolumeShaper.Configuration quiet, target;
    private final VolumeShaper.Operation terminate;
    private final Method apply;

    QuietPlayer() throws ReflectiveOperationException {
        var b = new VolumeShaper.Configuration.Builder();
        b.getClass().getMethod("setId", int.class).invoke(b, ID);
        // Wall-clock fail-safe if the service dies without a close callback.
        quiet = b.setDuration(6000).setInterpolatorType(VolumeShaper.Configuration.INTERPOLATOR_TYPE_LINEAR)
                .setCurve(new float[]{0f, .99f, 1f}, new float[]{0f, 0f, 1f}).build();
        target = VolumeShaper.Configuration.class.getConstructor(int.class).newInstance(ID);
        Class<?> builder = Class.forName("android.media.VolumeShaper$Operation$Builder");
        Object op = builder.getConstructor().newInstance();
        builder.getMethod("terminate").invoke(op);
        terminate = (VolumeShaper.Operation)builder.getMethod("build").invoke(op);
        apply = Class.forName("android.media.PlayerProxy").getMethod("applyVolumeShaper",
                VolumeShaper.Configuration.class, VolumeShaper.Operation.class);
    }

    void set(Object player, boolean mute) throws ReflectiveOperationException {
        apply.invoke(player, mute ? quiet : target, mute ? VolumeShaper.Operation.PLAY : terminate);
    }
}
