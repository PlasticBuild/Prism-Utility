// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.CRC32;
import static java.nio.charset.StandardCharsets.UTF_8;
import net.lingala.zip4j.ZipFile;
import net.lingala.zip4j.io.outputstream.ZipOutputStream;
import net.lingala.zip4j.model.ZipParameters;
import net.lingala.zip4j.model.enums.*;
import org.apache.commons.compress.archivers.sevenz.*;
import org.tukaani.xz.LZMA2Options;

/**
 * Operates only on private staging directories. All readers share the same name, entry,
 * expansion, selection and exclusive-creation policy. No library writes a path on our behalf.
 */
public final class ArchiveEngine {
    private ArchiveEngine(){}
    public record Entry(String name,long size,boolean directory){}
    public interface Progress { void update(String name,long done,long total)throws IOException; }
    interface Reader { int read(byte[] block)throws IOException; }
    interface Writer { void write(byte[] block,int start,int length)throws IOException; }
    record Source(File file,Entry entry){}
    static final int LIMIT=20000,BLOCK=128*1024;
    static final long RESERVE=32L<<20;
    public static final Set<String> SINGLE=Set.of("gz","bz2","xz","zst","lz4");

    public static String safeName(String name)throws IOException{
        if(name==null||name.length()>4096)throw new IOException("Missing or overly long archive path.");
        String path=name.replace('\\','/');
        if(path.startsWith("/")||path.indexOf(':')>=0)throw new IOException("An archive path is absolute or uses a reserved character.");
        List<String> parts=new ArrayList<>();
        for(String part:path.split("/")){
            if(part.isEmpty()||part.equals("."))continue;
            if(part.equals("..")||part.isBlank()||part.getBytes(UTF_8).length>255||parts.size()>=64
                    ||part.chars().anyMatch(c->c<32||c==127))
                throw new IOException("Unsafe or unsupported file name in this archive.");
            parts.add(part);
        }
        if(parts.isEmpty())throw new IOException("Missing archive entry name.");
        return String.join("/",parts);
    }
    private static void collect(File root,File folder,List<Source> files,Progress p)throws IOException{
        File[] children=folder.listFiles();
        if(children==null)throw new IOException("Could not read a source folder.");
        Arrays.sort(children,Comparator.comparing(File::getName));
        for(File child:children){
            if(files.size()>=LIMIT)throw new IOException("An archive can have up to 20,000 entries.");
            if(Files.isSymbolicLink(child.toPath())||(!child.isDirectory()&&!child.isFile()))
                throw new IOException("Choose regular files and folders only.");
            String path=safeName(root.toPath().relativize(child.toPath()).toString());
            p.update(path,0,child.isFile()?child.length():0);
            files.add(new Source(child,new Entry(path,child.isDirectory()?0:child.length(),child.isDirectory())));
            if(child.isDirectory())collect(root,child,files,p);
        }
    }
    public static void compress(File sourceDir,File output,String format,int level,String password,Progress p)throws IOException{
        compress(sourceDir,output,format,level,password,"LZMA2",0,p);
    }
    public static void compress(File sourceDir,File output,String format,int level,String password,
                                String method,int dictionaryKiB,Progress p)throws IOException{
        List<Source> items=new ArrayList<>();
        collect(sourceDir,sourceDir,items,p);
        if(items.isEmpty())throw new IOException("Select at least one file or folder.");
        if(level<0||level>9)throw new IOException("Choose a valid compression level.");
        if(SINGLE.contains(format)&&(items.size()!=1||items.get(0).entry.directory))
            throw new IOException("Choose a single file or use TAR."+format.toUpperCase(Locale.ROOT)+" for folders and multiple files.");
        if(password==null)password="";
        if(!password.isEmpty()&&!format.equals("zip")&&!format.equals("7z"))
            throw new IOException("Choose ZIP or 7z to set a password.");
        if(!output.createNewFile())throw new IOException("Choose a new archive name.");
        boolean finished=false;
        try{
            switch(format){
                case "zip" -> zip(output,items,level,password,p);
                case "7z" -> seven(output,items,level,password,method,dictionaryKiB,p);
                case "tar","tar.gz","tar.bz2","tar.xz","tar.zst","tar.lz4","gz","bz2","xz","zst","lz4" ->
                    NativeArchives.pack(output,items,format,level,p);
                default -> throw new IOException("Unsupported archive format.");
            }
            finished=true;
        }finally{if(!finished)output.delete();}
    }
    static void send(Source item,byte[] buffer,Writer writer,Progress p)throws IOException{
        Entry entry=item.entry;
        p.update(entry.name,0,entry.size);
        if(entry.directory)return;
        long total=0;
        try(InputStream in=new FileInputStream(item.file)){
            for(int n;(n=in.read(buffer))!=-1;){
                writer.write(buffer,0,n);total+=n;p.update(entry.name,total,entry.size);
            }
        }
        if(total!=entry.size)throw new IOException("A source file changed while compressing.");
    }
    private static void zip(File out,List<Source> items,int level,String password,Progress p)throws IOException{
        byte[] buffer=new byte[BLOCK];
        try(var stream=new BufferedOutputStream(new FileOutputStream(out),BLOCK);
            var zip=new ZipOutputStream(stream,password.isEmpty()?null:password.toCharArray(),UTF_8)){
            for(Source item:items){
                Entry e=item.entry;
                ZipParameters z=new ZipParameters();
                z.setFileNameInZip(e.name+(e.directory?"/":""));
                z.setEntrySize(e.size);
                z.setLastModifiedFileTime(item.file.lastModified());
                z.setCompressionLevel(CompressionLevel.values()[level]);
                z.setCompressionMethod(level==0||e.directory?CompressionMethod.STORE:CompressionMethod.DEFLATE);
                if(!password.isEmpty()&&!e.directory){
                    z.setEncryptFiles(true);z.setEncryptionMethod(EncryptionMethod.AES);
                    z.setAesKeyStrength(AesKeyStrength.KEY_STRENGTH_256);
                }
                zip.putNextEntry(z);
                send(item,buffer,zip::write,p);
                zip.closeEntry();
            }
        }
    }
    private static void seven(File out,List<Source> items,int level,String password,String method,int dictionaryKiB,Progress p)throws IOException{
        byte[] buffer=new byte[BLOCK];
        try(SevenZOutputFile zip=password.isEmpty()?new SevenZOutputFile(out):new SevenZOutputFile(out,password.toCharArray())){
            if(level==0)zip.setContentCompression(SevenZMethod.COPY);
            else if(method.equals("Deflate")||method.equals("BZip2")){
                SevenZMethod codec=method.equals("Deflate")?SevenZMethod.DEFLATE:SevenZMethod.BZIP2;
                zip.setContentMethods(List.of(new SevenZMethodConfiguration(codec,level)));
            }else{
                if(!method.equals("LZMA2")&&!method.equals("LZMA"))throw new IOException("Unsupported 7z method.");
                LZMA2Options options=new LZMA2Options(level);
                // Bound encoder memory on phones, especially when a folder holds many tiny files.
                long largest=0;
                for(Source item:items)largest=Math.max(largest,item.entry.size);
                int cap=64<<10;
                while(cap<largest&&cap<(4<<20))cap*=2;
                options.setDictSize(dictionaryKiB==0?Math.min(cap,options.getDictSize()):Math.min(dictionaryKiB,8192)*1024);
                if((long)options.getEncoderMemoryUsage()*1024>Runtime.getRuntime().maxMemory()*2/3)
                    throw new IOException("Choose a smaller dictionary for this device.");
                zip.setContentMethods(List.of(new SevenZMethodConfiguration(SevenZMethod.valueOf(method),options)));
            }
            for(Source item:items){
                zip.putArchiveEntry(zip.createArchiveEntry(item.file,item.entry.name));
                send(item,buffer,zip::write,p);
                zip.closeArchiveEntry();
            }
        }
    }

