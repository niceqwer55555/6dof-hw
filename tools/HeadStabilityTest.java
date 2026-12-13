package org.freedesktop.monado.openxr_runtime;

import org.freedesktop.monado.openxr_runtime.GyroPose.Rotation;

/** Controlled background at varying depth, seen by a rotating and translating headset. */
public final class HeadStabilityTest {
    private static double[] points(Rotation camera, double x, double y, double z) {
        double[] out = new double[5*35];
        int k=0;
        for(int i=-3; i<=3; i++) for(int j=-2; j<=2; j++) {
            double a=.13*i, b=.16*j, c=1.8+.08*i*j;
            var ray=camera.inverse().multiply(new Rotation(a-x,b-y,c-z,0)).multiply(camera);
            out[k++]=a; out[k++]=b; out[k++]=c;
            out[k++]=ray.x()/ray.z(); out[k++]=ray.y()/ray.z();
        }
        return out;
    }

    public static void main(String[] args) {
        for (int i=0;i<=60;i++) {
            double x=i*.004, y=.005*i/60, z=-.002*i;
            var camera=Rotation.fromVector(.002*i, .005*i, -.003*i);
            var rays=points(camera,x,y,z);
            var guess=new double[]{x+.05, y-.035, z+.006};
            var p=GyroPose.solveCenter(rays,camera,guess);
            if (p==null || Math.hypot(p[0]-x,p[1]-y)>1e-7 || Math.abs(p[2]-z)>1e-7)
                throw new AssertionError("translation or rotation at "+i);
            rays[3]+=.04;
            p=GyroPose.solveCenter(rays,camera,guess);
            if (p==null || Math.hypot(p[0]-x,p[1]-y)>.005 || Math.abs(p[2]-z)>.005)
                throw new AssertionError("outlier at "+i);
        }
        var q=Rotation.fromVector(0,0,0);
        if (GyroPose.solveCenter(new double[40],q,new double[3])!=null ||
                GyroPose.solveCenter(new double[35],q,new double[3])!=null)
            throw new AssertionError("unsupported pose");
        System.out.println("61 moving head poses, outliers and insufficient geometry passed.");
    }
}
