package io.github.lightjunction.androidmcp.core.control;

/** Synthetic uptime keeps the tests independent of Android and real delays. */
public final class StandbyTimerTest {
    private static int checks;
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("standby check " + checks);
        checks++;
    }

    public static void main(String[] args) {
        StandbyTimer timer = new StandbyTimer();
        check(!timer.enabled());
        check(!timer.due(true,0));
        for (long invalid : new long[]{-1,0}) {
            timer.configure(true,invalid);
            check(!timer.enabled());
            check(!timer.due(true,1_000));
        }

        // ControlActivity refreshes its display every 600 ms even with no user input.
        timer.configure(true,30_000);
        check(timer.enabled());
        long start = 600_000L;
        for (long delta=0; delta<30_000; delta+=600)
            check(!timer.due(true,start+delta));
        check(!timer.due(true,start+29_999));
        check(timer.due(true,start+30_000));

        timer.interact(start+30_100);
        check(!timer.due(true,start+30_100));
        timer.interact(start+60_099);
        check(!timer.due(true,start+60_100));
        check(!timer.due(true,start+90_098));
        check(timer.due(true,start+90_099));

        // Time spent in system settings or a takeover prompt never counts as idle.
        check(!timer.due(false,800_000));
        check(!timer.due(true,1_000_000));
        check(!timer.due(false,1_029_999));
        check(!timer.due(true,2_000_000));
        check(!timer.due(true,2_029_999));
        check(timer.due(true,2_030_000));

        timer.configure(true,15_000);
        check(!timer.due(true,3_000_000));
        check(!timer.due(true,3_014_999));
        timer.configure(true,5_000);
        check(!timer.due(true,3_015_000));
        check(timer.due(true,3_020_001));
        timer.configure(false,5_000);
        check(!timer.enabled());
        check(!timer.due(true,3_030_000));

        long timeout = Integer.MAX_VALUE + 1_000L;
        timer.configure(true,timeout);
        long now = 5_000_000_000L;
        check(!timer.due(true,now));
        check(!timer.due(true,now+timeout-1));
        check(timer.due(true,now+timeout));
        System.out.println("StandbyTimerTest OK (" + checks + " checks)");
    }
}
