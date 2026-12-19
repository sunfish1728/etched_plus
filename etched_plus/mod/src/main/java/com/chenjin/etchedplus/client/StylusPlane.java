package com.chenjin.etchedplus.client;

// Etched 3.0.4: x=4, y=6..8, z=7..14 rotated -45 degrees about (3,6,12).
final class StylusPlane {
    private final double[] x=new double[2],z=new double[2];

    StylusPlane(int turns) {
        for (int i=0;i<2;i++) {
            double dz=i==0?-5:2;
            x[i]=3+(1-dz)/Math.sqrt(2);
            z[i]=12+(1+dz)/Math.sqrt(2);
            for (int n=0;n<turns;n++) {
                double oldX=x[i];
                x[i]=16-z[i];
                z[i]=oldX;
            }
        }
    }

    private static boolean near(double a,double b) { return Math.abs(a-b)<.01; }

    // Include the zero-area edge faces. Vertex order and face normals vary after baking.
    boolean matches(int[] vertices) {
        if (vertices.length<12 || vertices.length%4!=0) return false;
        for (int i=0;i<vertices.length;i+=vertices.length/4) {
            float vx=16*Float.intBitsToFloat(vertices[i]);
            float vy=16*Float.intBitsToFloat(vertices[i+1]);
            float vz=16*Float.intBitsToFloat(vertices[i+2]);
            if (!near(vy,6) && !near(vy,8)) return false;
            if (!(near(vx,x[0]) && near(vz,z[0])) && !(near(vx,x[1]) && near(vz,z[1]))) return false;
        }
        return true;
    }
}
