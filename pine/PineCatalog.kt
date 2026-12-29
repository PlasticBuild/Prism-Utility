// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism

import com.plasticbuild.prism.AssistantImageUtilities.Operation as ImageOp
import com.plasticbuild.prism.AssistantFileUtilities.Operation as FileOp
import com.plasticbuild.prism.AssistantLocalUtilities.Operation as TextOp
import java.util.Locale
import java.time.LocalDate
import org.json.JSONObject

internal enum class Kind { TEXT, MULTI, NUMBER, FLAG, COLOR, PICK, DIRECTION }
internal data class Setting(val key: String, val label:String, val value:String="", val type: Kind=Kind.TEXT,
                            val items:List<String> = emptyList(), val hint:String="")
internal data class Utility(val op:Enum<*>, val group:String, val label:String, val fields:List<Setting>,
                           val files:Int=0, val note:String="") {
    val image get() = op is ImageOp
    fun imagePlan(values: Map<String,String>): AssistantImageUtilities.Plan {
        val params=mutableListOf<Double>()
        val colors=mutableListOf<Int>()
        var text=""
        for (field in fields) {
            val v=values.getValue(field.key)
            when(field.type) {
                Kind.NUMBER -> params += v.trim().replace(',','.').toDoubleOrNull()
                    ?: throw IllegalArgumentException("Enter a value for "+field.label)
                Kind.DIRECTION -> params += field.items.indexOf(v).toDouble()
                Kind.COLOR -> {
                    val hex=v.trim().removePrefix("#")
                    require(hex.matches(Regex("[0-9A-Fa-f]{6}"))) { "Use a six-digit color such as #00BBAA." }
                    colors += hex.toInt(16) or 0xff000000.toInt()
                }
                else -> text=v
            }
        }
        val plan=AssistantImageUtilities.Plan(op as ImageOp,params,colors,text)
        require(AssistantImageUtilities.valid(plan)) { "Check the field limits. Sizes must be whole pixels and total at most 4 megapixels." }
        return plan
    }
    fun run(values:Map<String,String>, sources:List<PineFile>):List<PineFile> = when(op) {
        is ImageOp -> AssistantImageUtilities.execute(imagePlan(values),sources)
        is FileOp -> {
            val amount=values["amount"]?.toIntOrNull()?:0
            AssistantFileUtilities.execute(AssistantFileUtilities.Plan(op,amount,true),sources)
        }
        is TextOp -> {
            val opts=JSONObject()
            for (field in fields) {
                if (field.key=="input") continue
                val v=values.getValue(field.key)
                when (field.type) {
                    Kind.FLAG -> opts.put(field.key,v.toBoolean())
                    Kind.NUMBER -> opts.put(field.key,v.trim().replace(',','.').toDoubleOrNull()
                        ?:throw IllegalArgumentException("Check "+field.label))
                    else -> opts.put(field.key,v)
                }
            }
            val r=AssistantLocalUtilities.execute(AssistantLocalUtilities.Request(op,values["input"].orEmpty(),opts))
            require(r.success) { r.displayText }
            val result=r.output.getJSONObject("result")
            val body=if (result.has("text")) result.getString("text") else result.toString(2)
            listOf(PineFile(op.id+".txt",PineData.fromBytes(body.toByteArray(),"text/plain"),body))
        }
        else -> error("Unsupported operation")
    }
}

internal object PineCatalog {
    private fun String.pretty()=lowercase(Locale.ROOT).replace('_',' ').replaceFirstChar{it.uppercaseChar()}
        .replace("Base64","Base64").replace("Qr ","QR ").replace("Rgb ","RGB ").replace("Url ","URL ")
        .replace("Json ","JSON ").replace(" uuid"," UUID").replace("Gcd lcm","GCD and LCM")
    private fun number(key:String,label:String,value:Number)=Setting(key,label,value.toString(),Kind.NUMBER)
    private fun picker(key:String,label:String,vararg choices:String)=Setting(key,label,choices.first(),Kind.PICK,choices.toList())
    private val today get()=LocalDate.now().toString()

