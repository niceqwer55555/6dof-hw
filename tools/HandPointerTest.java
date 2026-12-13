package org.freedesktop.monado.openxr_runtime;

import org.freedesktop.monado.openxr_runtime.GyroPose.Rotation;

/** Plain JDK 17 regression checks for mirrored kit IMUs. */
public final class HandPointerTest {
    static void check(boolean result, String message) {
        if (!result) throw new AssertionError(message);
    }

    static void checkHand(boolean right) {
        var pointer = new HandPointer(right);
        long t = 1_000_000_000L;
        long tick = 10_000_000L;
        double sign = right ? 1 : -1;
        var identity = Rotation.fromVector(0, 0, 0);
        check(pointer.step(t, 0, 0, 0, 0, 0, 0, false) == null, "invalid initial gravity");
        var pose = pointer.step(t += tick, 0, 0, 9.81, 0, 0, 0, false);
        for (int i = 1; i <= 50; ++i) {
            double pitch = i * 0.01;
            pose = pointer.step(t += tick, -sign * 9.81 * Math.sin(pitch), 0,
                    9.81 * Math.cos(pitch), 0, sign, 0, false);
        }
        check(pose.orientation().errorDegrees(Rotation.fromVector(0.5, 0, 0)) < 0.001, "pitch up");
        for (int i = 0; i < 150; ++i) pose = pointer.step(t += tick, 0, 0, 9.81, 0, 0, 0, true);
        check(pose.epoch() == 2 && pose.orientation().errorDegrees(identity) < 0.001, "one recenter per hold");
        for (int i = 0; i < 50; ++i) pose = pointer.step(t += tick, 0, 0, 9.81, 0, 0, -1, false);
        check(pose.orientation().errorDegrees(Rotation.fromVector(0, -0.5, 0)) < 0.001, "turn right");
        pose = pointer.step(t += 300_000_000L, 0, 9.81, 0, 0, 0, -1, false);
        check(pose.epoch() == 3 && pose.orientation().errorDegrees(identity) < 0.001, "reset after gap");
        pose = pointer.step(tick, 0, 0, 9.81, 0, 0, 0, false);
        check(pose.epoch() == 4, "clock reset");
        for (int i = 2; i <= 1202; ++i) pose = pointer.step(i*tick, 0, 0, 9.81, 0, 0, 0.012, false);
        check(pose.orientation().errorDegrees(identity) < 0.7, "stationary bias");
    }

    public static void main(String[] args) {
        checkHand(false);
        checkHand(true);
        System.out.println("Both hand pointer checks passed.");
    }
}
