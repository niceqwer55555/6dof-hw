package org.freedesktop.monado.openxr_runtime;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.*;
import java.util.zip.*;
import org.freedesktop.monado.openxr_runtime.GyroPose.Rotation;
import org.freedesktop.monado.openxr_runtime.StereoHands.Vec;

/** Deterministic stereo measurements with known range. Exercises the production spot detector. */
public final class StereoHandsRangeTest {
    static final int W = 640, H = 480;
    static final long STEP = 33_333_333L;
    private final Cv10KitCalibration.CameraCalibration[] cameras;
    private final Vec[][] model = new Vec[2][16];
    private final byte[] locator, config;

    private StereoHandsRangeTest(byte[] locator, byte[] config) throws IOException {
        this.locator = locator;
        this.config = config;
        cameras = Cv10KitCalibration.locatorCameras(locator);
        ByteBuffer b = ByteBuffer.wrap(config).order(ByteOrder.LITTLE_ENDIAN);
        for (int side=0; side<2; side++) for (int k=0; k<16; k++) {
            int i = 0xc18*side + 0x1a8 + 28*k;
            model[side][k] = new Vec(b.getFloat(i), b.getFloat(i+4), b.getFloat(i+8));
        }
    }

    private void spot(byte[] pixels, int eye, Vec point) {
        var camera = cameras[eye];
        var m = camera.tbc;
        Vec p = point.minus(new Vec(m[4],m[5],m[6])).rotate(new Rotation(m[0],m[1],m[2],m[3]).inverse());
        double r = Math.hypot(p.x(), p.y());
        double theta = Math.atan2(r, p.z()), a = theta*theta;
        var d = camera.distortion;
        double s = theta*(1 + a*(d[0] + a*(d[1] + a*(d[3] + a*d[4]))))/r;
        var k = camera.intrinsics;
        int x = (int)Math.round(k[2] + k[0] * p.x() * s);
        int y = (int)Math.round(k[3] + k[1] * p.y() * s);
        if (x<1 || y<1 || x>=W-1 || y>=H-1) return;
        for (int dy=-1; dy<=1; dy++)
            for (int dx=-1; dx<=1; dx++) pixels[(y+dy)*W+x+dx]=(byte)190;
    }

    private static Vec center(int side, int frame) {
        double reach = Math.min(frame, 100-frame)*.007;
        return new Vec(.075,side==0 ? -.115 : .08,-.29-reach);
    }

    private void ring(byte[][] eyes, int side, int frame, boolean partial) {
        var orientation = Rotation.fromVector(.1, .16+frame*.002, -.18)
                .multiply(Rotation.fromVector(0, -Math.PI/2, 0))
                .multiply(Rotation.fromVector(Math.PI, 0, 0));
        int[] ids = {1, 2, 4, 5, 6, 7, 8, 9, 10, 13};
        for (int i=0; i<ids.length; i++) {
            Vec led = center(side,frame).plus(model[side][ids[i]].rotate(orientation));
            for (int eye=0; eye<2; eye++) {
                if (partial && eye!=side && i%3!=0) continue;
                spot(eyes[eye],eye,led);
            }
        }
    }

    private void testPlane() throws Exception {
        var flat=new StereoHands(locator, config, true);
        var frames=new OpticalHands.PlaneFrames();
        var fit=new PlaneCalibration(0);
        for (int i=1;i<=150;i++) {
            long ns=i*STEP;
            int side=i%2;
            byte[][] eyes=new byte[2][W*H];
            Vec center=new Vec(-.033,side==0 ? -.135 : .085,-.36);
            // The normal is tilted away from the worn orientation. Alternate one
            // illuminated controller at a time so same-frame matching cannot pass.
            var orientation=Rotation.fromVector(.36, (side==0 ? 1 : -1)*.48, -.42);
            for (int id:new int[]{1,2,4,5,6,7,8,9,10,13}) {
                Vec led=center.plus(model[side][id].rotate(orientation));
                for (int eye=0;eye<2;eye++) spot(eyes[eye],eye,led);
            }
            var pair=flat.detect(eyes[0], eyes[1], ns);
            var f=side==0 ? pair.left() : pair.right();
            if (f==null || (side==0 ? pair.right() : pair.left())!=null)
                throw new AssertionError("resting identity "+side);
            var p=f.center();
            Vec grip=new Vec(p.y(),-p.x(),p.z());
            frames.accept(ns,side==0 ? grip:null,side==1 ? grip:null);
            var observation=frames.read(ns);
            if (observation!=null) fit.add(observation.ns(),observation.left(),observation.right(),new Vec(0,9.81,0),0);
        }
        var result=fit.finish(PlaneCalibration.CV10);
        System.out.printf("Resting: %d unique pairs, L/R %.1f/%.1f mm%n",fit.count(),
                result.left()*1000,result.right()*1000);
        if (fit.count()!=75 || Math.abs(result.left()+.030)>.005 || Math.abs(result.right()+.030)>.005)
            throw new AssertionError("resting height");
    }

