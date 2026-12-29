// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.content.res.ColorStateList;
import android.graphics.*;
import android.net.Uri;
import android.widget.*;
import java.io.*;
import java.math.BigDecimal;
import java.util.Map;

/** Editing controls use the same option map as preview, export and saved presets. */
final class MediaEditor {
    private MediaEditor() {}

    static void controls(Main a) {
        boolean video="vedit".equals(a.tool);
        Media first=a.media.get(a.sources.get(0));
        boolean multi=a.studio.active();
        if(!multi){a.title("Timeline");a.trim(first);a.controlsPane();}
        a.title(multi?"Master controls":"Adjustments");
        a.select("Playback speed","speed","0.25 0.5 0.75 1 1.25 1.5 2 3 4 custom");
        if (video) {
            a.group("Frame & motion",()->{
                if(!multi)a.row("Crop",a.val("crop","Full frame"),()->{
                    if(first==null || first.input.width==0) a.toast("Wait for the video to load.");
                    else Timeline.crop(a,Uri.parse(a.sources.get(0)),first.input.width,first.input.height,a.opts,a::refresh);
                });
                a.select("Rotation","rotate","auto 90 -90 180 custom");
                a.select("Flip","flip","auto horizontal vertical both");
                if(a.expanded)a.toggle("Stretch to fit","stretch",false);
                if(a.expanded)a.toggle("Interpolate motion","smooth",false);
            });
            a.group("Color & effects",()->{
                a.select("Look","look","auto mono sepia warm cool vivid negative");
                slider(a,"Brightness","brightness",-1,1,0,0.01,"");
                slider(a,"Contrast","contrast",0,3,1,0.01,"");
                slider(a,"Saturation","saturation",0,3,1,0.01,"");
                if(a.expanded)slider(a,"Gamma","gamma",0.1,5,1,0.05,"");
                if(a.expanded)slider(a,"Hue","hue",-180,180,0,1,"°");
                if(a.expanded)slider(a,"Sharpness","sharpen",0,3,0,0.05,"");
                if(a.expanded)slider(a,"Blur","blur",0,30,0,0.25,"");
                a.toggle("Vignette","vignette",false);
            });
            a.group("Text overlay",()->{
                a.row("Title text",a.val("caption","Add text"),()->a.prompt("Title text","Up to 160 characters",
                        a.val("caption",""),value->{
                            if(value.length()>160)a.toast("Use up to 160 characters.");
                            else a.set("caption",value);
                        }));
                if(a.opts.containsKey("caption")){
                    a.select("Position","captionPosition","bottom middle top");
                    a.select("Text color","captionColor","white yellow cyan black");
                    a.select("Text size","captionSize","small medium large");
                    a.toggle("Contrast panel","captionPanel",true);
                    time(a,"Start","captionStart","Beginning");
                    time(a,"End","captionEnd","End of video");
                }
            });
        }
        a.group(video?"Video & audio fades":"Fades",()->{
            a.hint("Enter seconds on the finished timeline, after trimming and speed changes.");
            if(video){
                time(a,"Fade in from black","vFadeIn","Off");
                time(a,"Fade out to black","vFadeOut","Off");
            }
            time(a,"Audio fade in","aFadeIn","Off");
            time(a,"Audio fade out","aFadeOut","Off");
        });
        a.group("Equalizer & cleanup",()->{
            slider(a,"Bass","bass",-18,18,0,0.5," dB");
            slider(a,"Midrange","mids",-18,18,0,0.5," dB");
            slider(a,"Treble","treble",-18,18,0,0.5," dB");
            if(a.expanded)a.select("Low cut (Hz)","highpass","auto 40 60 80 100 120 150 200 custom");
            a.toggle("Reduce background noise","denoise",false);
            if(a.expanded)a.toggle("Compress dynamic range","compressor",false);
            a.toggle("Normalize loudness","normalize",false);
            if(a.expanded&&"true".equals(a.opts.get("normalize")))slider(a,"Target loudness","lufs",-35,-5,-16,0.5," LUFS");
            a.toggle("Limit peaks","limiter",multi);
        });
        if(!multi)a.group("Mix a second track",()->{
            a.attach("Music or voice-over","externalAudio");
            if(a.opts.containsKey("externalAudio")){
                a.toggle("Replace original audio","replaceMusic",false);
                slider(a,"Second track","musicVolume",0,400,40,1,"%");
                time(a,"Start on timeline","musicDelay","Beginning");
                time(a,"Skip into track","musicSeek","0 s");
                a.toggle("Loop to fill timeline","musicLoop",false);
                a.hint("The second track plays at its original speed. Peak limiting applies to the final mix.");
            }
        });
        if(video)a.group("Audio & tracks",()->a.audioSettings(first,false));
        a.row(multi?"Reset master controls":"Reset edits","Reset",()->a.choose("Reset edits and output settings?",
                new String[]{"Reset and keep source files"},i->{a.defaults();a.section="";a.refresh();}));
    }

