// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism

import android.app.Activity
import android.app.AlertDialog
import android.content.*
import android.content.res.ColorStateList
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
    private val onAccent get() = if (Color.luminance(accent) > .179f) Color.BLACK else Color.WHITE
    private val worker=Executors.newSingleThreadExecutor()
    private var job: Future<*>?=null
    private var generation=0
    private var selected:Utility?=null
    private val uris=mutableListOf<Uri>()
    private var textSource:Uri?=null
    private val readFields=mutableMapOf<String,()->String>()
    private val edits=mutableMapOf<String,EditText>()
    private val outputs=mutableListOf<PineFile>()
    private val saved=mutableMapOf<Int,Uri>()
    private lateinit var root:LinearLayout
    private lateinit var body:LinearLayout
    private lateinit var files:LinearLayout
    private lateinit var results:LinearLayout
    private lateinit var scroll:ScrollView
    private lateinit var panes:LinearLayout
    private lateinit var outputPane:ScrollView
    private lateinit var placeholder:TextView
    private var dual=false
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
        root=col().apply{
            setBackgroundColor(bg)
            setOnApplyWindowInsetsListener { v,i->
                val safe=i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                val margin=((v.width-dp(1400))/2).coerceAtLeast(0)
                v.setPadding(maxOf(margin,safe.left),safe.top,maxOf(margin,safe.right),safe.bottom);i
            }
        }
        setContentView(root)
        // Android's PhoneWindow can have no DecorView during onCreate.
        // Query the attached root, never the window before installing content.
        root.post {
            root.windowInsetsController?.setSystemBarsAppearance(if(Color.luminance(bg)>.5f)light else 0,light)
        }
        try {
            val position=saved?.getInt("screen",-1)?.takeIf{it>=0} ?: intent.getIntExtra("pine_index",-1)
            val tool=PineCatalog.tools.getOrNull(position)
            if(tool==null){notice("Choose a tool from Utilities, Photos or Files.");finish();return}
            editor(tool)
            restoreInputs(tool,saved)
        } catch(e:RuntimeException) {
            android.util.Log.e("Prism","Pine editor could not open",e)
            notice("This tool could not open. Other tools are still available.");finish()
        } catch(e:LinkageError) {
            android.util.Log.e("Prism","Pine runtime could not load",e)
            notice("This tool could not open. Other tools are still available.");finish()
        }
    }
    override fun onSaveInstanceState(state:Bundle) {
        super.onSaveInstanceState(state)
        selected?.let{state.putInt("screen",PineCatalog.tools.indexOf(it))}
        // Persist references, not the user's document bytes. An empty list after
        // removing a source must take precedence over the original launch URI.
        state.putParcelableArrayList("sources",ArrayList(uris))
        state.putParcelable("textSource",textSource)
        reduce?.let{state.putBoolean("fit",it.isChecked)}
    }
    private fun restoreInputs(tool:Utility,saved:Bundle?) {
        if(saved?.containsKey("sources")==true) {
            reduce?.isChecked=saved.getBoolean("fit",true)
            uris.addAll(saved.getParcelableArrayList<Uri>("sources").orEmpty().take(tool.files))
            if(uris.isNotEmpty())displaySources()
            saved.getParcelable<Uri>("textSource")?.let{loadText(it)}
            return
        }
        val source=intent.data?.takeIf{it.scheme=="content"}?:return
        val name=intent.getStringExtra("inputName")?:source.lastPathSegment.orEmpty()
        if(!PineInputs.accepts(tool,name,intent.type.orEmpty())){
            notice("Choose a compatible file for this tool.")
            return
        }
        if(tool.files>0){
            uris.add(source)
            displaySources()
        } else loadText(source)
    }
    override fun onBackPressed() {
        hideKeys();finish()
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
        panes=row()
        panes.grow(scroll,-1)
        root.addView(panes,LinearLayout.LayoutParams(-1,0,1f))
    }
    private fun arrange(){
        if(!::results.isInitialized)return
        val cfg=resources.configuration
        val across=cfg.screenWidthDp>=maxOf(760,(680*cfg.fontScale).roundToInt())
        if(dual==across)return
        dual=across
        (results.parent as? ViewGroup)?.removeView(results)
        if(across){
            val outputs=col().apply {
                pad(18,12)
                addView(placeholder)
                addView(results)
            }
            outputPane=ScrollView(this).apply {addView(outputs,-1,-2);background=round(panel)}
            panes.grow(outputPane,-1)
        }else{
            (placeholder.parent as? ViewGroup)?.removeView(placeholder)
            panes.removeView(outputPane)
            body.addView(results)
        }
        placeholder.visibility=if(results.childCount==0)View.VISIBLE else View.GONE
    }
    override fun onConfigurationChanged(c:android.content.res.Configuration){
        super.onConfigurationChanged(c)
        arrange()
        root.requestApplyInsets()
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
        body.gap(10);body.addView(submit);body.gap(8);results=col().apply{setPadding(0,0,0,dp(28))};body.addView(results)
        placeholder=label("Your results will appear here.",16,muted).apply{pad(10,20)}
        arrange()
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
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try {startActivityForResult(i,if(tool==null)25 else 26)}
        catch (e:ActivityNotFoundException){notice("No Android file picker available.")}
    }
    override fun onActivityResult(code:Int,result:Int,data:Intent?) {
        super.onActivityResult(code,result,data)
        if(result!=RESULT_OK || data==null || code !in 25..26)return
        val tool=selected?:return
        val items=mutableListOf<Uri>()
        data.clipData?.let {clip->for(i in 0 until clip.itemCount)clip.getItemAt(i).uri?.let(items::add)}
        if(items.isEmpty())data.data?.let(items::add)
        items.removeAll{it.scheme!="content"}
        if(items.isEmpty())return
        if(code==25){loadText(items.first(),remember=true);return}
        val count=if(tool.files==1)items.size else uris.size+items.size
        if(count>tool.files){notice("Select up to "+tool.files+" files.");return}
        if(tool.files==1)uris.clear()
        uris.addAll(items)
        items.forEach(::rememberInput)
        clearOutputs()
        displaySources()
    }
    private fun rememberInput(uri:Uri){
        try {
            contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_:SecurityException) {
            // Some providers grant access only while this task is open.
        }
        FileHistory.record(this,uri)
    }
    private fun loadText(uri:Uri,remember:Boolean=false) {
        val input=edits["input"]?:return
        val previous=input.text.toString()
        textSource=uri
        work {
            val f=read(uri,false,false,PineInputs.MAX_TEXT_BYTES)
            val text=try {
                f.document.bytes.decodeToString(throwOnInvalidSequence=true).removePrefix("\uFEFF")
            } finally {f.discard()}
            require(text.length<=AssistantLocalUtilities.MAX_INPUT){"Select a UTF-8 file with up to 64,000 characters."}
            val deliver:()->Unit={
                if(input.text.toString()==previous){
                    clearOutputs()
                    input.setText(text)
                    if(remember)rememberInput(uri)
                } else notice("Your input changed while loading. Load the file again to replace it.")
            }
            deliver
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
            val supplied=if(uri==intent.data)intent.getStringExtra("inputName") else null
            val text=label(if(supplied.isNullOrBlank())"File ${index+1}" else "${index+1}. $supplied",14)
            line.grow(text)
            if(index>0)line.addView(button("↑"){
                java.util.Collections.swap(uris,index,index-1);displaySources()
            }.apply{contentDescription="Move up"})
            line.gap(5)
            line.addView(button("×"){uris.removeAt(index);displaySources()}.apply{contentDescription="Remove file"})
            files.addView(line)
            if(supplied.isNullOrBlank()) worker.submit {val title=name(uri);runOnUiThread{text.text="${index+1}. $title"}}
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
        if(::placeholder.isInitialized)placeholder.visibility=View.VISIBLE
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
        placeholder.visibility=View.GONE
        if(dual)outputPane.scrollTo(0,0) else scroll.post{scroll.smoothScrollTo(0,results.top-dp(6))}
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
        val operation=selected?.label?:"File tools"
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