    private fun textTool(op:TextOp):Utility {
        val group=when(op) {
            in TextOp.TEXT_STATS..TextOp.REVERSE_TEXT,TextOp.REPLACE_TEXT,TextOp.COUNT_OCCURRENCES -> "Text"
            in TextOp.TRIM_LINES..TextOp.COMPARE_LINES -> "Lists"
            in TextOp.BASE64_ENCODE..TextOp.HASH -> "Code & data"
            in TextOp.STATISTICS..TextOp.DATE_DIFFERENCE -> "Numbers & dates"
            in TextOp.COLOR_CONVERT..TextOp.COLOR_CONTRAST -> "Colors"
            else -> "Random"
        }
        val label=when(op) {
            TextOp.TEXT_STATS -> "Word & character count"
            TextOp.TITLECASE -> "Title case"
            TextOp.SWAPCASE -> "Swap case"
            TextOp.UNIQUE_LINES -> "Remove duplicate lines"
            TextOp.DUPLICATE_LINES -> "Find duplicate lines"
            TextOp.PICK_RANDOM -> "Pick from a list"
            TextOp.RANDOM_GAUSSIAN -> "Normal distribution"
            TextOp.NUMBER_BASE -> "Base converter"
            TextOp.DATE_ADD -> "Add days to a date"
            TextOp.HASH -> "Text digest"
            TextOp.BASE64_ENCODE -> "Text to Base64"
            TextOp.BASE64_DECODE -> "Base64 to text"
            else -> op.name.pretty()
        }
        val fields=mutableListOf<Setting>()
        if (!op.name.startsWith("RANDOM_")) fields+=when(op) {
            TextOp.DATE_DIFFERENCE,TextOp.DATE_ADD -> Setting("input","Start date",today,hint="YYYY-MM-DD")
            TextOp.NUMBER_BASE -> Setting("input","Integer","255")
            TextOp.PRIME_FACTORS -> number("input","Whole number up to 1 trillion",84)
            TextOp.STATISTICS,TextOp.SORT_NUMBERS,TextOp.GCD_LCM -> Setting("input","Numbers",type=Kind.MULTI,hint="12, 15, 18")
            TextOp.JSON_FORMAT,TextOp.JSON_VALIDATE,TextOp.JSON_MINIFY -> Setting("input","JSON",type=Kind.MULTI,hint="{\"name\": \"Prism\"}")
            in TextOp.COLOR_CONVERT..TextOp.COLOR_CONTRAST -> Setting("input","Hex color","#735CE9",Kind.COLOR)
            else -> Setting("input",if (op==TextOp.COMPARE_LINES) "First list" else "Input", type=Kind.MULTI,
                hint=if (group=="Lists" || op==TextOp.PICK_RANDOM) "One item per line" else "Enter or paste text")
        }
        for (key in op.options) fields+=when(key) {
            "descending","caseSensitive" -> Setting(key,if(key=="descending")"Descending order" else "Case sensitive","false",Kind.FLAG)
            "algorithm" -> picker(key,"Algorithm","SHA-256","SHA-512","SHA-1","MD5")
            "other" -> if (op==TextOp.COMPARE_LINES) Setting(key,"Second list",type=Kind.MULTI) else Setting(key,"Second hex color","#FFFFFF",Kind.COLOR)
            "separator" -> Setting(key,"Separator",if(op==TextOp.JOIN_LINES)", " else ",")
            "end" -> Setting(key,"End date",LocalDate.now().plusDays(7).toString(),hint="YYYY-MM-DD")
            "alphabet" -> Setting(key,"Characters","ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789")
            "prefix","suffix","replacement","find" -> Setting(key,key.pretty())
            else -> number(key,when(key){"from"->"From base (2–36)";"to"->"To base (2–36)";"deviation"->"Standard deviation";"amount"->"Amount (%)";else->key.pretty()},
                when(key){"days"->7;"from"->10;"to"->16;"amount"->50;"max"->100;"mean"->0;"length"->20;else->1})
        }
        return Utility(op,group,label,fields)
    }

