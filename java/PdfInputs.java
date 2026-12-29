// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Primary document inputs only. Certificate, watermark and attachment pickers
 *  are secondary actions inside their respective tools. */
final class PdfInputs {
    private PdfInputs() {}
    private static final Map<String,String> TYPES=new HashMap<>();
    private static final Map<String,String> SUFFIXES=new HashMap<>();
    private static final Map<String,Set<String>> INPUTS=new HashMap<>();
    private static final Map<String,String> NODES=new HashMap<>();
    private static final String IMAGES="jpg jpeg png bmp gif tif tiff webp heic heif svg psd jp2 jpx jxr pnm pgm pbm ppm pam";

    private static void type(String extensions,String mimes) {
        String[] keys=extensions.split(" "),types=mimes.split(" ");
        for(String k:keys)TYPES.put(k,types[0]);
        for(String m:types)SUFFIXES.put(m,keys[0]);
    }
    private static void input(String path,String extensions,String node) {
        INPUTS.put(path+".html",Set.of(extensions.split(" ")));
        if(node!=null)for(String k:extensions.split(" "))NODES.put(k,node);
    }
    static {
        type("pdf","application/pdf application/x-pdf");
        type("jpg jpeg","image/jpeg image/jpg image/pjpeg");
        type("jp2","image/jp2"); type("jpx","image/jpx"); type("jxr","image/jxr image/vnd.ms-photo");
        type("heic","image/heic"); type("heif","image/heif");
        type("png","image/png"); type("gif","image/gif"); type("webp","image/webp");
        type("svg","image/svg+xml"); type("bmp","image/bmp image/x-ms-bmp");
        type("tif tiff","image/tiff"); type("psd","image/vnd.adobe.photoshop image/x-photoshop");
        type("pnm","image/x-portable-anymap"); type("pgm","image/x-portable-graymap");
        type("ppm","image/x-portable-pixmap"); type("pbm","image/x-portable-bitmap");
        type("pam","image/x-portable-arbitrarymap");
        type("txt","text/plain"); type("md markdown","text/markdown text/x-markdown");
        type("csv","text/csv application/csv"); type("xml","application/xml text/xml");
        type("json","application/json text/json"); type("rtf","application/rtf text/rtf");
        type("eml","message/rfc822"); type("msg","application/vnd.ms-outlook");
        type("epub","application/epub+zip"); type("mobi","application/x-mobipocket-ebook");
        type("fb2","application/x-fictionbook+xml");
        type("cbz","application/vnd.comicbook+zip application/x-cbz");
        type("cbr","application/vnd.comicbook-rar application/x-cbr");
        type("xps","application/vnd.ms-xpsdocument"); type("oxps","application/oxps");
        type("doc","application/msword"); type("xls","application/vnd.ms-excel");
        type("ppt","application/vnd.ms-powerpoint");
        type("docx","application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        type("xlsx","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        type("pptx","application/vnd.openxmlformats-officedocument.presentationml.presentation");
        type("ods","application/vnd.oasis.opendocument.spreadsheet");
        type("odt","application/vnd.oasis.opendocument.text");
        type("odp","application/vnd.oasis.opendocument.presentation");
        type("odg","application/vnd.oasis.opendocument.graphics");
        type("pages","application/vnd.apple.pages application/x-iwork-pages-sffpages");
        type("pub","application/x-mspublisher application/vnd.ms-publisher");
        type("wpd","application/vnd.wordperfect application/wordperfect");
        type("wps","application/vnd.ms-works application/x-msworks");
        type("vsd","application/vnd.visio application/x-visio");
        type("vsdx","application/vnd.ms-visio.drawing application/vnd.ms-visio.drawing.main+xml");

        for(String[] row:PdfCatalog.TOOLS){
            String path=row[2];
            if(!path.endsWith("-to-pdf.html")&&!path.equals("timestamp-pdf.html")
                    &&!path.equals("wasm-settings.html"))INPUTS.put(path,Set.of("pdf"));
        }
        NODES.put("pdf","PDFInputNode");
        input("pdf-multi-tool","pdf "+IMAGES,null);
        input("image-to-pdf",IMAGES,"ImageInputNode");
        input("jpg-to-pdf","jpg jpeg jp2 jpx",null);
        input("heic-to-pdf","heic heif",null);
        input("tiff-to-pdf","tiff tif",null);
        for(String k:new String[]{"bmp","png","psd","webp","odt","odp","ods","rtf"})
            input(k+"-to-pdf",k,null);
        input("word-to-pdf","doc docx odt rtf","WordToPdfNode");
        input("excel-to-pdf","xls xlsx csv ods","ExcelToPdfNode");
        input("powerpoint-to-pdf","ppt pptx odp","PowerPointToPdfNode");
        input("csv-to-pdf","csv",null);
        input("txt-to-pdf","txt","TextToPdfNode");
        input("svg-to-pdf","svg","SvgToPdfNode");
        input("email-to-pdf","eml msg","EmailToPdfNode");
        input("markdown-to-pdf","md markdown","MarkdownToPdfNode");
        input("cbz-to-pdf","cbz cbr","CbzToPdfNode");
        input("vsd-to-pdf","vsd vsdx","VsdToPdfNode");
        input("xps-to-pdf","xps oxps","XpsToPdfNode");
        for(String k:new String[]{"epub","fb2","json","mobi","odg","pages","pub","wpd","wps","xml"})
            input(k+"-to-pdf",k,Character.toUpperCase(k.charAt(0))+k.substring(1)+"ToPdfNode");
        INPUTS.put("pdf-workflow.html",Set.copyOf(NODES.keySet()));
    }

    private static String suffix(String name,String mime) {
        String n=name==null?"":name.trim().toLowerCase(Locale.ROOT);
        int dot=n.lastIndexOf('.');
        String ext=dot<0?"":n.substring(dot+1);
        if(TYPES.containsKey(ext))return ext;
        String type=mime==null?"":mime.split(";",2)[0].trim().toLowerCase(Locale.ROOT);
        return SUFFIXES.getOrDefault(type,"");
    }
    static boolean accepts(String path,String name,String mime) {
        Set<String> allowed=INPUTS.get(path);
        return allowed!=null&&allowed.contains(suffix(name,mime));
    }
    static String inputName(String name,String mime) {
        String n=name==null?"":name.trim().replaceAll("[\\p{Cc}\\p{Cf}/\\\\<>]","_");
        if(n.isEmpty())n="Document";
        String ext=suffix(n,mime);
        return n.toLowerCase(Locale.ROOT).endsWith("."+ext)?n:n+"."+ext;
    }
    static String inputType(String name,String mime) {return TYPES.get(suffix(name,mime));}
    static String node(String name,String mime) {return NODES.get(suffix(name,mime));}
}
