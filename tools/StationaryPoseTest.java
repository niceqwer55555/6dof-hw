package org.freedesktop.monado.openxr_runtime;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.freedesktop.monado.openxr_runtime.GyroPose.Rotation;
import org.freedesktop.monado.openxr_runtime.StereoHands.Vec;

/** Deterministic 90 Hz runtime output with 30 Hz cameras and 100 Hz hand IMU. */
public final class StationaryPoseTest {
    private static final long START = 1_000_000_000L;
    private static final long TICK = START / 90;
    private static final Rotation ID = Rotation.fromVector(0,0,0);
    private static final Vec ZERO = new Vec(0,0,0);

    private static double head(ParallaxRuntimePose runtime, int index, double x) {
        long now = START + index*TICK;
        runtime.observe(now, now);
        var locator = new GyroPose.LocatorPose(0,x,0,ID);
        runtime.publish(new GyroPose.Sample(now,now-index%3*TICK,0,0,0,ID,locator));
        float[] pose = new float[7];
        if (runtime.read(pose,now) != now) throw new AssertionError("missing head pose");
        return pose[0];
    }

    private static void headMotion() {
        var runtime = new ParallaxRuntimePose(1.5f,true);
        double sum = 0, lag = 0;
        for (int i=0; i<270; i++) {
            int frame = i/3;
            double x = frame<60 ? .005*Math.sin(1.7*frame) : .008*(frame-60);
            double out = head(runtime,i,x);
            if (i>=90 && i<180) sum += out*out;
            if (i>=180) lag = Math.max(lag,Math.abs(x-out));
        }
        double rms = Math.sqrt(sum/90);
        System.out.printf("Head hold RMS %.3f mm, ramp max lag %.3f mm%n",1000*rms,1000*lag);
        if (rms > .0006 || lag > .025) throw new AssertionError("head hold or response");
    }

    private static void loss() {
        var runtime = new ParallaxRuntimePose(1.5f,true);
        for (int i=0;i<9;i++) head(runtime,i,0);
        runtime.publish(null);
        for (int i=9;i<36;i++) {
            long t = START+i*TICK;
            runtime.observe(t,t);
            if (runtime.ready(t) || runtime.read(new float[7],t)!=0)
                throw new AssertionError("stale pose published");
        }
        double peak=0;
        for (int i=36;i<39;i++) peak=Math.max(peak,head(runtime,i,.060));
        System.out.printf("Head single 60 mm frame after loss: peak %.3f mm%n",peak*1000);
        if (peak>.0025) throw new AssertionError("repeat polls confirmed bad frame");
        for (int i=39;i<120;i++) head(runtime,i,.060);
        if (Math.abs(head(runtime,120,.060)-.060)>.0005) throw new AssertionError("failed to converge");
    }

    private static void gyro() throws Exception {
        var bytes=ByteBuffer.allocate(0x840).order(ByteOrder.LITTLE_ENDIAN);
        for (int i=0;i<3;i++) bytes.putDouble(0xb0+40*i,1);
        var gyro=new GyroPose(bytes.array(), true);
        double[] cloud = new double[45];
        int k=0;
        for(int i=-1;i<=1;i++) for(int j=-1;j<=1;j++) {
            cloud[k++]=.3*i; cloud[k++]=.3*j; cloud[k++]=2;
            cloud[k++]=.15*i; cloud[k++]=.15*j;
        }
        gyro.add(START,0,0,0);
        gyro.correct(START,new double[3],new double[3],cloud);
        long t=START;
        for(int i=0;i<30;i++) gyro.add(t+=10_000_000L,0,0,0);
        if(gyro.sample(t)!=null) throw new AssertionError("stale gyro pose");
        gyro.correct(t,new double[3],new double[]{0,.03,0},cloud);
        var restored=gyro.sample(t);
        if (restored==null || restored.visualTime()!=t || restored.rotation().errorDegrees(ID)>.036)
            throw new AssertionError("visual angle jumped");
        for(int i=0;i<10;i++) gyro.add(t+=10_000_000L,0,1,0);
        if(gyro.sample(t).rotation().errorDegrees(Rotation.fromVector(0,.095,0))>.036)
            throw new AssertionError("gyro response lagged");

        // 15 Hz visual updates, one degree/second of steady gyro bias.
        gyro=new GyroPose(bytes.array(),true);
        for(int i=0;i<=1500;i++) {
            t=START+i*10_000_000L;
            gyro.add(t,.0174533f,0,0);
            if(i%7==0) {
                gyro.correct(t,new double[3],new double[3],cloud);
                if(gyro.sample(t)==null || gyro.sample(t).visualTime()!=t)
                    throw new AssertionError("bias caused reference loss");
            }
        }
        double drift=gyro.sample(t).rotation().errorDegrees(ID);
        System.out.printf("Head residual after 15 s of gyro bias %.4f deg%n",drift);
        if(drift>.025) throw new AssertionError("persistent gyro drift");
    }

    private static void hands() {
        var track = new OpticalHands.Track();
        double peak=0;
        for (int i=0;i<20;i++) {
            long t=START+i*3*TICK;
            double x=i==4 ? .020 : i<10 ? 0 : .025*(i-10);
            track.update(new StereoHands.Fit(new Vec(0,x,-.35),ID,8,1,255,255),t,ZERO);
            double out=track.read(t).ring().x();
            if(i<10) peak=Math.max(peak,Math.abs(out));
            if(i>=12 && Math.abs(out-x)>.001) throw new AssertionError("sustained motion stepped");
        }
        System.out.printf("Hand single 20 mm frame: peak %.3f mm%n",peak*1000);
        if(peak>.0041) throw new AssertionError("unconfirmed ring jump");
    }

    private static void aim() {
        var pointer=new HandPointer(true);
        double peak=0;
        for(int i=0;i<200;i++) {
            double speed=i==0 ? 0 : (i%2==1 ? .12 : -.12);
            var p=pointer.step(START+i*10_000_000L,0,0,9.81,0,0,speed,false);
            if(i>100) peak=Math.max(peak,p.orientation().errorDegrees(Rotation.fromVector(0,.0006,0)));
        }
        System.out.printf("Ray alternating input: peak deviation %.4f deg%n",peak);
        if(peak>.01) throw new AssertionError("ray jitter");
    }

    public static void main(String[] args) throws Exception {
        headMotion();
        loss();
        gyro();
        hands();
        aim();
    }
}