    private fun imageTool(op:ImageOp):Utility {
        val generated=op in setOf(ImageOp.GRADIENT,ImageOp.RADIAL_GRADIENT,ImageOp.RANDOM_BITMAP,ImageOp.QR_CODE)
        val group=when (op) {
            in ImageOp.ROTATE..ImageOp.CROP,ImageOp.SPLIT,ImageOp.OVERLAY,ImageOp.MERGE,ImageOp.BLURRED_FRAME,
            ImageOp.CENSOR,ImageOp.ROUND_CORNERS,ImageOp.REMOVE_COLOR -> "Image editing"
            in ImageOp.PALETTE..ImageOp.PICK_COLOR, ImageOp.RGB_CHANNELS -> "Image analysis"
            else -> if (generated) "Generators" else "Image effects"
        }
        val label=when(op) {
            ImageOp.MERGE -> "Merge images"
            ImageOp.SPLIT -> "Split into tiles"
            ImageOp.CENSOR -> "Pixelate an area"
            ImageOp.REMOVE_COLOR -> "Remove a color"
            ImageOp.CHANNELS -> "Adjust RGB"
            ImageOp.RGB_CHANNELS -> "Separate RGB channels"
            ImageOp.EDGES -> "Edge detection"
            ImageOp.HSL -> "Adjust HSL"
            ImageOp.PALETTE -> "Extract palette"
            ImageOp.PRESET -> "Photo presets"
            ImageOp.QR_CODE -> "QR code"
            ImageOp.BRIGHTNESS_CONTRAST -> "Brightness & contrast"
            ImageOp.GRADIENT -> "Linear gradient"
            ImageOp.PICK_COLOR -> "Sample a pixel"
            else -> op.name.pretty()
        }
        val fields=mutableListOf<Setting>()
        fun n(label:String,v:Number) { fields+=number("n"+fields.size,label,v) }
        fun color(label:String,hex:String) { fields+=Setting("color"+fields.size,label,hex,Kind.COLOR) }
        fun size(w:Int=1024,h:Int=1024) {n("Width (px)",w);n("Height (px)",h)}
        fun point(){n("Left, X (px)",0);n("Top, Y (px)",0)}
        when (op) {
            ImageOp.ROTATE,ImageOp.HUE -> n("Degrees (−360 to 360)",90)
            ImageOp.FLIP,ImageOp.MERGE -> fields+=Setting("axis","Direction","Horizontal",Kind.DIRECTION,listOf("Horizontal","Vertical"))
            ImageOp.RESIZE,ImageOp.BLURRED_FRAME -> size()
            ImageOp.GRADIENT, ImageOp.RADIAL_GRADIENT -> {size();color("First color","#5330B3");color("Second color","#66E4CC")}
            ImageOp.RANDOM_BITMAP -> { size(512,512);n("Images (1–6)",1) }
            ImageOp.CROP,ImageOp.EQUALIZE_AREA,ImageOp.CENSOR -> {point();size(128,128);if (op==ImageOp.CENSOR)n("Block size (2–128)",16)}
            ImageOp.BRIGHTNESS,ImageOp.CONTRAST,ImageOp.SATURATION,ImageOp.VIBRANCE -> n("Adjustment (−100 to 100)",15)
            ImageOp.EXPOSURE -> n("Stops (−5 to 5)",0.5)
            ImageOp.GAMMA -> n("Gamma (0.1–10)",1.5)
            ImageOp.CHANNELS -> {n("Red (0–200%)",110);n("Green (0–200%)",100);n("Blue (0–200%)",95)}
            ImageOp.BRIGHTNESS_CONTRAST -> {n("Brightness (−100 to 100)",10);n("Contrast (−100 to 100)",12)}
            ImageOp.HSL -> {n("Hue (−360 to 360)",15);n("Saturation (−100 to 100)",10);n("Lightness (−100 to 100)",0)}
            ImageOp.QR_CODE -> {n("Size (128–2048 px)",512);fields+=Setting("text","QR content",type=Kind.MULTI,hint="Text or URL")}
            ImageOp.PRESET -> fields+=picker("text","Photo preset","vintage","clarity","noir","vivid","soft")
            ImageOp.COLORIZE -> {color("Color","#6240CF");n("Amount (%)",40)}
            ImageOp.DUOTONE -> {color("Shadows","#201543");color("Highlights","#FAC381")}
            ImageOp.THRESHOLD,ImageOp.SOLARIZE -> n("Threshold (0–255)",128)
            ImageOp.POSTERIZE -> n("Levels (2–32)",5)
            ImageOp.CLIP -> n("Clipping (0–49%)",5)
            ImageOp.NOISE,ImageOp.VIGNETTE,ImageOp.GLOW -> n("Strength (%)",30)
            ImageOp.OVERLAY -> n("Overlay opacity (%)",50)
            ImageOp.REMOVE_COLOR -> {color("Color","#FFFFFF");n("Tolerance (%)",10)}
            ImageOp.BLUR -> n("Radius (1–20)",3)
            ImageOp.PIXELATE -> n("Block size (2–128)",16)
            ImageOp.ROUND_CORNERS -> n("Radius (1–2048)",32)
            ImageOp.PICK_COLOR -> point()
            ImageOp.SPLIT -> {n("Columns",2);n("Rows",2)}
            else -> Unit
        }
        val note=when(op){
            ImageOp.MERGE -> "Select 2–6 images totaling up to 4 megapixels. Arrange them in output order."
            ImageOp.OVERLAY -> "Choose a background first, then a smaller image to center over it."
            ImageOp.SPLIT -> "Select one image and create up to six tiles."
            ImageOp.RGB_CHANNELS -> "Extract red, green and blue as separate grayscale images."
            ImageOp.QR_CODE -> "Enter up to 2,000 UTF-8 bytes."
            else -> if (generated) "Up to 4 megapixels and 4,096 pixels per side." else "Static images up to 12 MiB each and 24 MiB total."
        }
        return Utility(op,group,label,fields,when{generated->0;op==ImageOp.SPLIT->1; op==ImageOp.OVERLAY || op==ImageOp.RGB_CHANNELS->2;else->6},note)
    }

