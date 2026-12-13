package org.freedesktop.monado.openxr_runtime;

import org.freedesktop.monado.openxr_runtime.StereoHands.Fit;
import org.freedesktop.monado.openxr_runtime.StereoHands.Vec;

/** Test publication in host time without Android, USB, or a background worker. */
public final class OpticalHandsTest {
    private static final Vec ORIGIN = new Vec(0, 0, 0);
    private static final long T = 1_000_000_000L;
    private static final long MS = 1_000_000L;

    private static Fit sample(double x, int count, double rms) {
        long mask = (1L << count) - 1;
        return new Fit(new Vec(0, x, -.35), GyroPose.Rotation.fromVector(0,0,0),
                count, rms, mask, mask);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private static void checkAge() {
        var track = new OpticalHands.Track();
        Fit strong = sample(.1,7,1.1), weak = sample(.1,5,1.35);
        track.update(strong,T,ORIGIN);
        require(track.read(T)!=null, "strong first frame");
        track.update(null,T+100*MS,ORIGIN);
        require(track.read(T-1)==null && track.read(T+130*MS).ns()==T &&
                track.read(T+130*MS+1)==null, "invalid freshness window");
        track.update(weak,T+160*MS,ORIGIN);
        require(track.read(T+160*MS).ns()==T+160*MS, "nearby reacquisition");
        track.update(strong,T+150*MS,ORIGIN);
        require(track.read(T+160*MS).ns()==T+160*MS, "time reversed");
        track.update(weak,T+390*MS,ORIGIN);
        require(track.read(T+390*MS)==null, "old position used for confirmation");
        track.update(weak,T+412*MS,ORIGIN);
        require(track.read(T+412*MS)!=null, "two-frame confirmation");
        track.update(sample(-.25,9,.6),T+435*MS,ORIGIN);
        require(track.read(T+435*MS).ns()==T+412*MS, "outlier published");
        track.update(weak,T+457*MS,ORIGIN);
        require(track.read(T+457*MS).ns()==T+457*MS, "outlier poisoned next observation");
        Vec one = new Vec(.07,.09,-.45), two = new Vec(.07,-.09,-.45);
        require(!StereoHands.plausible(two,one,44*MS,two,44*MS), "mirrored ring claimed");
        require(!StereoHands.plausible(one,null,0,one,22*MS), "duplicate acquisition");
        require(StereoHands.plausible(two,two,44*MS,one,22*MS), "crossed hands rejected");
        require(StereoHands.plausible(two,one,300*MS,two,300*MS), "expired identity");
        var uncertain = new OpticalHands.Track();
        uncertain.update(sample(.1,8,1.6),T,ORIGIN);
        require(uncertain.read(T)==null, "poor residual accepted");
        uncertain.update(sample(.1,6,.5),T+300*MS,ORIGIN);
        require(uncertain.read(T+300*MS)==null, "few shared points accepted");
        uncertain.update(sample(.1,6,.5),T+330*MS,ORIGIN);
        uncertain.update(sample(.22,5,1.1),T+480*MS,ORIGIN);
        require(uncertain.read(T+480*MS)==null, "distant weak reacquisition");
    }

    private static void checkMotion(int hz) {
        var track = new OpticalHands.Track();
        double old = 0, raw = 0, before = 0, after = 0, maxLag = 0;
        for (int i=0; i<3*hz; i++) {
            long t = T + i*1_000_000_000L/hz;
            double x = i < 2*hz ? .002*Math.sin(1.71*i) + .001*Math.sin(.63*i)
                                  : .24*(i-2*hz)/hz;
            double w = Math.min(1, .40+24*Math.abs(x-raw));
            old += w*(x-old);
            raw = x;
            track.update(sample(x,8,1),t,ORIGIN);
            double out = track.read(t).ring().x();
            if (i>=hz && i<2*hz) {
                before += old*old;
                after += out*out;
            }
            if (i>=2*hz) maxLag = Math.max(maxLag, Math.abs(x-out));
        }
        System.out.printf("%d Hz simulated hold RMS %.3f -> %.3f mm, ramp max lag %.3f mm%n",
                hz,1000*Math.sqrt(before/hz),1000*Math.sqrt(after/hz),maxLag*1000);
        require(after < before && maxLag < .006, "jitter or response regression");
    }

    public static void main(String[] args) {
        checkAge();
        checkMotion(22);
        checkMotion(30);
        checkMotion(45);
    }
}
