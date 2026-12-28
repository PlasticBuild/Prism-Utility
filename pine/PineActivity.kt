// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism

import android.app.Activity
import android.app.AlertDialog
import android.content.*
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.*
import android.view.*
import android.view.inputmethod.InputMethodManager
import android.widget.*
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Typed local utility forms. Nothing is written to shared storage until Save is pressed. */
@Suppress("DEPRECATION")
class PineActivity : Activity() {
    private val bg by lazy { intent.getIntExtra("bg",0xff1c1c20.toInt()) }
    private val panel by lazy { intent.getIntExtra("panel",0xff2b2b30.toInt()) }
    private val soft by lazy { intent.getIntExtra("soft",0xff393841.toInt()) }
    private val ink by lazy { intent.getIntExtra("ink",0xfff4f3f8.toInt()) }
    private val muted by lazy { intent.getIntExtra("muted",0xffb7b6c2.toInt()) }
    private val accent by lazy { intent.getIntExtra("accent",0xffc2b5ff.toInt()) }
    private val onAccent get() = if (Color.luminance(accent) > .42) 0xff20154b.toInt() else Color.WHITE
    private val worker=Executors.newSingleThreadExecutor()
    private var job: Future<*>?=null
    private var generation=0
    private var selected:Utility?=null
    private var query=""
    private var group="All"
    private var lastY=0
    private val uris=mutableListOf<Uri>()
    private val readFields=mutableMapOf<String,()->String>()
    private val edits=mutableMapOf<String,EditText>()
    private val outputs=mutableListOf<PineFile>()
    private val saved=mutableMapOf<Int,Uri>()
    private lateinit var root:LinearLayout
    private lateinit var body:LinearLayout
    private lateinit var files:LinearLayout
    private lateinit var results:LinearLayout
    private lateinit var scroll:ScrollView
    private lateinit var submit:TextView
    private var reduce:CheckBox?=null
    private fun dp(n:Int)=(n*resources.displayMetrics.density).roundToInt()
    private fun LinearLayout.gap(n:Int) { addView(Space(this@PineActivity),dp(n),dp(n)) }
    private fun LinearLayout.grow(v:View,height:Int=-2) {addView(v,LinearLayout.LayoutParams(0,height,1f))}
    private fun View.pad(x:Int,y:Int) {setPadding(dp(x),dp(y),dp(x),dp(y))}
    private fun row()=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    private fun col()=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL}
    private fun round(color:Int,r:Int=18)=GradientDrawable().apply {setColor(color);cornerRadius=dp(r).toFloat()}
    private fun label(s:String,size:Int=15,color:Int=ink,bold:Boolean=false)=TextView(this).apply {
        text=s; setTextColor(color);textSize=size.toFloat();includeFontPadding=false
        typeface=Typeface.create(Typeface.SANS_SERIF,if(bold)700 else 400,false)
    }
    private fun View.tap(action:()->Unit) {
        isFocusable=true;foreground=RippleDrawable(ColorStateList.valueOf(0x30978fff),null,round(Color.WHITE))
        setOnClickListener{action()}
    }
    private fun button(s:String,main:Boolean=false,action:()->Unit)=label(s,15,if(main)onAccent else accent,true).apply {
        gravity=Gravity.CENTER;minHeight=dp(46); pad(15,10); background=round(if(main)accent else soft,25); tap(action)
    }
    private fun box(text:String="",placeholder:String="",multi:Boolean=false)=EditText(this).apply {
        setTextColor(ink);setHintTextColor(muted);textSize=16f
        inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or if(multi) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0
        if (multi) {minLines=4;maxLines=10;gravity=Gravity.TOP or Gravity.START} else setSingleLine()
        hint=placeholder;setText(text);background=round(panel,16);pad(15,13); minHeight=dp(48)
        isSaveEnabled=false;setSelectAllOnFocus(!multi)
        importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        imeOptions=imeOptions or android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
    }
    private fun notice(s:String)=Toast.makeText(this,s,Toast.LENGTH_LONG).show()
    private fun hideKeys() {getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(root.windowToken,0)}
    override fun onCreate(saved:Bundle?) {
        super.onCreate(saved)
        window.setDecorFitsSystemWindows(false)
        val light=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if(Color.luminance(bg)>.5f)light else 0,light)
        root=col().apply{
            setBackgroundColor(bg)
            setOnApplyWindowInsetsListener { v,i->
                val safe=i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                v.setPadding(safe.left,safe.top,safe.right,safe.bottom);i
            }
        }
        setContentView(root); home()
        saved?.getInt("screen",-1)?.let { PineCatalog.tools.getOrNull(it)?.let(::editor) }
    }
    override fun onSaveInstanceState(state:Bundle) {
        super.onSaveInstanceState(state)
        selected?.let{state.putInt("screen",PineCatalog.tools.indexOf(it))}
    }
    override fun onConfigurationChanged(c:Configuration){
        super.onConfigurationChanged(c)
        if(selected==null){lastY=scroll.scrollY;home()}
    }
    override fun onBackPressed() {
        if(selected==null) finish() else {
            hideKeys();generation++;job?.cancel(true);job=null
            clearOutputs();uris.clear();readFields.clear();edits.clear();home()
        }
    }
    override fun onDestroy(){
        generation++;job?.cancel(true);worker.shutdownNow();clearOutputs();super.onDestroy()
    }
    private fun header(title:String) {
        root.removeAllViews()
        val bar=row().apply{
            pad(16,10)
            addView(button("‹"){onBackPressed()}.apply{textSize=28f;pad(11,0);contentDescription="Back"},dp(46),dp(46))
            gap(14);grow(label(title,24,ink,true))
        }
        root.addView(bar)
    }
    private fun scroller(){
        body=col().apply{pad(16,10)}
        scroll=ScrollView(this).apply{addView(body,-1,-2)}
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
    }
    private val groupLabels=listOf("Image editing","Image effects","Image analysis","Generators","Files","Text","Lists","Code & data","Numbers & dates","Colors","Random")
    private val tones=intArrayOf(0xff007e79.toInt(),0xff7442c6.toInt(),0xff3362bf.toInt(),0xffac286a.toInt(),0xffad6400.toInt(),0xff2f60be.toInt(),0xff267b51.toInt(),0xff2d748a.toInt(),0xff7656ac.toInt(),0xffad296b.toInt(),0xff3e6eae.toInt())
    private fun home() {
        selected=null;header("Pine Tools")
        val search=box(query,"Search "+PineCatalog.tools.size+" tools")
        root.addView(search,LinearLayout.LayoutParams(-1,-2).apply{setMargins(dp(16),0,dp(16),dp(10))})
        val tabs=row().apply{pad(16,0)}
        val strip=HorizontalScrollView(this).apply{isHorizontalScrollBarEnabled=false;addView(tabs)}
        root.addView(strip,-1,-2)
        scroller()
        val types=listOf("All")+groupLabels
        fun updateTabs(){
            for(i in types.indices) {
                val chip=tabs.getChildAt(i*2) as TextView
                chip.background=round(if(group==types[i])accent else panel,22)
                chip.setTextColor(if(group==types[i])onAccent else muted)
                chip.isSelected=group==types[i]
            }
        }
        fun draw(){
            body.removeAllViews()
            val list=PineCatalog.tools.filter {
                (group=="All" || it.group==group) &&
                    (it.label+" "+it.op.name.replace('_',' ')+" "+it.group).contains(query.trim(),true)
            }
            if(list.isEmpty()) body.addView(label("No matching tools. Try another category.",15,muted).apply {pad(4,18)})
            val columns=((windowManager.currentWindowMetrics.bounds.width()-dp(24))/dp(168)).coerceIn(1,5)
            for((ix,g) in groupLabels.withIndex()){
                val items=list.filter{it.group==g}
                if(items.isEmpty())continue
                body.addView(label(g,20,ink,true).apply{pad(4,14)})
                for(chunk in items.chunked(columns)) {
                    val line=row()
                    for(i in 0 until columns) {
                        if(i>0)line.gap(9)
                        val tool=chunk.getOrNull(i)
                        if(tool==null){line.grow(Space(this));continue}
                        val tile=row().apply{
                            background=round(panel);pad(12,15);minimumHeight=dp(70)
                            addView(View(this@PineActivity).apply{background=round(tones[ix],4)},dp(5),dp(24))
                            gap(10);grow(label(tool.label,15,ink,true))
                            tap{lastY=scroll.scrollY;hideKeys();editor(tool)}
                        }
                        line.grow(tile)
                    }
                    body.addView(line);body.gap(9)
                }
            }
            body.gap(22)
        }
        for(type in types){
            tabs.addView(button(type){group=type;updateTabs();draw();scroll.scrollTo(0,0)}.apply{textSize=14f;minHeight=dp(40);pad(14,10)})
            tabs.gap(7)
        }
        updateTabs();draw()
        search.addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){}
            override fun afterTextChanged(s:Editable?) {query=s.toString();draw();scroll.scrollTo(0,0)}
        })
        scroll.post{
            scroll.scrollTo(0,lastY)
            val ix=types.indexOf(group)
            if (ix>0)strip.scrollTo(tabs.getChildAt(ix*2).left-dp(24),0)
        }
    }
    private fun editor(tool:Utility){
        selected=tool;readFields.clear();edits.clear();reduce=null
        header(tool.label);scroller()
        if(tool.note.isNotBlank()){body.addView(label(tool.note,14,muted));body.gap(12)}
        files=col()
        if(tool.files>0){
            body.addView(button(if(tool.image)"Choose images" else if(tool.files>1)"Choose files" else "Choose file"){pick(tool)})
            body.addView(files)
            if(tool.image) {
                reduce=CheckBox(this).apply{
                    text="Fit large photos to 4 MP before editing";setTextColor(ink);textSize=14f
                    isChecked=true;buttonTintList=ColorStateList.valueOf(accent)
                }
                body.addView(reduce)
            }
            body.gap(8)
        }
        for(field in tool.fields) addField(field)
        submit=button(if(tool.files==0)"Run tool" else "Process selection",true){
            if(job?.isDone==false) { generation++;job?.cancel(true);job=null;restore();return@button }
            hideKeys()
            if(tool.files>0 && uris.isEmpty()) {pick(tool);return@button}
            val values=readFields.mapValues { it.value() }
            val inputs=uris.toList()
            val fit=reduce?.isChecked==true
            clearOutputs();results.removeAllViews()
            work {
                val source=mutableListOf<PineFile>()
                try {
                    for(uri in inputs){
                        checkPine()
                        val f=read(uri,tool.image,fit)
                        source+=f
                        require(source.sumOf{it.bytes.toLong()}<=24L*1024*1024){"Choose up to 24 MiB total."}
                    }
                    val result=tool.run(values,source)
                    val previews=result.map { f ->
                        if(f.document.mime=="image/png") {
                            val b=f.document.bytes
                            BitmapFactory.decodeByteArray(b,0,b.size,BitmapFactory.Options().apply{inSampleSize=2})
                        }else null
                    }
                    val deliver:()->Unit={outputs.addAll(result);showResults(previews)}
                    deliver
                } finally {source.forEach {it.discard()}}
            }
        }
        body.gap(10);body.addView(submit);body.gap(8);results=col();body.addView(results);body.gap(28)
    }
    private fun addField(f:Setting) {
        if(f.type==Kind.FLAG){
            val check=CheckBox(this).apply{
                text=f.label;setTextColor(ink);isChecked=f.value=="true";buttonTintList=ColorStateList.valueOf(accent)
            }
            body.addView(check);readFields[f.key]={check.isChecked.toString()};return
        }
        val title=row()
        title.grow(label(f.label,14,muted,true))
        if(f.key=="input" && f.type==Kind.MULTI) title.addView(button("Load text"){pick(null)}.apply{pad(12,7);minHeight=dp(34);textSize=13f})
        body.addView(title);body.gap(7)
        if(f.items.isNotEmpty()){
            var value=f.value
            val choice=button(value+"  ▾"){}
            choice.tap{
                AlertDialog.Builder(this).setTitle(f.label).setItems(f.items.toTypedArray()){ _,i ->
                    value=f.items[i];choice.text=value+"  ▾"
                }.show()
            }
            readFields[f.key]={value};body.addView(choice)
        } else {
            val edit=box(f.value,f.hint,f.type==Kind.MULTI)
            edit.contentDescription=f.label
            if(f.type==Kind.NUMBER)edit.inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            if(f.type==Kind.COLOR){
                val line=row()
                val color=View(this)
                fun repaint() {color.background=round(parseHex(edit.text.toString())?:soft,14)}
                edit.addTextChangedListener(object:TextWatcher {
                    override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
                    override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){}
                    override fun afterTextChanged(s:Editable?){repaint()}
                })
                repaint();line.grow(edit);line.gap(12);line.addView(color,dp(48),dp(48));body.addView(line)
            }else body.addView(edit)
            edits[f.key]=edit;readFields[f.key]={edit.text.toString()}
        }
        body.gap(16)
    }
    private fun parseHex(value:String):Int? {
        var hex=value.trim().removePrefix("#")
        if(hex.length==3)hex=hex.map{"$it$it"}.joinToString("")
        if(hex.length!=6)return null
        return hex.toIntOrNull(16)?.or(0xff000000.toInt())
    }
    private fun restore(){
        submit.text=if(selected?.files==0)"Run tool" else "Process selection"
    }
    private fun work(task:()->(()->Unit)) {
        if(job?.isDone==false){notice("Wait for the current operation to finish");return}
        val id=++generation
        submit.text="Cancel processing"
        job=worker.submit {
            try{
                val deliver=task()
                runOnUiThread{
                    if(!isDestroyed && generation==id) {restore();job=null;deliver()}
                }
            } catch(e:Throwable){
                runOnUiThread{
                    if(!isDestroyed && generation==id) {
                        restore();job=null
                        notice(if(e is OutOfMemoryError)"Choose a smaller input." else e.message?:"Unable to process this input.")
                    }
                }
            }
        }
    }

    private fun pick(tool:Utility?){
        if(job?.isDone==false){notice("Wait for the current operation to finish");return}
        val i=Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type=if(tool?.image==true)"image/*" else "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, (tool?.files?:0)>1)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {startActivityForResult(i,if(tool==null)25 else 26)}
        catch (e:ActivityNotFoundException){notice("No Android file picker available.")}
    }
    override fun onActivityResult(code:Int,result:Int,data:Intent?) {
        super.onActivityResult(code,result,data)
        if(result!=RESULT_OK || data==null)return
        val tool=selected?:return
        val items=mutableListOf<Uri>()
        data.clipData?.let {clip->for(i in 0 until clip.itemCount)clip.getItemAt(i).uri?.let(items::add)}
        if(items.isEmpty())data.data?.let(items::add)
        if(items.isEmpty())return
        if(code==25){
            work {
                val f=read(items.first(),false,false,256000)
                val text=try {
                    f.document.bytes.decodeToString(throwOnInvalidSequence=true)
                } finally {f.discard()}
                require(text.length<=64000){"Select a UTF-8 file with up to 64,000 characters."}
                val deliver:()->Unit={edits["input"]?.setText(text)}
                deliver
            }
        }else if(code==26){
            if(tool.files==1)uris.clear()
            if(uris.size+items.size>tool.files){notice("Select up to "+tool.files+" files.");return}
            uris.addAll(items)
            displaySources()
        }
    }
    private fun name(uri:Uri):String {
        try {contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
            if(it.moveToFirst())return it.getString(0)?:"Input"
        }} catch (_:RuntimeException){}
        return uri.lastPathSegment?:"Input"
    }
    private fun displaySources(){
        files.removeAllViews()
        for((index,uri) in uris.withIndex()){
            files.gap(8)
            val line=row().apply{background=round(panel,14);pad(9,6)}
            val text=label("File "+(index+1),14)
            line.grow(text)
            if(index>0)line.addView(button("↑"){
                java.util.Collections.swap(uris,index,index-1);displaySources()
            }.apply{contentDescription="Move up"})
            line.gap(5)
            line.addView(button("×"){uris.removeAt(index);displaySources()}.apply{contentDescription="Remove file"})
            files.addView(line)
            worker.submit {val title=name(uri);runOnUiThread{text.text="${index+1}. $title"}}
        }
    }
    private fun read(uri:Uri,image:Boolean,fit:Boolean,limit:Int=MAX_PINE_FILE):PineFile{
        val bytes=ByteArrayOutputStream()
        val buf=ByteArray(65536)
        contentResolver.openInputStream(uri)?.use { stream->
            while(true){
                checkPine()
                val n=stream.read(buf)
                if(n<0)break
                if(n+bytes.size()>limit)throw IOException(if(limit==MAX_PINE_FILE)"Choose files up to 12 MiB each." else "Choose a smaller UTF-8 text file.")
                bytes.write(buf,0,n)
            }
        }?:throw IOException("Unable to read this file")
        val mime=contentResolver.getType(uri)?:"application/octet-stream"
        val payload=bytes.toByteArray()
        try {
            return PineFile(name(uri),PineData.fromBytes(payload,if(image && !mime.startsWith("image/"))"image/*" else mime),fit=fit)
        }finally{payload.fill(0)}
    }
    private fun clearOutputs(){
        outputs.forEach {it.discard()};outputs.clear();saved.clear()
        if(::results.isInitialized)results.removeAllViews()
    }
    private fun showResults(previews:List<Bitmap?>){
        results.removeAllViews()
        results.addView(label(if(outputs.size==1)"Result" else "Results",21,ink,true).apply{pad(0,12)})
        for((index,f) in outputs.withIndex()){
            val card=col().apply{background=round(panel);pad(14,14)}
            card.addView(label(f.name,15,ink,true))
            card.gap(8)
            previews[index]?.let{b ->
                card.addView(ImageView(this).apply {
                    adjustViewBounds=true;maxHeight=dp(380)
                    setImageBitmap(b);scaleType=ImageView.ScaleType.FIT_CENTER
                    contentDescription=f.name
                },-1,-2)
                card.gap(8)
            }
            val text=f.text
            if(text!=null){
                val value=label(text.ifEmpty{"Empty result"},15,ink)
                value.setTextIsSelectable(true)
                value.typeface=Typeface.MONOSPACE
                card.addView(value)
                val colors=Regex("#[A-Fa-f0-9]{6}").findAll(text).take(12).map{it.value}.toList()
                if(colors.isNotEmpty()){
                    val swatches=row()
                    colors.forEach {h->
                        swatches.grow(View(this).apply{background=round(Color.parseColor(h),10);contentDescription=h;tap{copy(h)}},dp(42))
                    }
                    card.gap(8);card.addView(swatches)
                }
                card.gap(12)
            }
            card.addView(label(android.text.format.Formatter.formatShortFileSize(this,f.bytes.toLong()),13,muted))
            card.gap(10)
            val links=row()
            if(text!=null){
                links.grow(button("Copy"){copy(text)});links.gap(8)
            }
            if(f.bytes>0){
                val save=button("Save",true){}
                save.tap{
                    val stored=saved[index]
                    if(stored==null)save(index,save) else share(stored,f.document.mime)
                }
                links.grow(save)
            }
            card.addView(links);results.addView(card);results.gap(12)
        }
        scroll.post{scroll.smoothScrollTo(0,results.top-dp(6))}
    }
    private fun copy(text:String) {
        val clip=ClipData.newPlainText("Prism",text)
        if(selected?.op==AssistantLocalUtilities.Operation.RANDOM_PASSWORD){
            clip.description.extras=PersistableBundle().apply{putBoolean("android.content.extra.IS_SENSITIVE",true)}
        }
        getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(clip)
        if(Build.VERSION.SDK_INT<33)notice("Copied")
    }
    private fun save(index:Int,button:TextView) {
        if(job?.isDone==false){notice("Wait for the current operation to finish");return}
        val f=outputs[index]
        val operation=selected?.label?:"Pine Tools"
        val tree=getSharedPreferences("settings",0).getString("tree","")?:""
        work{
            val temp=java.io.File.createTempFile("pine_",".tmp",cacheDir)
            val dest=try {
                java.io.FileOutputStream(temp).use { it.write(f.document.bytes) }
                checkPine()
                LibraryView.save(this,temp,f.name,f.document.mime,tree,operation){Thread.currentThread().isInterrupted}
            } finally {temp.delete()}
            val deliver:()->Unit={
                saved[index]=dest;button.text="Share"
                notice(if(tree.isBlank())"Saved in Downloads/Prism" else "Saved to your output folder")
            }
            deliver
        }
    }
    private fun share(uri:Uri,mime:String) {
        val i=Intent(Intent.ACTION_SEND).apply {
            type=mime;putExtra(Intent.EXTRA_STREAM,uri)
            clipData=ClipData.newRawUri("Prism",uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try{startActivity(Intent.createChooser(i,"Share"))}catch(_:ActivityNotFoundException){notice("No matching app found.")}
    }
}
