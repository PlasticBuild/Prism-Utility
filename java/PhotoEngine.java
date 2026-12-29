// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.content.Context;
import android.graphics.*;
import android.net.Uri;
import android.util.Size;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

/** Local still-photo conversion and composition. Call off the UI thread. */
final class PhotoEngine {
    private PhotoEngine() {}
    static final String[] FORMATS={"JPEG","PNG","WebP","WebP lossless","BMP","TIFF"};
    static final String[] LAYOUTS={"Side by side","Stack vertically","Grid"};
    private static final String[] EXT={"jpg","png","webp","webp","bmp","tiff"};
    private static final String[] MIME={"image/jpeg","image/png","image/webp","image/webp","image/bmp","image/tiff"};
    static String extension(int format){return EXT[format];}
    static String mime(int format){return MIME[format];}
    // A WebP dimension cannot exceed 16383. Limit all formats equally so
    // previews never change shape when the user switches the output format.
    private static final int MAX_EDGE=16383;
    private static void check() throws InterruptedIOException {
        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Photo operation canceled.");
    }
    private static ImageDecoder.Source source(Context c,Uri u) throws IOException {
        check();
        if(u==null||!("content".equals(u.getScheme())||"file".equals(u.getScheme())))
            throw new IOException("Choose a photo on your device.");
        return ImageDecoder.createSource(c.getContentResolver(),u);
    }

    // ImageDecoder accounts for EXIF rotation before reporting dimensions.
    // Stop after reading the header, without allocating a large source bitmap.
    private static final class Header extends RuntimeException {
        final Size size;
        Header(Size size){super(null,null,false,false);this.size=size;}
    }
    private static Size probe(Context c,Uri u) throws IOException {
        try{
            ImageDecoder.decodeBitmap(source(c,u),(d,info,src)->{throw new Header(info.getSize());}).recycle();
            throw new IOException("Cannot read image dimensions.");
        }catch(Header h){return h.size;}
    }
    private static int scaled(double n){return Math.max(1,(int)Math.round(n));}
    private static long budget(boolean single){
        // Allow for the destination, a decoded source, encoder and current UI.
        return Math.min(single?16_000_000L:12_000_000L,Runtime.getRuntime().maxMemory()/(single?16:20));
    }
    private static Bitmap read(Context c,Uri u,Rect cell,int maxEdge) throws IOException {
        return ImageDecoder.decodeBitmap(source(c,u),(d,info,src)->{
            d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
            int w=info.getSize().getWidth(),h=info.getSize().getHeight();
            int limit=maxEdge>0?Math.min(MAX_EDGE,maxEdge):MAX_EDGE;
            double fit=cell==null?Math.min((double)limit/Math.max(w,h),Math.sqrt(budget(true)/((double)w*h)))
                :Math.min((double)cell.width()/w,(double)cell.height()/h);
            if(fit<1)d.setTargetSize(Math.max(1,(int)(w*fit)),Math.max(1,(int)(h*fit)));
        });
    }
    private record Plan(int width,int height,Rect[] cells){
        boolean fits(){return Math.max(width,height)<=MAX_EDGE&&(long)width*height<=budget(false);}
    }
    private static Plan layout(Size[] sizes,int mode,int gap,double factor){
        int n=sizes.length,cols=n<=4?2:3,rows=(n+cols-1)/cols;
        int minW=Integer.MAX_VALUE,minH=Integer.MAX_VALUE;
        for(Size size:sizes){
            minW=Math.min(minW,size.getWidth());minH=Math.min(minH,size.getHeight());
        }
        int cw=scaled(minW*factor),ch=scaled(minH*factor),width=0,height=0;
        Rect[] cells=new Rect[n];
        for(int i=0;i<n;i++){
            int w=sizes[i].getWidth(),h=sizes[i].getHeight();
            int x=0,y=0;
            if(mode==0){
                w=scaled((double)w*minH/h*factor);h=ch;
                x=i==0?0:width+gap;
            }else if(mode==1){
                h=scaled((double)h*minW/w*factor);w=cw;
                y=i==0?0:height+gap;
            }else{
                double fit=Math.min((double)cw/w,(double)ch/h);
                w=scaled(w*fit);h=scaled(h*fit);
                x=(i%cols)*(cw+gap)+(cw-w)/2;
                y=(i/cols)*(ch+gap)+(ch-h)/2;
            }
            cells[i]=new Rect(x,y,x+w,y+h);
            width=Math.max(width,x+w);height=Math.max(height,y+h);
        }
        if(mode==2){
            width=cw*cols+gap*(cols-1);height=ch*rows+gap*(rows-1);
        }
        return new Plan(width,height,cells);
    }
    private static Plan plan(Size[] sizes,int mode,int gap,int maxEdge) throws IOException {
        for(Size size:sizes)if(size.getWidth()<1||size.getHeight()<1||Math.max(size.getWidth(),size.getHeight())>100_000)
            throw new IOException("The photo dimensions are out of range.");
        Plan p=layout(sizes,mode,gap,1);
        if(!p.fits()){
            // Shrink the photo areas together, keeping the requested export gap.
            double low=0,high=1;
            for(int i=0;i<24;i++){
                double mid=(low+high)/2;
                if(layout(sizes,mode,gap,mid).fits())low=mid;else high=mid;
            }
            p=layout(sizes,mode,gap,low);
            if(!p.fits())throw new IOException("Choose a smaller gap or fewer photos.");
        }
        int side=Math.max(p.width,p.height);
        if(maxEdge<=0||side<=maxEdge)return p;
        // Scale the complete export geometry, including the gap, for preview.
        double scale=(double)maxEdge/side;
        int w=scaled(p.width*scale),h=scaled(p.height*scale);
        for(Rect r:p.cells){
            int x=Math.min(w-1,(int)Math.round(r.left*scale)),y=Math.min(h-1,(int)Math.round(r.top*scale));
            r.set(x,y,Math.max(x+1,(int)Math.round(r.right*scale)),Math.max(y+1,(int)Math.round(r.bottom*scale)));
        }
        return new Plan(w,h,p.cells);
    }

