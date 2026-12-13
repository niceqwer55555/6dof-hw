package org.freedesktop.monado.openxr_runtime;

import java.io.*;
import java.nio.file.*;
import java.util.zip.*;
import java.util.Locale;

public class StereoHandsReplay {
    public static void main(String[] args) throws Exception {
        try (var in=new DataInputStream(new BufferedInputStream(new InflaterInputStream(
                Files.newInputStream(Path.of(args[0])),new Inflater(),65536)));
             var apk=new ZipFile(args[1])) {
            if(in.readInt()!=0x50584331) throw new IOException("Expected PXC1");
            byte[] locator=in.readNBytes(in.readInt());
            for(int i=0;i<2;i++) in.skipNBytes(in.readInt());
            byte[] config=apk.getInputStream(apk.getEntry("assets/cv10-kit-sdk/hand-config.bin")).readAllBytes();
            var tracker=new StereoHands(locator,config);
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
            }
        }
    }
}
