// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism

import com.plasticbuild.prism.AssistantFileUtilities.Operation as FileOp
import com.plasticbuild.prism.AssistantLocalUtilities.Operation as TextOp
import java.util.Locale

/** Only offer editors that can consume a file. Content checks stay in the editor. */
internal object PineInputs {
    const val MAX_TEXT_BYTES = 4 * AssistantLocalUtilities.MAX_INPUT
    private val bitmapExt = setOf("jpg","jpeg","jpe","jfif","png","gif","webp","avif","heic","heif","bmp","ico","wbmp","dng")
    private val bitmapTypes = setOf("image/jpeg","image/jpg","image/png","image/gif","image/webp","image/avif","image/heif","image/heic",
        "image/bmp","image/x-ms-bmp","image/x-icon","image/vnd.microsoft.icon","image/vnd.wap.wbmp","image/x-adobe-dng")
    private val textExt = setOf("txt","text","md","markdown","csv","tsv","json","geojson","jsonl","xml","svg","html","htm",
        "ini","conf","log","yml","yaml","toml","css","js","mjs","ts","kt","java","c","cpp","h","py","rs","sh","sql","srt",
        "vtt","properties","b64","base64")
    private val textTypes = setOf("application/xml","image/svg+xml","application/yaml","application/javascript","application/x-yaml",
        "application/x-subrip","application/sql","application/base64")

    @JvmStatic
    @JvmOverloads
    fun accepts(tool:Utility,name:String,mime:String,size:Long = -1):Boolean {
        if(size > MAX_PINE_FILE)return false
        val ext=name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val type=mime.substringBefore(';').trim().lowercase(Locale.ROOT)
        val generic=type.isEmpty() || type=="*/*" || type=="application/octet-stream"
        if(tool.image)return tool.files>0 && size!=0L &&
            (type in bitmapTypes || (generic || type=="image/*") && ext in bitmapExt)

        val json=ext=="json" || ext=="geojson" || type=="application/json" || type.endsWith("+json")
        val plain=ext=="txt" || ext=="text" || type=="text/plain" && ext !in textExt
        val base64=plain || ext=="b64" || ext=="base64" || type=="application/base64"
        if(tool.op is FileOp)return when(tool.op) {
            FileOp.RANDOM_BINARY -> false
            FileOp.BASE64_ENCODE -> size<=9L*1024*1024
            FileOp.BASE64_DECODE -> base64
            FileOp.SPLIT_BYTES, FileOp.SPLIT_PARTS -> size<0 || size>=2
            FileOp.JOIN -> true
        }
        // Single-value fields and generators have no Load text action.
        if(size>MAX_TEXT_BYTES || tool.fields.none{it.key=="input" && it.type==Kind.MULTI})return false
        // A transport stream and TypeScript source can both have a .ts suffix.
        if(type.startsWith("video/") || type.startsWith("audio/"))return false
        if(!json && !type.startsWith("text/") && type !in textTypes && !type.endsWith("+xml") && ext !in textExt)return false
        return when(tool.op) {
            TextOp.JSON_FORMAT, TextOp.JSON_MINIFY, TextOp.JSON_VALIDATE -> json || plain
            TextOp.BASE64_DECODE -> base64
            TextOp.STATISTICS, TextOp.SORT_NUMBERS, TextOp.NUMERIC_SORT_LINES, TextOp.GCD_LCM ->
                plain || ext=="csv" || ext=="tsv" || type=="text/csv" || type=="text/tab-separated-values"
            else -> true
        }
    }
}