    public static List<Entry> list(File file,String password,Progress p)throws IOException{
        return scan(file,password,new Sink(null,null,p,true));
    }
    public static void extract(File file,File outDir,Set<String> selected,String password,Progress p)throws IOException{
        if(selected!=null&&selected.isEmpty())throw new IOException("Select something to extract.");
        if(!outDir.isDirectory()&&!outDir.mkdirs())throw new IOException("Could not create the temporary folder.");
        Sink sink=new Sink(outDir.getCanonicalFile(),selected,p,false);
        scan(file,password,sink);
        if(sink.matched==0)throw new IOException("The archive contains no selected entries.");
    }
    public static void test(File file,String password,Progress p)throws IOException{
        scan(file,password,new Sink(null,null,p,false));
    }
    private static List<Entry> scan(File file,String password,Sink sink)throws IOException{
        if(!file.isFile()||file.length()==0)throw new IOException("The archive is empty or unavailable.");
        if(password==null)password="";
        byte[] magic=new byte[6];
        try(DataInputStream in=new DataInputStream(new FileInputStream(file))){in.readFully(magic);}
        if(SevenZFile.matches(magic,magic.length))readSeven(file,password,sink);
        else if(magic[0]=='P'&&magic[1]=='K')readZip(file,password,sink);
        else NativeArchives.read(file,password,sink);
        return sink.entries;
    }