    private void test(int side) throws Exception {
        var tracker = new StereoHands(locator, config);
        var cold = new StereoHands(locator, config);
        long ns = 1_000_000_000L;
        int total = 0, withoutHistory = 0, partial = 0, recovered = 0, wrong = 0;
        double worst = 0;
        for (int i=0; i<=100; i++,ns+=STEP) {
            byte[][] eyes = new byte[2][W*H];
            boolean clipped = i>=20 && i<80;
            ring(eyes,side,i,clipped);
            var baseline = cold.detect(eyes[0].clone(), eyes[1].clone(), ns*10);
            if ((side==0 ? baseline.left() : baseline.right()) != null) withoutHistory++;
            var pair = tracker.detect(eyes[0],eyes[1],ns);
            var f = side==0 ? pair.left() : pair.right();
            if ((side==0 ? pair.right() : pair.left())!=null) wrong++;
            if (f==null) continue;
            if (clipped) partial++;
            if (clipped && i>=50) recovered++;
            worst = Math.max(worst, f.center().minus(center(side,i)).length());
            total++;
        }
        System.out.printf("Side %d: %d/101, cold %d, clipped %d/60, return %d, wrong %d, max %.2f mm%n",
                side,total,withoutHistory,partial,recovered,wrong,worst*1000);
        if (partial < 57 || total < 98 || wrong != 0 || worst > .025 || withoutHistory > 41)
            throw new AssertionError("Range or identity regression for side " + side);
    }

    private void checkRejection(int side) throws Exception {
        long start = 1_000_000_000L;
        var tracker = new StereoHands(locator,config);
        byte[][] full = new byte[2][W*H];
        ring(full,side,18,false);
        var initial = tracker.detect(full[0],full[1],start);
        if ((side==0 ? initial.left() : initial.right()) == null)
            throw new AssertionError("No initial lock");
        byte[][] partial = new byte[2][W*H];
        ring(partial,side,19,true);
        reject(tracker.detect(partial[0].clone(),partial[1].clone(),start-1), "out of order");
        reject(tracker.detect(partial[0].clone(),partial[1].clone(),start), "duplicate");
        reject(tracker.detect(new byte[W*H],partial[1].clone(),start+STEP), "missing first eye");
        reject(tracker.detect(partial[0].clone(),new byte[W*H],start+2*STEP), "missing second eye");
        reject(tracker.detect(new byte[W*H],new byte[W*H],start+3*STEP), "blackout");
        // Simulate an implausible reach of more than 20 cm during a brief blackout.
        byte[][] jump = new byte[2][W*H];
        ring(jump,side,50,true);
        reject(tracker.detect(jump[0],jump[1],start+4*STEP), "sudden jump");
        reject(tracker.detect(partial[0],partial[1],start+9*STEP), "stale seed");
        ring(full,side,19,false);
        var fresh = tracker.detect(full[0],full[1],start+10*STEP);
        if ((side==0 ? fresh.left() : fresh.right()) == null)
            throw new AssertionError("Failed to reacquire after blackout");
    }

    private static void reject(StereoHands.Pair pair, String condition) {
        if (pair.left()!=null || pair.right()!=null) throw new AssertionError(condition + " " + pair);
    }

    public static void main(String[] args) throws Exception {
        try (var in = new DataInputStream(new InflaterInputStream(Files.newInputStream(Path.of(args[0]))));
             var apk = new ZipFile(args[1])) {
            if (in.readInt()!=0x50584331) throw new IOException("Expected PXC1");
            byte[] locator = in.readNBytes(in.readInt());
            byte[] template = apk.getInputStream(apk.getEntry("assets/cv10-kit-sdk/hand-config.bin")).readAllBytes();
            var test = new StereoHandsRangeTest(locator,template);
            test.testPlane();
            test.test(0);
            test.test(1);
            test.checkRejection(0);
            test.checkRejection(1);
        }
    }
}
