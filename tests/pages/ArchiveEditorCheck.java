// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism.pages;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Environment;
import android.os.SystemClock;
import android.view.View;
import android.view.inspector.WindowInspector;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipInputStream;
import org.json.JSONObject;

import static com.plasticbuild.prism.pages.FilesTest.*;

/** Exercise the editor and the Android Downloads provider independently of the engine tests. */
@SuppressWarnings("deprecation")
final class ArchiveEditorCheck {
    private static final String TEXT="prism-sample.txt", IMAGE="prism-sample.png";
    private static final String TEST_PASSWORD="Prism test archive #1";
    private final Instrumentation test;
    private final Activity main;
    private final boolean wide;
    private final SharedPreferences exports;
    private final File download=Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
    private ArchiveEditorCheck(Instrumentation test,Activity main,boolean wide){
        this.test=test;this.main=main;this.wide=wide;exports=main.getSharedPreferences("prism_exports",0);
    }
    static String run(Instrumentation test,Activity main,boolean wide)throws Exception{
        var check=new ArchiveEditorCheck(test,main,wide);
        if(wide){
            check.roundTrip("7z","7z",false,true);
            return "PASS: encrypted 7z created and verified in Advanced mode on a wide screen. Reopened and compared extracted files byte for byte.\n";
        }
        check.roundTrip("ZIP","zip",false,false);
        check.roundTrip("7z","7z",true,false);
        check.roundTrip("TAR.GZ","tar.gz",false,false);
        return "PASS: created ZIP, 7z and TAR.GZ through Files, reopened them from Exports and verified all selected bytes. Checked selective extraction and ZIP with an independent decoder.\n";
    }

    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static View root(Activity a){return a.getWindow().getDecorView();}
    private static View named(View root,String name){
        return find(root,v->v.isEnabled()&&name.equals(v.getContentDescription()));
    }
    private static boolean ready(Activity a){return !((Boolean)field(a,"busy"));}
    private static String status(Activity a){return ((TextView)field(a,"status")).getText().toString();}
    private static void tap(Activity a,String label){
        expect(label,()->{
            if(!ready(a))return false;
            var target=named(root(a),label);
            return target!=null&&target.performClick();
        });
    }
    private static void fill(Activity a,String label,String text){
        expect(label,()->{
            if(!ready(a))return false;
            if(!(named(root(a),label) instanceof EditText name))return false;
            name.setText(text);
            return true;
        });
    }
    private static void chooseFormat(Activity a,String format){
        tap(a,"Archive format");
        expect("archive format "+format,()->{
            for(View window:WindowInspector.getGlobalWindowViews()){
                if(window==root(a))continue;
                var list=(ListView)find(window,v->v instanceof ListView);
                if(list!=null)for(int i=0;i<list.getCount();i++){
                    if(format.equals(String.valueOf(list.getItemAtPosition(i))))return list.performItemClick(null,i,i);
                }
                var button=find(window,v->v.isClickable()&&v instanceof TextView t&&format.contentEquals(t.getText()));
                if(button!=null)return button.performClick();
            }
            return false;
        });
    }
    private void layout(Activity a){
        expect("archive source list and output name layout",()->{
            View sources=(View)field(a,"rows");
            View output=named(root(a),(Boolean)field(a,"extract")?"Folder name":"Archive name");
            if(sources==null||output==null||sources.getWidth()==0||output.getWidth()==0)return false;
            int[] list=new int[2],name=new int[2];
            sources.getLocationOnScreen(list);output.getLocationOnScreen(name);
            boolean columns=list[0]+sources.getWidth()<=name[0];
            boolean stacked=list[1]+sources.getHeight()<=name[1]&&!columns;
            return wide?columns:stacked;
        });
    }
    private static void protect(Activity a){
        if(!(Boolean)field(a,"advanced"))tap(a,"Switch editing mode");
        expect("advanced verification",()->{
            var verify=(CheckBox)find(root(a),v->v instanceof CheckBox box&&"Test archive after creating".contentEquals(box.getText()));
            if(verify==null)return false;
            if(!verify.isChecked())verify.performClick();
            return verify.isChecked();
        });
        fill(a,"Password",TEST_PASSWORD);
    }
    private static void confirm(Activity a){
        expect("archive password confirmation",()->{
            for(View window:WindowInspector.getGlobalWindowViews()){
                if(window==root(a)||!(named(window,"Confirm password") instanceof EditText password))continue;
                var ok=find(window,v->v.isClickable()&&v instanceof TextView t&&"Create archive".contentEquals(t.getText()));
                if(ok==null)return false;
                password.setText(TEST_PASSWORD);
                return ok.performClick();
            }
            return false;
        });
    }
    private void addImage(Activity editor)throws Exception{
        File file=new File(download,IMAGE).getCanonicalFile();
        var getUri=Class.forName("com.plasticbuild.prism.SharedFiles").getDeclaredMethod("uri",File.class);
        getUri.setAccessible(true);
        var data=new Intent().setDataAndType((Uri)getUri.invoke(null,file),"image/png");
        Method result=editor.getClass().getDeclaredMethod("onActivityResult",int.class,int.class,Intent.class);
        result.setAccessible(true);
        ui(()->{
            try{result.invoke(editor,701,Activity.RESULT_OK,data);}
            catch(Exception e){throw new AssertionError(e);}
        });
        expect("second source in archive",()->ready(editor)&&find(root(editor),
                v->v instanceof TextView t&&t.getText().toString().contains(IMAGE))!=null);
    }
    private static void close(Activity editor){
        ui(editor::finish);
    }
    private Map<String,Uri> save(Activity editor,int count,boolean confirmPassword)throws Exception{
        var before=new HashSet<>(exports.getAll().keySet());
        tap(editor,"Run archive task");
        if(confirmPassword)confirm(editor);
        expect("archive operation to finish",()->ready(editor));
        Map<String,Uri> created=new HashMap<>();
        for(var item:exports.getAll().entrySet())if(!before.contains(item.getKey())){
            JSONObject row=new JSONObject((String)item.getValue());
            String name=row.getString("name");
            check(created.put(name,Uri.parse(row.getString("uri")))==null,"Duplicate export "+name);
        }
        if(created.size()!=count)ui(()->{throw new AssertionError("Unexpected archive output "+created.keySet()+" / "+status(editor));});
        if(confirmPassword)ui(()->check(status(editor).startsWith("Verified"),"Advanced verification missing: "+status(editor)));
        return created;
    }
    private byte[] original(String name)throws Exception{
        return Files.readAllBytes(new File(download,name).toPath());
    }
    private void inspectZip(Uri uri)throws Exception{
        var remaining=new HashSet<>(Set.of(TEXT,IMAGE));
        try(var zip=new ZipInputStream(main.getContentResolver().openInputStream(uri))){
            for(var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry()){
                String name=entry.getName();
                check(remaining.remove(name),"Unexpected ZIP member "+name);
                check(Arrays.equals(original(name),zip.readAllBytes()),"Wrong ZIP bytes for "+name);
            }
        }
        check(remaining.isEmpty(),"Missing ZIP members "+remaining);
    }
    private void roundTrip(String format,String suffix,boolean selective,boolean encrypted)throws Exception{
        String base="prism-check-"+suffix.replace('.','-')+"-"+Long.toString(SystemClock.elapsedRealtime(),36);
        click("All Files");
        tapFile(TEXT);
        Activity create=pick("Compress files");
        check(create!=null&&create!=main,"Missing Compress files activity");
        String archive;
        try{
            expect("initial source",()->ready(create)&&find(root(create),
                    v->v instanceof TextView t&&t.getText().toString().contains(TEXT))!=null);
            addImage(create);
            chooseFormat(create,format);
            fill(create,"Archive name",base);
            if(encrypted)protect(create);
            layout(create);
            if(suffix.equals("zip")||encrypted)LayoutShot.save(test,create,"archive-create");
            var created=save(create,1,encrypted);
            archive=created.keySet().iterator().next();
            check(archive.equals(base+"."+suffix),"Wrong archive filename "+archive);
            if(suffix.equals("zip"))inspectZip(created.get(archive));
        }finally{close(create);}
        expect("return after compression",main::hasWindowFocus);
        click("Exports");tapFile(archive);
        Activity extract=pick("Extract files");
        check(extract!=null&&extract!=main,"Missing Extract files activity");
        try{
            if(encrypted){
                fill(extract,"Password",TEST_PASSWORD);
                if(!(Boolean)field(extract,"indexed"))tap(extract,"Run archive task");
            }
            expect("archive contents "+archive,()->ready(extract)&&named(root(extract),IMAGE)!=null&&named(root(extract),TEXT)!=null);
            if(selective){
                // A CheckBox with only a checked-change listener can toggle and return false
                // from performClick. Check the selection itself, then verify the exported files.
                ui(()->{
                    CheckBox image=(CheckBox)named(root(extract),IMAGE);
                    check(image.isChecked(),"Image should start selected");
                    image.performClick();
                    check(!image.isChecked(),"Image should be deselected");
                });
                expect("selective extraction state",()->named(root(extract),IMAGE) instanceof CheckBox image
                    &&!image.isChecked()&&named(root(extract),TEXT) instanceof CheckBox text&&text.isChecked());
            }
            String folder=base+"-out";
            fill(extract,"Folder name",folder);
            layout(extract);
            if(suffix.equals("zip")||encrypted)LayoutShot.save(test,extract,"archive-extract");
            var results=save(extract,selective?1:2,false);
            check(results.keySet().equals(selective?Set.of(TEXT):Set.of(TEXT,IMAGE)),"Wrong selection "+results.keySet());
            for(var item:results.entrySet()){
                String name=item.getKey();
                try(var input=main.getContentResolver().openInputStream(item.getValue())){
                    check(Arrays.equals(original(name),input.readAllBytes()),"Wrong extracted content "+name);
                }
                check(new File(download,"Prism/"+folder+"/"+name).isFile(),"Missing output in "+folder);
            }
            if(selective)check(!new File(download,"Prism/"+folder+"/"+IMAGE).exists(),"Unselected image was written");
        }finally{close(extract);}
        expect("return after extraction",main::hasWindowFocus);
    }
}
