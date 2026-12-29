// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.net.Uri;
import java.util.Locale;

/** Stable shortcuts for Files, search, Home and a single selected document. */
enum ArchiveTools {
    PACK("archive-pack", "Compress files", 35, 0xff934b06,
            "create archive pack folder zip winzip 7zip 7z tar gzip gz xz lz4 zst zstd bz2 bzip2 password",
            new ToolHelp.Info("Pack files or a folder into a ZIP, 7z or TAR archive. Choose how much to compress and optionally protect ZIP or 7z with a password.","Files","Archive",12,35)),
    EXTRACT("archive-extract", "Extract files", 36, 0xff006c69,
            "open archive unpack unzip unrar zip winzip 7zip 7z rar tar gzip gz xz lz4 zst zstd bz2 bzip2 iso cab",
            new ToolHelp.Info("Look inside an archive, then extract everything or select individual files and folders. The original stays intact.","Archive","Files",35,36));

    final String id,title,keywords;
    final int icon,color;
    final ToolHelp.Info help;
    ArchiveTools(String id,String title,int icon,int color,String keywords,ToolHelp.Info help){
        this.id=id;this.title=title;this.icon=icon;this.color=color;this.keywords=keywords;this.help=help;
    }
    void open(Main a,Uri input){a.startActivity(ArchiveActivity.intent(a,this==EXTRACT,input));}
    static String search(String id){
        for(ArchiveTools tool:values())if(tool.id.equals(id))return " "+tool.keywords;
        return "";
    }
    static boolean accepts(String name,String mime){
        String ext=name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
        return switch(ext){
            case "7z","zip","zipx","rar","tar","tgz","gz","gzip","tbz","tbz2","bz2","bz","bzip2","txz","xz",
                    "tzst","zst","zstd","lz4","tlz4","jar","war","apk","xapk","apks","cbz","cbr","cb7","epub",
                    "iso","cab","cpio","ar","deb","lha","lzh","z","lzma","lz","xar" -> true;
            default -> mime.toLowerCase(Locale.ROOT).matches("application/(x-)?(zip(-compressed)?|7z-compressed|rar(-compressed)?|vnd.rar|tar|gzip|bzip2|xz|lz4|zstd|x-iso9660-image)");
        };
    }
}
