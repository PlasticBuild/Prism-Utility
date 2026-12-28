// SPDX-License-Identifier: GPL-3.0-only
// Run with Kotlin stdlib, Gson, ZXing and org.json on the desktop, plus the Android API stub jar.
// Exercises all text and file operations plus image settings. Image rendering requires Android.
package com.plasticbuild.prism

import com.plasticbuild.prism.AssistantFileUtilities.Operation as FileOp
import com.plasticbuild.prism.AssistantLocalUtilities.Operation as TextOp

fun main(){
    val list=PineCatalog.tools
    check(list.map{it.op}.toSet().size==112)
    check(list.all {it.label.isNotBlank()})
    for(tool in list) {
        val v=tool.fields.associate {it.key to it.value}.toMutableMap()
        when(val op=tool.op) {
            is FileOp -> {
                val source=when(op){
                    FileOp.JOIN -> listOf("Test","data")
                    FileOp.BASE64_DECODE -> listOf("VGVzdA==")
                    FileOp.RANDOM_BINARY -> emptyList()
                    else -> listOf("Test")
                }
                if(op==FileOp.SPLIT_BYTES) v["amount"]="2"
                val files=tool.run(v,source.map{PineFile("file",PineData.fromBytes(it.toByteArray(),"application/octet-stream"))})
                val result=files.joinToString(""){it.document.bytes.decodeToString()}
                when (op) {
                    FileOp.RANDOM_BINARY -> check(files.single().bytes==1024)
                    FileOp.JOIN -> check(result=="Testdata")
                    FileOp.BASE64_ENCODE -> check(result=="VGVzdA==")
                    FileOp.SPLIT_BYTES,FileOp.SPLIT_PARTS -> check(result=="Test" && files.size==2)
                    FileOp.BASE64_DECODE -> check(result=="Test")
                }
            }
            is TextOp -> {
                if(v["input"]=="") v["input"]=when(op) {
                    TextOp.BASE64_DECODE -> "VGVzdA=="
                    TextOp.JSON_FORMAT,TextOp.JSON_MINIFY, TextOp.JSON_VALIDATE -> "{\"name\":\"Prism\"}"
                    TextOp.SORT_NUMBERS,TextOp.STATISTICS,TextOp.GCD_LCM,TextOp.NUMERIC_SORT_LINES -> "2\n3\n1"
                    else -> "Example\nData2\nData10\nExample"
                }
                if("other" in v && v["other"]=="") v["other"]="Example"
                if("find" in v) v["find"]="Example"
                val result=tool.run(v, emptyList()).single()
                check(result.text!=null) {tool.label}
                if(op==TextOp.BASE64_DECODE)check(result.text=="Test")
                if(op==TextOp.NUMERIC_SORT_LINES)check(result.text=="1\n2\n3")
            }
            else -> {
                if (v["text"]=="") v["text"]="Prism"
                check(AssistantImageUtilities.valid(tool.imagePlan(v))) {tool.label}
            }
        }
    }
    println("All "+list.size+" entries passed. 53 text operations and six binary operations ran, 53 image plans validated.")
}