    private fun fileTool(op:FileOp):Utility {
        val options=when(op){
            FileOp.SPLIT_PARTS -> listOf(number("amount","Number of parts (2–6)",2))
            FileOp.SPLIT_BYTES -> listOf(number("amount","Maximum bytes per part",1024*1024))
            FileOp.RANDOM_BINARY -> listOf(number("amount","Bytes (1–1,048,576)",1024))
            else -> emptyList()
        }
        val title=when(op){
            FileOp.SPLIT_PARTS -> "Split by part count"
            FileOp.SPLIT_BYTES -> "Split by byte size"
            FileOp.JOIN -> "Join binary files"
            FileOp.BASE64_ENCODE -> "File to Base64"
            FileOp.BASE64_DECODE -> "Base64 file to bytes"
            FileOp.RANDOM_BINARY -> "Random binary file"
        }
        return Utility(op,"Files",title,options,when(op){FileOp.JOIN->6;FileOp.RANDOM_BINARY->0;else->1},when(op){
            FileOp.JOIN -> "Concatenate raw bytes in the order shown. The combined file can be up to 12 MiB."
            FileOp.SPLIT_BYTES,FileOp.SPLIT_PARTS -> "Create 2–6 raw parts from a file up to 12 MiB. Rejoin in order to restore the original."
            FileOp.BASE64_ENCODE -> "Choose a file up to 9 MiB."
            FileOp.BASE64_DECODE -> "Choose a padded Base64 text file up to 12 MiB."
            else->"Generate random data on this device."
        })
    }
    val tools = ImageOp.entries.map(::imageTool)+FileOp.entries.map(::fileTool)+TextOp.entries.map(::textTool)
}