    /** Pass maxEdge=0 for export. The caller owns and recycles the result. */
    static Bitmap render(Context c,List<Uri> files,int layout,int gap,int background,int maxEdge) throws IOException {
        if(files.isEmpty()||files.size()>8)throw new IOException("Choose one to eight photos.");
        if(layout<0||layout>=LAYOUTS.length||gap<0||gap>512||maxEdge<0)throw new IOException("Check the photo layout and gap.");
        Bitmap output=null;
        try{
            if(files.size()==1)return read(c,files.get(0),null,maxEdge);
            Size[] sizes=new Size[files.size()];
            for(int i=0;i<sizes.length;i++)sizes[i]=probe(c,files.get(i));
            Plan p=plan(sizes,layout,gap,maxEdge);
            output=Bitmap.createBitmap(p.width,p.height,Bitmap.Config.ARGB_8888);
            output.eraseColor(background|0xff000000);
            Canvas canvas=new Canvas(output);
            Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
            for(int i=0;i<sizes.length;i++){
                Rect dst=p.cells[i];
                Bitmap tile=read(c,files.get(i),dst,0);
                try{
                    check();
                    canvas.drawBitmap(tile,null,dst,paint);
                }finally{tile.recycle();}
            }
            output.setHasAlpha(false);
            Bitmap done=output;output=null;return done;
        }catch(OutOfMemoryError e){
            throw new IOException("Not enough memory. Try smaller photos or fewer at a time.",e);
        }catch(IllegalArgumentException|SecurityException e){
            throw new IOException("Cannot read this photo. Choose a supported image and check access.",e);
        }finally{if(output!=null)output.recycle();}
    }

