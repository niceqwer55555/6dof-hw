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
    static void reject(PlaneCalibration c) {
        try { c.finish(PlaneCalibration.CV10); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("invalid calibration accepted");
    }
    static void runtimeFloor() {
        var runtime=new ParallaxRuntimePose(1.5f,true);
        float[] pose=new float[7];
        var result=collect(0).finish(PlaneCalibration.CV10);
        var capture=new PlaneCalibration.FloorSamples(0);
        runtime.collectFloor(capture,start,up.scale(9.81),0);
        if (capture.count()!=0) throw new AssertionError("missing reference");
        Rotation q=Rotation.fromVector(0,0,0);
        var origin=new GyroPose.LocatorPose(0,0,0,q);
        runtime.observe(start,start);
        runtime.publish(new GyroPose.Sample(start,start,0,0,0,q,origin));
        var reference=PlaneCalibration.Floor.at(new Vec(0,1.5,0),q,result.up(),PlaneCalibration.eyeHeight(0));
        long epoch=runtime.epoch();
        runtime.collectFloor(capture,start,result.up().scale(9.81),0);
        runtime.collectFloor(capture,start+100_000L,result.up().scale(9.81),0);
        if (capture.count()!=1 || runtime.applyFloor(reference,epoch,start+300_000_000L))
            throw new AssertionError("duplicate or stale reference");
        runtime.read(pose,start);
        near(pose[1],1.5); // Preview does not alter the active origin.
        runtime.setAlignment(result.alignment());
        var ring=new Vec(-.1,.033,-.37).rotate(tilt);
        var grip=result.alignment().grip(ring,false);
        near(grip.y(),.003);
        near(result.changeLeft(),grip.y()-ring.y());
        for (var floor : new PlaneCalibration.Floor[]{null,reference}) {
            if (floor!=null && !runtime.applyFloor(floor,epoch,start)) throw new AssertionError("apply");
            runtime.read(pose,start);
            near(pose[1],floor==null ? 1.5 : .022);
            var head=new Rotation(pose[3],pose[4],pose[5],pose[6]);
            near(up.rotate(head).minus(up).length(),0);
            near(pose[1]+grip.rotate(head).y(),floor==null ? 1.503 : .025);
        }
        runtime.setAlignment(null);
        runtime.read(pose,start);
        near(pose[1],.022);
        near(pose[6],1);
        if (!runtime.floorActive()) throw new AssertionError("hand reset affected floor");
        runtime.setAlignment(result.alignment());
        runtime.clearFloor();
        runtime.read(pose,start);
        near(pose[1],1.5);
        runtime.applyFloor(reference,epoch,start);
        runtime.observe(start-1,start+1);
        if (runtime.floorActive() || runtime.read(pose,start+1)!=0)
            throw new AssertionError("old origin after locator clock reset");
        runtime.publish(new GyroPose.Sample(start,start,0,0,0,q,origin));
        if (runtime.applyFloor(reference,epoch,start+2)) throw new AssertionError("old preview accepted");
    }

    static void slopedLocator() {
        // Representative floor capture geometry, with simulated 24 degree IMU tilt.
        var left=new Vec(-.048,.0786,-.279);
        var right=new Vec(.066,.0725,-.267);
        var normal=up.rotate(Rotation.fromVector(Math.toRadians(24),0,0));
        var c=new PlaneCalibration(start);
        for(int i=1;i<=100;i++)
            c.add(start+50_000_000L*i,left,right,normal.scale(9.81),.004);
        var result=c.finish(PlaneCalibration.CV10);
        if (result.left()<.04 || result.changeLeft()>=0 || result.changeRight()>=0)
            throw new AssertionError("gravity bias confused with net height");
        near(result.alignment().grip(left,false).y(),.003);
        near(result.alignment().grip(right,true).y(),.003);
        var far=left.plus(new Vec(0,0,-.2).rotate(Rotation.fromVector(Math.toRadians(24),0,0)));
        near(result.alignment().grip(far,false).y(),.003);
    }

    public static void main(String[] args) {
        runtimeFloor();
        slopedLocator();
        var frames=new OpticalHands.PlaneFrames();
        frames.accept(start,up,null);
        frames.accept(start+110_000_000L,null,up);
        if (frames.latest!=null) throw new AssertionError("stale pair");
        frames.accept(start+140_000_000L,up,null);
        if (frames.latest==null) throw new AssertionError("fresh pair");
        frames.accept(start+160_000_000L,up,null);
        if (frames.latest.ns()!=start+140_000_000L) throw new AssertionError("reused an old right frame");
        var c=collect(0);
        for(double surface:new double[]{0,.75,1.13}) {
            var result=c.finish(PlaneCalibration.CV10);
            near(result.left(),-.030); near(result.right(),-.020);
            near(PlaneCalibration.eyeHeight(surface*100),surface+.022);
            var origin = new Vec(.22,1.48,-.13);
            var q=Rotation.fromVector(.05,.32,-.02);
            var floor=PlaneCalibration.Floor.at(origin,q,result.up(),PlaneCalibration.eyeHeight(surface*100));
            near(floor.position(origin).y(),surface+.022);
            Vec worldUp=result.up().rotate(q);
            near(floor.position(origin.plus(worldUp.scale(.6))).y(),surface+.622);
            near(worldUp.rotate(floor.level()).minus(up).length(),0);
            near(floor.position(origin.plus(new Vec(-.1,.033,-.37).rotate(tilt).rotate(q))).y()
                    + result.left(), surface+.025);
        }
        for (int k=1;k<=5;k++) reject(collect(k));
        for(double h:new double[]{Double.NaN,-.01,251,Double.POSITIVE_INFINITY}) {
            try { PlaneCalibration.eyeHeight(h); throw new AssertionError("invalid height"); }
            catch (IllegalArgumentException expected) {}
        }
        near(PlaneCalibration.eyeHeight(250),2.522);
        for(int mode=0;mode<=5;mode++) {
            var capture=new PlaneCalibration.FloorSamples(start);
            for(int i=1;i<=50;i++) {
                if (mode==1 && i>40) break;
                long ns=start+(mode==2 ? 1 : i)*100_000_000L;
                var p=new Vec(0,1.5+(mode==3 && i>25 ? .08 : 0),0);
                capture.add(ns,p,Rotation.fromVector(0,0,0),up.scale(mode==4 ? 1 : 9.81),mode==5 ? .4 : 0);
            }
            try {
                var floor=capture.finish(72.5);
                if (mode!=0) throw new AssertionError("unstable floor "+mode);
                near(floor.position(new Vec(0,1.5,0)).y(),.747);
            } catch (IllegalArgumentException rejected) {
                if (mode==0) throw rejected;
            }
        }
        System.out.println("Plane calibration passed: tilted headset, floor/table, movement, duplicate, missing, outlier, invalid heights");
    }
}
