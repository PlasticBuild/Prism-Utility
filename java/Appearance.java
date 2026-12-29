// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.content.Context;
import android.graphics.Color;
import java.util.Locale;

final class Appearance {
    static final String[] NAMES={"Lavender","Blue","Cyan","Teal","Green","Amber","Orange","Rose","Pink","Silver"};
    private static final int[] COLORS={0xff8d78e5,0xff377af0,0xff009cc4,0xff008f83,0xff388d51,0xffb87900,0xffdd6738,0xffd34d64,0xffc052ad,0xff828b99};
    static String theme(Context c){return c.getSharedPreferences("settings",0).getString("theme","Dark");}
    static boolean light(Context c){
        String t=theme(c);return t.equals("Light")||t.equals("System")&&(c.getResources().getConfiguration().uiMode&48)==16;
    }
    static int mix(int a,int b,float t){
        return Color.rgb(Math.round(Color.red(a)*(1-t)+Color.red(b)*t),Math.round(Color.green(a)*(1-t)+Color.green(b)*t),Math.round(Color.blue(a)*(1-t)+Color.blue(b)*t));
    }
    static double contrast(int a,int b){
        double x=Color.luminance(a),y=Color.luminance(b);
        return (Math.max(x,y)+.05)/(Math.min(x,y)+.05);
    }
    static int readable(int seed,boolean light,int... backgrounds){
        int end=light?Color.BLACK:Color.WHITE;
        for(int i=0;i<=100;i++){
            int candidate=mix(seed,end,i/100f);
            boolean pass=true;
            for(int b:backgrounds)if(contrast(candidate,b)<4.5){pass=false;break;}
            if(pass)return candidate;
        }
        return end;
    }
    static int accent(Context c,boolean light){
        String choice=c.getSharedPreferences("settings",0).getString("accent","Lavender");
        if(choice.equals("Lavender"))return light?0xff5941bc:0xffc2b5ff;
        int seed=COLORS[0];
        for(int i=0;i<NAMES.length;i++)if(NAMES[i].equals(choice))seed=COLORS[i];
        if(choice.matches("#[0-9a-fA-F]{6}"))seed=Color.parseColor(choice);
        return readable(seed,light,light?0xffe9e6f8:0xff393841,light?0xfff6f5fb:0xff1c1c20);
    }
    static int onAccent(int accent){return contrast(accent,Color.BLACK)>contrast(accent,Color.WHITE)?Color.BLACK:Color.WHITE;}
    static String hex(int c){return String.format(Locale.ROOT,"#%06X",c&0xffffff);}
}
