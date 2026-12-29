// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import static java.nio.charset.StandardCharsets.UTF_8;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;
import me.zhanghai.android.libarchive.Archive;
import me.zhanghai.android.libarchive.ArchiveEntry;

/** Native streaming filters and formats. Only regular file bytes are passed to the shared sink. */
final class NativeArchives {
    private NativeArchives(){}
    private static byte[] bytes(String s){return s.getBytes(UTF_8);}
    static void pack(File file,List<ArchiveEngine.Source> entries,String format,int level,ArchiveEngine.Progress p)throws IOException{
        long w=Archive.writeNew();
        try{
            Archive.setCharset(w,bytes("UTF-8"));
            if(ArchiveEngine.SINGLE.contains(format))Archive.writeSetFormatRaw(w);
            else Archive.writeSetFormatPaxRestricted(w);
            String filter=format.substring(format.lastIndexOf('.')+1);
            switch(filter){
                case "gz" -> Archive.writeAddFilterGzip(w);
                case "bz2" -> Archive.writeAddFilterBzip2(w);
                case "xz" -> Archive.writeAddFilterXz(w);
                case "zst" -> Archive.writeAddFilterZstd(w);
                case "lz4" -> Archive.writeAddFilterLz4(w);
                case "tar" -> Archive.writeAddFilterNone(w);
                default -> throw new IOException("Unknown compression format.");
            }
            if(!filter.equals("tar")){
                // Map the five XZ presets to mobile-sized dictionaries, up to 8 MiB.
                if(filter.equals("xz"))level=switch(level){case 9->6;case 7->5;case 5->3;case 3->2;default->1;};
                Archive.writeSetFilterOption(w,null,bytes("compression-level"),bytes(Integer.toString(Math.max(1,level))));
            }
            Archive.writeSetBytesInLastBlock(w,1);
            Archive.writeOpenFileName(w,bytes(file.getAbsolutePath()));
            byte[] buf=new byte[ArchiveEngine.BLOCK];
            ByteBuffer data=ByteBuffer.wrap(buf);
            for(var item:entries){
                var source=item.entry();
                long entry=ArchiveEntry.new2(w);
                try{
                    ArchiveEntry.setPathname(entry,bytes(source.name()+(source.directory()?"/":"")));
                    ArchiveEntry.setFiletype(entry,source.directory()?ArchiveEntry.AE_IFDIR:ArchiveEntry.AE_IFREG);
                    ArchiveEntry.setPerm(entry,source.directory()?0755:0644);
                    ArchiveEntry.setSize(entry,source.size());
                    ArchiveEntry.setMtime(entry,item.file().lastModified()/1000,0);
                    Archive.writeHeader(w,entry);
                    ArchiveEngine.send(item,buf,(b,start,len)->{
                        data.clear();data.position(start);data.limit(start+len);
                        Archive.writeData(w,data);
                        if(data.hasRemaining())throw new IOException("Could not write a complete archive block.");
                    },p);
                    Archive.writeFinishEntry(w);
                }finally{ArchiveEntry.free(entry);}
            }
            Archive.writeClose(w);
        }finally{Archive.writeFree(w);}
    }
    static void read(File file,String password,ArchiveEngine.Sink sink)throws IOException{
        long r=Archive.readNew();
        try{
            Archive.setCharset(r,bytes("UTF-8"));
            // Restrict to in-process decoders and exclude mtree file references.
            Archive.readSupportFilterGzip(r);Archive.readSupportFilterBzip2(r);
            Archive.readSupportFilterXz(r);Archive.readSupportFilterZstd(r);Archive.readSupportFilterLz4(r);
            Archive.readSupportFilterLzma(r);Archive.readSupportFilterLzip(r);Archive.readSupportFilterCompress(r);
            Archive.readSupportFormatTar(r);Archive.readSupportFormatZip(r);
            Archive.readSupportFormatRar(r);Archive.readSupportFormatRar5(r);
            Archive.readSupportFormatIso9660(r);Archive.readSupportFormatCab(r);
            Archive.readSupportFormatAr(r);Archive.readSupportFormatCpio(r);
            Archive.readSupportFormatLha(r);Archive.readSupportFormatXar(r);
            Archive.readSupportFormatRaw(r);
            if(!password.isEmpty())Archive.readAddPassphrase(r,bytes(password));
            Archive.readOpenFileName(r,bytes(file.getAbsolutePath()),ArchiveEngine.BLOCK);
            ByteBuffer data=ByteBuffer.wrap(sink.buffer);
            for(long e;(e=Archive.readNextHeader(r))!=0;){
                boolean raw=Archive.format(r)==Archive.FORMAT_RAW;
                if(raw&&Archive.filterCode(r,0)==Archive.FILTER_NONE)
                    throw new IOException("Unsupported or damaged archive. Check the file format.");
                boolean dir=ArchiveEntry.filetype(e)==ArchiveEntry.AE_IFDIR;
                if((!dir&&ArchiveEntry.filetype(e)!=ArchiveEntry.AE_IFREG)||ArchiveEntry.hardlink(e)!=null||ArchiveEntry.symlink(e)!=null)
                    throw new IOException("Archive links and special files are unsupported.");
                String name;
                if(raw){
                    name=file.getName();
                    int end=name.lastIndexOf('.');
                    name=end>0?name.substring(0,end):name+".out";
                }else{
                    byte[] path=ArchiveEntry.pathname(e);
                    if(path==null)throw new IOException("Could not decode an archive file name.");
                    name=new String(path,UTF_8);
                }
                long size=ArchiveEntry.sizeIsSet(e)?ArchiveEntry.size(e):-1;
                if(!sink.begin(name,size,dir)){
                    // For a raw stream there's no next item, so a preview need not decompress it.
                    if(raw)break;
                    Archive.readDataSkip(r);continue;
                }
                sink.receive(buffer->{
                    data.clear();Archive.readData(r,data);return data.position();
                },-1);
            }
            Archive.readClose(r);
        }finally{Archive.readFree(r);}
    }
}
