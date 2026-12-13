package org.freedesktop.monado.openxr_runtime;

import java.io.*;
import java.nio.file.*;
import java.util.zip.*;
import java.util.Locale;
import java.util.ArrayList;

public class StereoHandsReplay {
    private static double median(ArrayList<Double> values) {
        values.sort(Double::compare);
        int n=values.size();
        return (values.get(n/2)+values.get((n-1)/2))*.5;
    }

    public static void main(String[] args) throws Exception {
        try (var in=new DataInputStream(new BufferedInputStream(new InflaterInputStream(
                Files.newInputStream(Path.of(args[0])),new Inflater(),65536)));
             var apk=new ZipFile(args[1])) {
            if(in.readInt()!=0x50584331) throw new IOException("Expected PXC1");
            byte[] locator=in.readNBytes(in.readInt());
            for(int i=0;i<2;i++) in.skipNBytes(in.readInt());
            byte[] config=apk.getInputStream(apk.getEntry("assets/cv10-kit-sdk/hand-config.bin")).readAllBytes();
            boolean plane=args.length>2 && args[2].equals("--plane");
            var tracker=new StereoHands(locator,config,plane);
            var cameras=Cv10KitCalibration.locatorCameras(locator);
            double midX=(cameras[0].tbc[4]+cameras[1].tbc[4])*.5;
            var left=new ArrayList<Double>();
            var right=new ArrayList<Double>();
            int frames=0;
            byte[] a=new byte[640*480],b=a.clone();
            System.out.println("frame,time,us,left,lerr,lx,ly,lz,right,rerr,rx,ry,rz,left_cam0,left_cam1,right_cam0,right_cam1");
            while(true) {
                try { in.readLong(); } catch(EOFException end) { break; }
                long time=in.readLong(); int n=in.readInt(); in.readShort();
                in.readFully(a); in.readFully(b);
                long start=System.nanoTime();
                var pair=tracker.detect(a,b,time);
                System.out.print(n+","+time+","+(System.nanoTime()-start)/1000);
                for(var f:new StereoHands.Fit[]{pair.left(),pair.right()}) {
                    if(f==null) System.out.print(",0,,,,");
                    else System.out.printf(Locale.ROOT,",%d,%.3f,%.4f,%.4f,%.4f",
                        f.count(),f.rms(),f.center().x(),f.center().y(),f.center().z());
                }
                for (var f : new StereoHands.Fit[]{pair.left(),pair.right()}) {
                    System.out.print(f == null ? ",0,0" :
                            "," + Long.bitCount(f.leftMask()) + "," + Long.bitCount(f.rightMask()));
                }
                System.out.println();
                frames++;
                if (plane && pair.left()!=null && pair.right()!=null) {
                    left.add(midX-pair.left().center().x());
                    right.add(midX-pair.right().center().x());
                }
            }
            // PXC1 has no head accelerometer data. Only report the unlevelled height
            // difference at rest, never generate a calibration profile from this replay.
            if (plane && !left.isEmpty()) {
                var geometry=PlaneCalibration.CV10;
                double target=geometry.grip()-geometry.lens();
                System.err.printf(Locale.ROOT,"Resting pairs %d/%d. Net change at rest L/R %+.1f/%+.1f mm (no IMU)%n",
                        left.size(),frames,1000*(target-median(left)),1000*(target-median(right)));
            }
        }
    }
}
