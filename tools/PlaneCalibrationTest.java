package org.freedesktop.monado.openxr_runtime;

import org.freedesktop.monado.openxr_runtime.GyroPose.Rotation;
import org.freedesktop.monado.openxr_runtime.StereoHands.Vec;

/** Exercises plane geometry and rejects movement, stale frames and invalid support. */
public final class PlaneCalibrationTest {
    static final Vec up = new Vec(0,1,0);
    static final Rotation tilt = Rotation.fromVector(.24,0,.05);
    static final long start = 1_000_000_000L;

    static void near(double value, double expected) {
        if (!(Math.abs(value-expected)<1e-6)) throw new AssertionError(value+" != "+expected);
    }
    static PlaneCalibration collect(int kind) {
        var c = new PlaneCalibration(start);
        for (int i=1; i<=100; i++) {
            long ns = start + (kind==1 ? 1 : i) * 50_000_000L;
            double y = kind==2 && i<50 ? .11 : .033;
            Vec l = new Vec(-.1,y,-.37).rotate(tilt);
            Vec r = new Vec(.1,kind==3 ? -.04 : .023,-.39).rotate(tilt);
            if (i==10) l=new Vec(-.1,-.08,-.4);
            c.add(ns,l,kind==4?null:r,up.scale(9.81).rotate(tilt),kind==5?.35:.01);
        }
        return c;
    }
    static void reject(PlaneCalibration c, double floor) {
        try { c.finish(floor,PlaneCalibration.CV10); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("invalid calibration accepted");
    }
    public static void main(String[] args) {
        var c=collect(0);
        for(double surface:new double[]{0,.75,1.13}) {
            var result=c.finish(surface,PlaneCalibration.CV10);
            near(result.left(),-.030); near(result.right(),-.020);
            near(result.eyeHeight(),surface+.022);
            var origin = new Vec(.22,1.48,-.13);
            var q=Rotation.fromVector(.05,.32,-.02);
            var floor=PlaneCalibration.Floor.at(origin,q,result.up(),result.eyeHeight());
            near(floor.position(origin).y(),surface+.022);
            Vec worldUp=result.up().rotate(q);
            near(floor.position(origin.plus(worldUp.scale(.6))).y(),surface+.622);
            near(worldUp.rotate(floor.level()).minus(up).length(),0);
            near(floor.position(origin.plus(new Vec(-.1,.033,-.37).rotate(tilt).rotate(q))).y()
                    + result.left(), surface+.025);
        }
        for (int k=1;k<=5;k++) reject(collect(k),.75);
        for(double h:new double[]{Double.NaN,-.01,2.6}) reject(c,h);
        System.out.println("Plane calibration passed: tilted headset, floor/table, movement, duplicate, missing, outlier, invalid heights");
    }
}