    private static void time(Main a,String name,String key,String fallback) {
        int max=key.contains("Fade")?3600:86400;
        a.row(name,a.opts.containsKey(key)?a.val(key,"")+" s":fallback,()->
            a.prompt(name,"Seconds, up to "+max,a.val(key,""),s->{
                if(s.isEmpty()){a.set(key,"");return;}
                try {
                    double value=Double.parseDouble(s.replace(',','.'));
                    if(value>=0 && value<=max){a.set(key,value==0?"":Double.toString(value));return;}
                } catch(NumberFormatException ignored) {}
                a.toast("Use a duration from 0 to "+max+" seconds.");
            }));
    }

    private static void slider(Main a,String label,String key,double min,double max,double base,double step,String unit) {
        LinearLayout panel=a.box(false),line=a.box(true);
        panel.setBackground(a.round(a.panel,15));
        a.pad(panel,15,8);
        line.addView(a.text(label,15,a.ink,false),a.weight());
        TextView value=a.text("",14,a.accent,true);
        line.addView(value);
        panel.addView(line,-1,-2);
        SeekBar bar=new SeekBar(a);
        bar.setContentDescription(label);
        bar.setThumbTintList(ColorStateList.valueOf(a.accent));
        bar.setProgressTintList(ColorStateList.valueOf(a.accent));
        bar.setMax((int)Math.round((max-min)/step));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar b,int p,boolean fromUser){
                double number=Math.round((min+p*step)*100)/100.0;
                String s=BigDecimal.valueOf(number).stripTrailingZeros().toPlainString();
                value.setText(s+unit);
                if(fromUser){
                    if(number==base)a.opts.remove(key);else a.opts.put(key,s);
                }
            }
            public void onStartTrackingTouch(SeekBar b){}
            public void onStopTrackingTouch(SeekBar b){}
        });
        bar.setProgress((int)Math.round((ExportService.d(a.opts,key,base)-min)/step));
        // Setting the lower bound does not trigger a progress event.
        if(value.length()==0)value.setText(BigDecimal.valueOf(min).stripTrailingZeros().toPlainString()+unit);
        a.tap(value,()->{a.opts.remove(key);bar.setProgress((int)Math.round((base-min)/step));});
        value.setContentDescription("Reset "+label);
        panel.addView(bar,-1,a.dp(44));
        a.body.addView(panel,-1,-2);
        a.gap(a.body,4);
    }

    /** Rasterizing locally supports Android fonts and keeps user text out of FFmpeg expressions. */
    static void prepare(Map<String,String> p,File dir,Commands.Input input)throws IOException {
        p.remove("overlayPng");
        String caption=p.getOrDefault("caption","").trim();
        if(caption.isEmpty())return;
        if(caption.length()>160)throw new IOException("Use up to 160 title characters.");
        double w=input.width,h=input.height;
        String crop=p.getOrDefault("crop","");
        if(crop.matches("[0-9]+:[0-9]+:[0-9]+:[0-9]+")){
            String[] parts=crop.split(":");
            w=Double.parseDouble(parts[0]);h=Double.parseDouble(parts[1]);
        }
        double angle=Math.toRadians(ExportService.d(p,"rotate",0));
        double cos=Math.abs(Math.cos(angle)),sin=Math.abs(Math.sin(angle));
        double rotatedWidth=w*cos+h*sin, rotatedHeight=h*cos+w*sin;
        int width=ExportService.n(p,"width",0),height=ExportService.n(p,"height",0);
        if(width<=0)width=(int)Math.round(height>0?height*rotatedWidth/rotatedHeight:rotatedWidth);
        if(height<=0)height=(int)Math.round(width*rotatedHeight/rotatedWidth);
        if(width<8 || height<8 || width>16384 || height>16384)throw new IOException("Choose valid video dimensions.");
        float scale=switch(p.getOrDefault("captionSize","medium")){
            case "small" -> 0.04f;
            case "large" -> 0.09f;
            default -> 0.06f;
        };
        Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.SUBPIXEL_TEXT_FLAG);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        float size=Math.min(320,Math.min(width,height)*scale);
        paint.setTextSize(size);
        float limit=width*.9f;
        if(paint.measureText(caption)+size>limit)paint.setTextSize(size*=limit/(paint.measureText(caption)+size));
        int bw=Math.max(1,(int)Math.ceil(paint.measureText(caption)+size));
        int bh=Math.max(1,(int)Math.ceil(paint.descent()-paint.ascent()+size*.5));
        Bitmap image=Bitmap.createBitmap(bw,bh,Bitmap.Config.ARGB_8888);
        File overlay=File.createTempFile("title-", ".png",dir);
        try(FileOutputStream output=new FileOutputStream(overlay)){
            Canvas canvas=new Canvas(image);
            int color=switch(p.getOrDefault("captionColor","white")){
                case "cyan" -> Color.CYAN;
                case "yellow" -> Color.YELLOW;
                case "black" -> Color.BLACK;
                default -> Color.WHITE;
            };
            if(!"false".equals(p.get("captionPanel"))){
                paint.setColor(color==Color.BLACK?0xd9ffffff:0xb3000000);
                canvas.drawRoundRect(0,0,bw,bh,size*.23f,size*.23f,paint);
            }
            paint.setColor(color);
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(caption,bw/2f,(bh-paint.ascent()-paint.descent())/2f,paint);
            if(!image.compress(Bitmap.CompressFormat.PNG,100,output))throw new IOException("Unable to render title.");
            p.put("overlayPng",overlay.getAbsolutePath());
        }finally{image.recycle();}
    }
}
