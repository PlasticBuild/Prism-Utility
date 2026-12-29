// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism.pages;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/** Requires the sample files in Download and the Files tab open in that folder. */
public final class PineEntryCheck {
    public static String run(Instrumentation inst, Activity main) throws Exception {
        check(inst, main, "prism-sample.png", "Rotate", "Process selection",
                v -> label(v, "1. prism-sample.png"),
                v -> v instanceof ImageView image && image.getDrawable()!=null
                        && "prism-sample-rotate.png".equals(image.getContentDescription()));
        check(inst, main, "prism-sample.txt", "Uppercase", "Run tool",
                v -> v instanceof EditText input && input.getText().toString().contains("Prism sample text"),
                v -> v instanceof TextView output && !(v instanceof EditText)
                        && output.getText().toString().contains("PRISM SAMPLE TEXT"));
        return "PASS: Files opened Pine with the selected PNG and UTF-8 text. Rotate and Uppercase produced results.\n";
    }

    private static void check(Instrumentation inst, Activity main, String sample, String title, String action,
                              Predicate<View> input, Predicate<View> output) throws Exception {
        FilesTest.tapFile(sample);
        Activity editor=FilesTest.pick(title);
        if(editor==null || editor==main)throw new AssertionError("No editor for "+title);
        try {
            if(!editor.getClass().getName().equals("com.plasticbuild.prism.PineActivity"))
                throw new AssertionError("Unexpected editor for "+title);
            waitFor(inst,editor,v -> label(v,title),title,false);
            waitFor(inst,editor,input,sample+" input",false);
            waitFor(inst,editor,v -> label(v,action) && v.isClickable(),action,true);
            waitFor(inst,editor,output,title+" output",false);
        } finally {
            inst.runOnMainSync(editor::finish);
            inst.waitForIdleSync();
        }
        waitFor(inst,main,v -> v instanceof EditText field && "Search files".equals(field.getHint()),
                "Files after "+title,false);
    }

    private static boolean label(View v, String expected) {
        return v instanceof TextView t && expected.contentEquals(t.getText());
    }

    private static View lookup(View v, Predicate<View> matcher) {
        if(v.getVisibility()!=View.VISIBLE)return null;
        if(matcher.test(v))return v;
        if(v instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){
            View child=lookup(group.getChildAt(i),matcher);
            if(child!=null)return child;
        }
        return null;
    }

    private static void waitFor(Instrumentation inst, Activity activity, Predicate<View> matcher,
                                String what, boolean click) throws Exception {
        long end=SystemClock.elapsedRealtime()+20000;
        while(SystemClock.elapsedRealtime()<end) {
            AtomicReference<Boolean> done=new AtomicReference<>(false);
            AtomicReference<Throwable> error=new AtomicReference<>();
            inst.runOnMainSync(()->{
                try {
                    View v=lookup(activity.getWindow().getDecorView(),matcher);
                    if(v!=null && v.isShown())done.set(!click || v.performClick());
                } catch(Throwable t){error.set(t);}
            });
            if(error.get()!=null)throw new AssertionError("Unable to verify "+what,error.get());
            if(done.get())return;
            Thread.sleep(100);
        }
        throw new AssertionError("Missing "+what);
    }
}
