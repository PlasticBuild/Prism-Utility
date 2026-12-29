package com.plasticbuild.prism;

import android.graphics.*;
import android.view.View;
import android.content.Context;

final class Glyph extends View {
    final int id,color;
    Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    Canvas c;
    Glyph(Context a,int type,int tint){super(a);id=type;color=tint;setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
    void line(float...points){Path p=new Path();p.moveTo(points[0],points[1]);for(int i=2;i<points.length;i+=2)p.lineTo(points[i],points[i+1]);c.drawPath(p,pen);}
    void circle(float x,float y,float r){c.drawCircle(x,y,r,pen);}
    void box(float l,float t,float r,float b){c.drawRoundRect(l,t,r,b,2,2,pen);}
    void play(int x,int y){line(x-2,y-3,x+3,y,x-2,y+3,x-2,y-3);}
    void film(){box(2,3,22,20);line(2,7,22,7);for(int x=6;x<22;x+=4)line(x,3,x,7);}
    protected void onDraw(Canvas canvas){
        c=canvas;int saved=c.save();float u=Math.min(getWidth(),getHeight())/24f;
        c.translate((getWidth()-24*u)/2,(getHeight()-24*u)/2);c.scale(u,u);
        pen.setStyle(Paint.Style.STROKE);pen.setStrokeCap(Paint.Cap.ROUND);pen.setStrokeJoin(Paint.Join.ROUND);pen.setStrokeWidth(id<11?1.5f:1.8f);pen.setColor(color);
        switch(id){
        case 0:box(2,4,15,15);play(8,9);line(19,5,22,8,19,11);line(22,8,17,8);line(4,17,1,20,4,23);line(1,20,8,20);box(11,13,22,22);line(14,13,14,22);break;
        case 1:film();circle(8,16,1.9f);circle(16,16,1.9f);line(9,15,17,9);line(15,15,7,9);break;
        case 2:box(2,3,16,14);play(8,8);box(9,10,22,21);line(13,16,18,16);line(15.5f,13.5f,15.5f,18.5f);break;
        case 3:for(int k=0;k<8;k++)c.drawArc(2,2,22,22,k*45+5,k==0?32:27,false,pen);play(12,12);break;
        case 4:box(2,4,22,20);line(11,8,6,12,11,16,11,8);line(18,8,13,12,18,16,18,8);break;
        case 5:box(2,3,22,21);line(6,7,10,11,10,7);line(6,11,10,11);line(18,17,14,13,14,17);line(18,13,14,13);break;
        case 6:film();play(12,13);line(6,10,6,17);line(18,10,18,17);break;
        case 7:box(2,4,16,15);play(8,9);line(21,17,21,9,18,10);circle(18,18,3);break;
        case 8:circle(7,18,3);circle(18,15,3);line(10,18,10,6,21,3,21,15);line(10,10,21,7);break;
        case 9:case 10:for(int j=0;j<7;j++){int v=new int[]{2,5,3,7,4,6,2}[j];line(j*3+3,10-v,j*3+3,10+v);}if(id==9){line(10,22,16,16);line(10,16,16,22);}else{line(9,20,15,20);line(12,17,12,23);}break;
        case 11:line(2,11,12,2,22,11,20,11,20,21,14,21,14,15,10,15,10,21,4,21,4,11,2,11);break;
        case 12:line(2,19,2,5,9,5,12,8,22,8,22,19,2,19);line(2,11,22,11);break;
        case 13:circle(12,12,3);circle(12,12,8);for(int k=0;k<8;k++){c.rotate(45,12,12);line(12,2,12,4);}break;
        case 14:line(9,5,16,12,9,19);break;
        case 15:line(11,4,3,12,11,20);line(4,12,21,12);break;
        case 16:line(5,12,19,12);line(12,5,12,19);break;
        case 17:line(6,6,18,18);line(6,18,18,6);break;
        case 18:circle(12,12,10);play(12,12);break;
        case 19:line(12,3,12,16);line(6,10,12,16,18,10);line(3,16,3,21,21,21,21,16);break;
        case 20:line(5,9,12,16,19,9);break;
        case 21:line(5,15,12,8,19,15);break;
        case 23:box(3,3,10,10);box(14,3,21,10);box(3,14,10,21);box(14,14,21,21);break;
        case 24:box(5,2,19,22);line(8,8,16,8);line(8,12,16,12);line(8,16,14,16);break;
        case 25:box(2,3,22,21);circle(16,8,2);line(3,18,9,11,13,16,16,13,21,19);break;
        case 26:line(4,5,20,5);line(12,5,12,19);line(8,19,16,19);break;
        case 27:circle(10,10,7);line(15,15,21,21);break;
        case 28:line(4,15,16,3,21,8,9,20,3,21,4,15);line(13,6,18,11);line(14,21,22,21);break;
        case 29:case 30:
            if(id==30){c.translate(24,0);c.scale(-1,1);}
            line(10,7,10,3,21,3,21,21,10,21,10,17);line(2,12,15,12);line(11,8,15,12,11,16);break;
        case 31:circle(8,14,5);circle(16,14,5);circle(12,8,5);break;
        case 32:box(4,10,20,22);c.drawArc(7,2,17,12,180,180,false,pen);line(7,7,7,10);line(17,7,17,10);line(12,15,12,17);break;
        case 33:line(7,7,2,12,7,17);line(17,7,22,12,17,17);line(14,4,10,20);break;
        case 34:line(10,3,6,21);line(18,3,14,21);line(4,9,21,9);line(3,15,20,15);break;
        case 35:box(3,6,21,21);box(2,2,22,6);line(11,7,13,7,13,10,11,10,11,13,13,13);box(10,14,14,18);break;
        case 36:line(2,10,2,20,22,20,22,10);line(2,10,7,10,9,14,15,14,17,10,22,10);line(12,10,12,2);line(8,6,12,2,16,6);break;
        case 22:circle(12,12,10);line(7,12,11,16,17,8);break;
        }c.restoreToCount(saved);
    }
}