    static final class Sink {
        final File root;
        final Set<String> selection;
        final Progress progress;
        final boolean listing;
        final List<Entry> entries=new ArrayList<>();
        final Set<String> names=new HashSet<>();
        final byte[] buffer=new byte[BLOCK];
        final long budget;
        long used;
        int matched;
        Sink(File root,Set<String> selection,Progress progress,boolean listing){
            this.root=root;this.selection=selection;this.progress=progress;this.listing=listing;
            // Keep space for the final copy to Downloads or the selected provider.
            budget=root==null?128L<<30:Math.max(0,(root.getUsableSpace()-RESERVE)/2);
        }
        private boolean selected(String name){
            if(selection==null||selection.contains(name))return true;
            for(int i=name.lastIndexOf('/');i>0;i=name.lastIndexOf('/',i-1))
                if(selection.contains(name.substring(0,i)))return true;
            return false;
        }
        boolean begin(String name,long size,boolean directory)throws IOException{
            if(directory&&name!=null&&name.matches("(?:[.]/)*[.]?/?")&&!name.startsWith("/"))return false;
            if(entries.size()>=LIMIT)throw new IOException("Archives with more than 20,000 entries are unsupported.");
            name=safeName(name);
            if(!names.add(name.toLowerCase(Locale.ROOT)))throw new IOException("Archive has conflicting file names: "+name);
            entries.add(new Entry(name,directory?0:size,directory));
            progress.update(name,0,size);
            if(listing||!selected(name))return false;
            matched++;
            if(directory&&root!=null)directory(target(name));
            if(!directory&&size>budget-used)throw new IOException("Not enough temporary space. Select fewer files or free up storage.");
            return !directory;
        }
        private File target(String name)throws IOException{
            File dest=new File(root,name);
            if(!dest.getCanonicalFile().equals(dest)||!dest.getCanonicalPath().startsWith(root.getPath()+File.separator))
                throw new IOException("Unsafe archive destination.");
            return dest;
        }
        private void directory(File dir)throws IOException{
            if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("Conflicting file and folder names in archive.");
        }
        void receive(Reader reader,long expectedCrc)throws IOException{
            Entry e=entries.get(entries.size()-1);
            File dest=root==null?null:target(e.name);
            if(dest!=null)directory(dest.getParentFile());
            long current=0;
            CRC32 crc=expectedCrc<0?null:new CRC32();
            try(OutputStream out=dest==null?null:Files.newOutputStream(dest.toPath(),java.nio.file.StandardOpenOption.CREATE_NEW)){
                for(int n;(n=reader.read(buffer))>0;){
                    if(n>budget-used)throw new IOException("The extracted data exceeds available working space.");
                    used+=n;current+=n;
                    if(e.size>=0&&current>e.size)throw new IOException("Archive entry exceeds its declared size.");
                    if(crc!=null)crc.update(buffer,0,n);
                    if(out!=null)out.write(buffer,0,n);
                    progress.update(e.name,current,e.size);
                }
                if((e.size>=0&&current!=e.size)||(crc!=null&&crc.getValue()!=expectedCrc))
                    throw new IOException("Invalid archive data or incorrect password for "+e.name);
            }
        }
    }

    private static void readZip(File file,String password,Sink sink)throws IOException{
        try(ZipFile zip=new ZipFile(file)){
            if(!password.isEmpty())zip.setPassword(password.toCharArray());
            var headers=zip.getFileHeaders();
            if(zip.isSplitArchive())throw new IOException("Join all volumes before opening a split ZIP.");
            for(var h:headers){
                var method=h.getCompressionMethod();
                if(method==CompressionMethod.AES_INTERNAL_ONLY)method=h.getAesExtraDataRecord().getCompressionMethod();
                if(method!=CompressionMethod.DEFLATE&&method!=CompressionMethod.STORE){
                    NativeArchives.read(file,password,sink);return;
                }
            }
            for(var h:headers){
                byte[] attrs=h.getExternalFileAttributes();
                if(attrs!=null&&attrs.length==4&&(attrs[3]&0xf0)==0xa0)throw new IOException("Symbolic links are unsupported.");
                if(!sink.begin(h.getFileName(),h.getUncompressedSize(),h.isDirectory()))continue;
                if(h.isEncrypted()&&password.isEmpty())throw new IOException("Enter the ZIP password and try again.");
                try(InputStream in=zip.getInputStream(h)){
                    sink.receive(in::read,h.getAesExtraDataRecord()==null?h.getCrc():-1);
                }
            }
        }
    }
    private static void readSeven(File file,String password,Sink sink)throws IOException{
        var builder=SevenZFile.builder().setFile(file).setMaxMemoryLimitKiB(96*1024);
        if(!password.isEmpty())builder.setPassword(password.toCharArray());
        try(SevenZFile zip=builder.get()){
            if(sink.listing){
                for(var e:zip.getEntries())sink.begin(e.getName(),e.getSize(),e.isDirectory());
                return;
            }
            for(SevenZArchiveEntry e;(e=zip.getNextEntry())!=null;){
                if(e.isAntiItem()||(e.getHasWindowsAttributes()&&(e.getWindowsAttributes()>>>28)==10))
                    throw new IOException("Archive links and deletion instructions are unsupported.");
                if(sink.begin(e.getName(),e.getSize(),e.isDirectory()))
                    sink.receive(zip::read,e.getHasCrc()?e.getCrcValue():-1);
            }
        }
    }
}
