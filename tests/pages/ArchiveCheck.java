// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.content.Context;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Same Java engine tests on desktop and Android, plus native filters on the emulator. */
public final class ArchiveCheck {
    private static final ArchiveEngine.Progress progress=(name,n,total)->{};
    private static final String PASSWORD="sample-archive";
    private static final String DOC="My photos/été.txt";
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static void remove(File dir){
        var children=dir.listFiles();
        if(children!=null)for(File f:children)remove(f);
        dir.delete();
    }
    public static String run(Context context)throws Exception{
        var dir=Files.createTempDirectory(context.getCacheDir().toPath(),"archive-check").toFile();
        try{return exercise(dir,true);}
        finally{remove(dir);}
    }
    public static void main(String[] args)throws Exception{
        System.out.println(exercise(new File(args[0]),false));
        for(int i=1;i<args.length;i++){
            File f=new File(args[i]);
            ArchiveEngine.test(f,PASSWORD,progress);
            ArchiveEngine.extract(f,new File(args[0],"independent"+i),null,PASSWORD,progress);
            System.out.println("Read external "+f.getName());
        }
    }
    private static String exercise(File root,boolean nativeFilters)throws Exception{
        File source=new File(root,"folder"),one=new File(root,"single");
        byte[] content=new byte[180051];new Random(17).nextBytes(content);
        byte[] text="Document in a subfolder".getBytes(UTF_8);
        check(new File(source,"My photos").mkdirs()&&new File(source,"Empty").mkdir()&&one.mkdir(),"Create fixtures");
        Files.write(new File(source,DOC).toPath(),text);
        Files.write(new File(source,"value.bin").toPath(),content);
        Files.write(new File(source,"empty.txt").toPath(),new byte[0]);
        Files.write(new File(one,"value.bin").toPath(),content);
        StringBuilder report=new StringBuilder("PASS: archive checks");
        List<String> failures=new ArrayList<>();
        for(String format:List.of("zip","7z","tar","tar.gz","tar.bz2","tar.xz","tar.zst","tar.lz4","gz","bz2","xz","zst","lz4")){
            boolean primary=format.equals("zip")||format.equals("7z");
            if(!nativeFilters&&!primary)continue;
            boolean single=ArchiveEngine.SINGLE.contains(format);
            for(int mode=0;mode<(primary?3:1);mode++){
                String password=mode==1?PASSWORD:"";
                File archive=new File(root,(single?"value.bin":"sample"+mode)+"."+format);
                File out=new File(root,"out-"+format+mode);
                try{
                    ArchiveEngine.compress(single?one:source,archive,format,mode==2?0:mode==1?9:5,password,progress);
                    var listing=ArchiveEngine.list(archive,password,progress);
                    check(listing.size()==(single?1:5),"Preview "+listing);
                    ArchiveEngine.test(archive,password,progress);
                    ArchiveEngine.extract(archive,out,null,password,progress);
                    check(Arrays.equals(content,Files.readAllBytes(new File(out,"value.bin").toPath())),"Large file");
                    if(!single){
                        check(Arrays.equals(text,Files.readAllBytes(new File(out,DOC).toPath())),"Nested file");
                        check(new File(out,"Empty").isDirectory()&&new File(out,"empty.txt").isFile(),"Empty entries");
                        File selected=new File(root,"selected-"+format+mode);
                        ArchiveEngine.extract(archive,selected,Set.of("My photos"),password,progress);
                        check(new File(selected,DOC).isFile()&&!new File(selected,"value.bin").exists(),"Folder extraction");
                    }
                    if(mode==1)try{
                        ArchiveEngine.test(archive,"incorrect",progress);
                        throw new AssertionError("Password not enforced");
                    }catch(IOException expected){}
                }catch(Throwable e){
                    Throwable reason=e;
                    while(reason.getCause()!=null&&reason.getCause()!=reason)reason=reason.getCause();
                    failures.add(format+" mode "+mode+" "+reason+" at "+reason.getStackTrace()[0]);
                }
            }
            report.append(' ').append(format);
        }
        if(!failures.isEmpty())throw new AssertionError("Archive check failures "+failures);
        for(String method:List.of("LZMA","Deflate","BZip2")){
            File archive=new File(root,"sample-"+method+".7z");
            ArchiveEngine.compress(one,archive,"7z",5,"",method,1024,progress);
            File out=new File(root,"out-"+method);
            ArchiveEngine.extract(archive,out,null,"",progress);
            check(Arrays.equals(content,Files.readAllBytes(new File(out,"value.bin").toPath())),method);
            report.append(' ').append(method);
        }
        if(nativeFilters){
            // libarchive 7219b01, libarchive/test/test_read_format_rar5_stored.rar.uu
            File rar=new File(root,"sample.rar"),dst=new File(root,"rar");
            Files.write(rar.toPath(),Base64.getDecoder().decode("UmFyIRoHAQAzkrXlCgEFBgAFAQGAgAA4MAZjLAIDC50ABJ0ApIMCtEOglYAAAQ5oZWxsb3dvcmxkLnR4dAoDE34Oq1tW6Q4aaGVsbG8gbGliYXJjaGl2ZSB0ZXN0IHN1aXRlIQodd1ZRAwUEAA=="));
            ArchiveEngine.extract(rar,dst,null,"",progress);
            check(new String(Files.readAllBytes(new File(dst,"helloworld.txt").toPath()),UTF_8).equals("hello libarchive test suite!\n"),"RAR5");
            // The matching test_read_format_rar5_compressed.rar.uu fixture checks decompression.
            Files.write(rar.toPath(),Base64.getDecoder().decode("UmFyIRoHAQDz4YLrCwEFBwAGAQGAgIAAicZf2iYCAwvpAgSwCaSDAs1wynyABQEIdGVzdC5iaW4KAxOLV6xb+BitHsr0ZQEnZWBUH1V2Xb+UknHJz2WWWQxw2WWTGMWSE4ZCSSThkJCSSSQk45JJIQhJJCEJJJCSSEISEs21b3t9Mw6AfR0Drj+eup/3Qf732vfdea86X+gAQAEAyCCfn49vX08vHv7uzr6uno5+Xk4+Lh4N/d3NrZ19bV1NPS0M/NzMrJyMfGxcTDwb+9vLu5uLe2tbSzsrGvrq2rqqmnpaSjoqGgn52cm5mXlpSTSyUjIR6FAfjoyKiYc6cNmoaEgoB+fHt6eHZ0c3Jxb21raWdlY2FfXVtZV1VTITf1/I/QJT6JTn+ESXRYowZ5YXajgppimUF+ZC0XadRjLDOMCoR/+glMZpCl9lUKxWVguLAZFoNy4HdeEGwA8xBIyCeZhWNAumoZbYN5uHg4Bgcg+uYROgpnYYDwNt6Hu9h1fQjfxYQI0YMecKHk0Jg2L44OY6HCIEqeGFFjtjQ/nxUIBsIQ0IhNIxnJAvJQAdd1ZRAwUEAA=="));
            ArchiveEngine.extract(rar,dst,null,"",progress);
            byte[] rarData=Files.readAllBytes(new File(dst,"test.bin").toPath());
            var crc=new java.util.zip.CRC32();crc.update(rarData);
            check(rarData.length==1200&&crc.getValue()==2093641933L,"Compressed RAR5 data");
            report.append(" RAR5 (stored and compressed)");
        }
        for(String bad:List.of("/tmp/abs","../unwanted","C:\\outside","root/../leaf","./","a\0b")){
            try{ArchiveEngine.safeName(bad);throw new AssertionError("Path accepted "+bad);}
            catch(IOException expected){}
        }
        File zip=new File(root,"invalid.zip");
        try(var stream=new ZipOutputStream(new FileOutputStream(zip))){
            stream.putNextEntry(new ZipEntry("../unwanted"));
            stream.write(content);
            stream.closeEntry();
        }
        try{
            ArchiveEngine.extract(zip,new File(root,"bad"),null,"",progress);
            throw new AssertionError("Invalid path accepted");
        }catch(IOException expected){}
        check(!new File(root,"unwanted").exists(),"Invalid path was written");
        return report.append(", folders, selective extraction, empty files, UTF-8, passwords, Store and safe paths").toString();
    }
}