    /** Save to an app-owned staging file. Publish through the common export sink only after success. */
    static void write(Bitmap bitmap,File file,int format,int quality,int background) throws IOException {
        if(format<0||format>=FORMATS.length||quality<0||quality>100)throw new IOException("Check the image format and quality.");
        check();
        Bitmap flat=null;
        try(OutputStream out=new BufferedOutputStream(new FileOutputStream(file),65536)){
            if(format==4||format==5){
                rgb(bitmap,out,format==4,background);
            }else{
                Bitmap.CompressFormat encoder=switch(format){
                    case 0 -> Bitmap.CompressFormat.JPEG;
                    case 1 -> Bitmap.CompressFormat.PNG;
                    case 2 -> Bitmap.CompressFormat.WEBP_LOSSY;
                    default -> Bitmap.CompressFormat.WEBP_LOSSLESS;
                };
                if(format==0&&bitmap.hasAlpha()){
                    flat=Bitmap.createBitmap(bitmap.getWidth(),bitmap.getHeight(),Bitmap.Config.ARGB_8888);
                    flat.eraseColor(background|0xff000000);
                    new Canvas(flat).drawBitmap(bitmap,null,new Rect(0,0,flat.getWidth(),flat.getHeight()),null);
                    flat.setHasAlpha(false);
                    bitmap=flat;
                }
                if(!bitmap.compress(encoder,format==3?75:quality,out))throw new IOException("Could not encode "+FORMATS[format]+".");
            }
            check();
        }catch(OutOfMemoryError e){
            throw new IOException("Not enough memory to encode this image.",e);
        }finally{if(flat!=null)flat.recycle();}
    }
    private static void entry(ByteBuffer b,int tag,int type,int count,int value){
        b.putShort((short)tag).putShort((short)type).putInt(count).putInt(value);
    }
    // Streaming 24-bit BMP and single-strip, uncompressed RGB TIFF.
    private static void rgb(Bitmap bitmap,OutputStream out,boolean bmp,int bg) throws IOException {
        int w=bitmap.getWidth(),h=bitmap.getHeight(),stride=bmp?(w*3+3)&~3:w*3;
        int extras=8+2+13*12+4,pixels=bmp?54:extras+6+8;
        ByteBuffer b=ByteBuffer.allocate(pixels).order(ByteOrder.LITTLE_ENDIAN);
        if(bmp){
            b.putShort((short)0x4d42).putInt(pixels+stride*h).putInt(0).putInt(pixels);
            b.putInt(40).putInt(w).putInt(h).putShort((short)1).putShort((short)24);
            b.putInt(0).putInt(stride*h).putInt(2835).putInt(2835).putInt(0).putInt(0);
        }else{
            b.putInt(0x002a4949).putInt(8).putShort((short)13);
            entry(b,256,4,1,w);entry(b,257,4,1,h);entry(b,258,3,3,extras);
            entry(b,259,3,1,1);entry(b,262,3,1,2);entry(b,273,4,1,pixels);
            entry(b,277,3,1,3);entry(b,278,4,1,h);entry(b,279,4,1,stride*h);
            entry(b,282,5,1,extras+6);entry(b,283,5,1,extras+6);
            entry(b,284,3,1,1);entry(b,296,3,1,2);
            b.putInt(0); // End of the image file directory chain.
            b.putShort((short)8).putShort((short)8).putShort((short)8).putInt(72).putInt(1);
        }
        out.write(b.array());
        int[] row=new int[w];byte[] packed=new byte[stride];
        for(int y=0;y<h;y++){
            check();bitmap.getPixels(row,0,w,0,bmp?h-1-y:y,w,1);
            int i=0;
            for(int c:row){
                int a=c>>>24,r=(c>>>16)&255,g=(c>>>8)&255,blue=c&255;
                if(a!=255){
                    r=(r*a+((bg>>>16)&255)*(255-a)+127)/255;
                    g=(g*a+((bg>>>8)&255)*(255-a)+127)/255;
                    blue=(blue*a+(bg&255)*(255-a)+127)/255;
                }
                packed[i++]=(byte)(bmp?blue:r);packed[i++]=(byte)g;packed[i++]=(byte)(bmp?r:blue);
            }
            out.write(packed);
        }
    }
}
