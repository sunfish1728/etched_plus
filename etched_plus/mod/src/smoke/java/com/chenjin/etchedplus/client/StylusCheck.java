package com.chenjin.etchedplus.client;

public final class StylusCheck {
    private static int[] quad(int turns,float... coords) {
        int[] data=new int[32];
        double a=turns*Math.PI/2;
        for (int i=0;i<4;i++) {
            float x=coords[i*3]-8,z=coords[i*3+2]-8;
            data[i*8]=Float.floatToIntBits((float)(8+x*Math.cos(a)-z*Math.sin(a))/16);
            data[i*8+1]=Float.floatToIntBits(coords[i*3+1]/16);
            data[i*8+2]=Float.floatToIntBits((float)(8+x*Math.sin(a)+z*Math.cos(a))/16);
        }
        return data;
    }

    public static void run() {
        for (int i=0;i<4;i++) {
            var plane=new StylusPlane(i);
            var face=quad(i,2.293f,6,14.121f, 2.293f,8,14.121f, 7.243f,8,9.172f, 7.243f,6,9.172f);
            assert plane.matches(face);
            assert !new StylusPlane((i+1)%4).matches(face);
            face[1]=Float.floatToIntBits(.5f);
            face[25]=Float.floatToIntBits(.5f);
            assert plane.matches(face);
            face[0]=Float.floatToIntBits(.5f);
            assert !plane.matches(face);
            assert !plane.matches(quad(i,2,6,2, 2,6,14, 14,6,14, 14,6,2));
            assert !plane.matches(quad(i,2,0,2, 2,6,2, 14,6,2, 14,0,2));
        }
    }
}
