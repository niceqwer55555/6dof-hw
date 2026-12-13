package org.freedesktop.monado.openxr_runtime;

import org.freedesktop.monado.openxr_runtime.GyroPose.Rotation;
import org.freedesktop.monado.openxr_runtime.StereoHands.Vec;

/** Constant-speed lateral motion, display-time turns and gravity alignment. */
public final class HeadMotionTest {
    private static final Rotation ID=Rotation.fromVector(0,0,0);
    private static final long START=1_000_000_000L;

    private static float[] publish(ParallaxRuntimePose runtime, int i, int period, double x, Rotation q) {
        long now=START+i*START/180;
        long frame=START+(i-i%period)*START/180;
        runtime.observe(now,now);
        Rotation body=new Rotation(-q.y(),q.x(),q.z(),q.w());
        var locator=new GyroPose.LocatorPose(0,x,0,body);
        runtime.publish(new GyroPose.Sample(now,frame,0,0,0,ID,locator));
        float[] out=new float[13];
        if (runtime.read(out,now)!=now) throw new AssertionError("missing pose");
        return out;
    }

    private static Rotation orientation(float[] out) {
        return new Rotation(out[3],out[4],out[5],out[6]).normalized();
    }

    static void lateral(int hz, double speed) {
        var runtime=new ParallaxRuntimePose(1.5f,true);
        int period=180/hz, n=0;
        double sum=0, max=0, lag=0, prev=0;
        for (int i=0;i<540;i++) {
            double x=speed*(i-i%period)/180;
            float[] out=publish(runtime,i,period,x,ID);
            if (i>=180) {
                double e=(out[0]-prev)*180-speed;
                sum+=e*e;
                max=Math.max(max,Math.abs(e));
                lag=Math.max(lag,Math.abs(x-out[0]));
                n++;
            }
            prev=out[0];
        }
        System.out.printf("%d Hz %.2f m/s lateral: speed RMS error %.3f peak %.3f m/s, lag %.2f mm%n",
                hz,speed,Math.sqrt(sum/n),max,lag*1000);
        if (Math.sqrt(sum/n)>.03 || lag>Math.abs(speed)/hz+.018) throw new AssertionError("uneven motion");
    }

    static void roll(double angle) {
        var runtime=new ParallaxRuntimePose(1.5f,true);
        var tilt=Rotation.fromVector(0,0,angle);
        Vec up=new Vec(0,9.81,0).rotate(tilt.inverse());
        float[] out=null;
        for (int i=0;i<450;i++) {
            out=publish(runtime,i,12,0,ID);
            if (i<90) runtime.gravity(0,9.81,0,1);
            else if (i<230) runtime.gravity(up.x(),up.y(),up.z(),.001);
            else runtime.gravity(2,9.6,0,0);
        }
        if (orientation(out).errorDegrees(tilt)>.01) throw new AssertionError("gravity roll");
        for (int i=450;i<=540;i++)
            out=publish(runtime,i,12,0,Rotation.fromVector(0,0,(i-450)*.003));
        if (orientation(out).errorDegrees(Rotation.fromVector(0,0,angle+.27))>.01)
            throw new AssertionError("real roll suppressed");
        ParallaxRuntimePose.trimQuarters=1;
        runtime.read(out,START+3*START);
        if (orientation(out).errorDegrees(Rotation.fromVector(0,0,angle+.27+Math.toRadians(.25)))>.01)
            throw new AssertionError("left trim sign");
        ParallaxRuntimePose.trimQuarters=0;
        runtime.observe(1,START+4*START);
        if(runtime.ready(START+4*START)) throw new AssertionError("clock reset");
    }

    static void turn(double speed) {
        var runtime=new ParallaxRuntimePose(1.5f,true);
        for(int i=0;i<360;i++) {
            double angle=i*speed/180;
            float[] out=publish(runtime,i,12,0,Rotation.fromVector(0,angle,0));
            if (i<60) continue;
            Rotation prediction=Rotation.fromVector(out[7]*.02,out[8]*.02,out[9]*.02).multiply(orientation(out));
            if(prediction.errorDegrees(Rotation.fromVector(0,angle+speed*.02,0))>.001)
                throw new AssertionError("yaw prediction");
        }
    }

    static void tiltedYaw(boolean calibrated) {
        var runtime=new ParallaxRuntimePose(1.5f,true);
        Rotation level=Rotation.fromVector(-.32,0,0);
        Rotation mount=calibrated ? Rotation.fromVector(-.22,0,0) : level;
        if(calibrated) runtime.setAlignment(new PlaneCalibration.Alignment(mount,0,0));
        Vec up=new Vec(0,9.81,0).rotate(level.inverse());
        Vec grip=new Vec(.08,-.12,-.38);
        for(int i=0;i<=900;i++) {
            Rotation yaw=Rotation.fromVector(0,i<450 ? 0 : .65*Math.sin((i-450)*Math.PI/225),0);
            Rotation raw=level.inverse().multiply(yaw).multiply(level);
            var pose=publish(runtime,i,12,0,raw);
            runtime.gravity(up.x(),up.y(),up.z(),0);
            if(i<450) continue;
            Vec right=new Vec(1,0,0).rotate(orientation(pose));
            if(Math.abs(right.y())>.0001) throw new AssertionError("yaw leaked into roll");
            var handBasis=calibrated ? mount : runtime.defaultHandBasis();
            Vec hand=grip.rotate(yaw.inverse()).rotate(level.inverse()).rotate(handBasis).rotate(orientation(pose));
            if(hand.minus(grip).length()>.0001) throw new AssertionError("grip changed height on turn");
        }
    }

    static void cinema() {
        var fixed = new ParallaxRuntimePose(1.32f, true, true);
        if (!fixed.cinema() || fixed.eyeHeight()!=1.32f || new ParallaxRuntimePose(1.5f,true).cinema()
                || new ParallaxRuntimePose(1.5f,false,true).cinema()) throw new AssertionError("mode selection");
        for (int i=0; i<240; ++i) {
            long time=START+i*5_000_000L;
            fixed.observe(time,time+42_000_000L);
            fixed.gravity(0,9.81,0,.25);
            var locator=new GyroPose.LocatorPose(.1,-.2,.3,Rotation.fromVector(0,.2,0));
            fixed.publish(new GyroPose.Sample(time,time,0,0,0,ID,locator));
            if (fixed.ready(time+42_000_000L) || fixed.read(new float[13],time+42_000_000L)!=0)
                throw new AssertionError("visual pose leaked into cinema mode");
            if (fixed.exposureTime(time)!=time+42_000_000L || fixed.turnRate()!=.5)
                throw new AssertionError("grip clock or turn rate lost");
        }
        System.out.println("Cinema isolation and optical grip timing passed.");
    }

    public static void main(String[] args) {
        cinema();
        for(int hz:new int[]{15,30}) for(double speed:new double[]{.08,.24,-.45}) lateral(hz,speed);
        roll(.045);
        roll(-.045);
        turn(1.2);
        turn(-1.2);
        tiltedYaw(true);
        tiltedYaw(false);
        System.out.println("Gravity, real roll, trim and 20 ms yaw prediction passed.");
    }
}
