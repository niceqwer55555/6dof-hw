package org.freedesktop.monado.openxr_runtime;

import java.io.*;
import java.nio.*;
import java.util.*;

/** Compares raw PnP translation and gyro-constrained translation on the same inliers. */
public final class HeadReplay {
    private static double distance(double[] a, double[] b) {
        return Math.hypot(Math.hypot(a[0]-b[0], a[1]-b[1]), a[2]-b[2]);
    }

    private static double[] center(List<double[]> p, int begin, int end) {
        double[] result = new double[3];
        for (int i=0; i<3; i++) {
            double[] values = new double[end-begin];
            for (int k=begin; k<end; k++) values[k-begin]=p.get(k)[i];
            Arrays.sort(values);
            result[i]=(values[(values.length-1)/2]+values[values.length/2])/2;
        }
        return result;
    }

    private static void report(String label, List<double[]> p) {
        int n=p.size();
        if (n<70) throw new IllegalArgumentException("Need at least 70 stereo poses");
        double[] steps = new double[n-1];
        for (int i=1; i<n; i++) steps[i-1]=1000*distance(p.get(i),p.get(i-1));
        Arrays.sort(steps);
        double d=distance(center(p,10,40),center(p,n-30,n));
        System.out.printf(Locale.ROOT,"%s: %d poses, P95 step %.2f mm, median endpoint displacement %.2f mm%n",
                label,n,steps[(int)(.95*(n-2))],d*1000);
    }

    public static void main(String[] args) throws IOException {
        try (var in=new DataInputStream(new BufferedInputStream(new FileInputStream(args[0])))) {
            byte[] calibration = in.readNBytes(0x840);
            var tracker = new GyroPose(calibration,true);
            long shift = Math.round(-ByteBuffer.wrap(calibration).order(ByteOrder.LITTLE_ENDIAN).getDouble(0x4e0)*1e9);
            var raw = new ArrayList<double[]>();
            var fused = new ArrayList<double[]>();
            int dropped = 0;
            for (int kind; (kind=in.read())!=-1;) {
                long time=in.readLong();
                if (kind==1) {
                    tracker.add(time,in.readFloat(),in.readFloat(),in.readFloat());
                    continue;
                }
                if (kind!=2) throw new IOException("Invalid replay packet");
                double[] p={in.readDouble(),in.readDouble(),in.readDouble()};
                double[] r={in.readDouble(),in.readDouble(),in.readDouble()};
                int count=in.readInt();
                if (count<8 || count>100000) throw new IOException("Invalid inlier count");
                double[] cloud = new double[count*5];
                for (int i=0; i<cloud.length; i++) cloud[i]=in.readDouble();
                tracker.correct(time,p,r,cloud);
                var pose=tracker.sample(time+shift);
                if (pose==null || pose.visualTime()!=time+shift) {
                    dropped++;
                    continue;
                }
                raw.add(p);
                fused.add(new double[]{pose.x(),pose.y(),pose.z()});
            }
            System.out.println("Unpaired observations: "+dropped);
            report("PnP",raw);
            report("Gyro constrained",fused);
        }
    }
}
