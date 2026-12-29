// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.content.Intent;
import android.graphics.Color;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.util.*;
import static android.view.ViewGroup.LayoutParams.*;

/** A single virtualized tool directory. Search filters this same page; every tile opens its editor directly. */
final class Dashboard extends LinearLayout {
    private static final String[] PINE_GROUPS={"Image editing","Image effects","Image analysis","Generators","Files","Text","Lists","Code & data","Numbers & dates","Colors","Random"};
    private final Main a;
    private final ListView list;
    private final EditText search;
    private final CatalogAdapter adapter;
    private final ArrayList<Section> sections=new ArrayList<>();
    private record Entry(String title,String keywords,int glyph,int color,Runnable launch){}
    private record Section(String family,String group,List<Entry> tools){}
    private record Line(String title,boolean major,List<Entry> entries){}
    private boolean failed;

    Dashboard(Main a) {
        super(a);this.a=a;setOrientation(VERTICAL);
        int inset=a.pad;
        setPadding(a.dp(inset),a.dp(2),a.dp(inset),0);
        setDescendantFocusability(FOCUS_BEFORE_DESCENDANTS);setFocusableInTouchMode(true);
        search=new EditText(a);
        search.setSingleLine(true);search.setTextColor(a.ink);search.setHintTextColor(a.muted);
        search.setTextSize(16);search.setHint("Search all tools");search.setContentDescription("Search all tools");
        search.setBackground(a.round(a.panel,20));a.pad(search,16,10);search.setMinHeight(a.dp(48));
        search.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        search.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        search.setText(a.homeQuery);addView(search,MATCH_PARENT,WRAP_CONTENT);
        a.gap(this,6);
        LinearLayout shortcuts=a.box(true);
        String[] captions={"Video","Audio","PDF","Pine"},families={"Video Tools","Audio Tools","PDF Editing","Pine Tools"};
        for(int n=0;n<captions.length;n++){
            String family=families[n];
            if(n>0)a.gap(shortcuts,5);
            TextView chip=a.button(captions[n],false,()->jump(family));chip.setTextSize(13);a.pad(chip,4,6);chip.setMinHeight(a.dp(37));
            chip.setContentDescription("Jump to "+family);shortcuts.addView(chip,a.weight());
        }
        addView(shortcuts,MATCH_PARENT,WRAP_CONTENT);a.gap(this,2);
        if(!a.sources.isEmpty()&&!ExportService.running) {
            addView(a.button("Resume  ·  "+Main.label(a.tool),false,()->a.go(3)),MATCH_PARENT,WRAP_CONTENT);
            a.gap(this,5);
        }
        list=new ListView(a);list.setDivider(null);list.setDividerHeight(0);list.setClipToPadding(false);
        list.setPadding(0,0,0,a.dp(22));list.setItemsCanFocus(true);
        list.setCacheColorHint(Color.TRANSPARENT);list.setVerticalScrollBarEnabled(false);
        addView(list,new LayoutParams(MATCH_PARENT,0,1));
        makeSections();
        adapter=new CatalogAdapter();list.setAdapter(adapter);
        list.setSelectionFromTop(a.homePosition,a.homeTop);
        list.setOnScrollListener(new AbsListView.OnScrollListener(){
            public void onScrollStateChanged(AbsListView v,int state){}
            public void onScroll(AbsListView v,int first,int visible,int total){
                if(visible>0){a.homePosition=first;a.homeTop=v.getChildAt(0)==null?0:v.getChildAt(0).getTop();}
            }
        });
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(Editable s){
                a.homeQuery=s.toString();a.homePosition=0;a.homeTop=0;
                adapter.rebuild();adapter.notifyDataSetChanged();list.setSelection(0);
            }
        });
        search.setOnEditorActionListener((v,id,event)->{
            ((InputMethodManager)a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(search.getWindowToken(),0);
            search.clearFocus();return true;
        });
        requestFocus();
    }
    private void makeSections(){
        for(int section=0;section<2;section++){
            ArrayList<Entry> items=new ArrayList<>();
            for(int n=section==0?0:7;n<(section==0?7:11);n++){
                final int i=n;
                items.add(new Entry(Main.labels[i],Main.tools[i],i,Main.colors[i],()->{
                    a.reset(Main.tools[i]);a.go(3);a.pick("sources");
                }));
            }
            sections.add(new Section(section==0?"Video Tools":"Audio Tools","",items));
        }
        LinkedHashMap<String,List<Entry>> pdf=new LinkedHashMap<>();
        for(String[] row:PdfCatalog.TOOLS){
            pdf.computeIfAbsent(row[0],key->new ArrayList<>()).add(new Entry(row[1],row[2],24,0xffa7495d,()->{
                a.startActivity(new Intent(a,PdfActivity.class).putExtra("path",row[2]));
            }));
        }
        pdf.forEach((key,value)->sections.add(new Section("PDF Editing",key,value)));
        try {
            List<Utility> tools=PineCatalog.INSTANCE.getTools();
            for(String group:PINE_GROUPS){
                ArrayList<Entry> entries=new ArrayList<>();
                for(int i=0;i<tools.size();i++){
                    Utility u=tools.get(i);if(!group.equals(u.getGroup()))continue;
                    final int index=i;
                    boolean image=u.getImage();
                    entries.add(new Entry(u.getLabel(),u.getOp().name().replace('_',' '),image?25:26,
                            image?0xff147d78:0xff6253af,()->Pine.open(a,index)));
                }
                if(!entries.isEmpty()) sections.add(new Section("Pine Tools",group,entries));
            }
        }catch(RuntimeException|LinkageError e){
            android.util.Log.e("Prism","Pine catalog unavailable",e);
            failed=true;
        }
    }
    private void jump(String family){
        int pos=adapter.position(family);
        if(pos<0&&!a.homeQuery.isEmpty()){search.setText("");pos=adapter.position(family);}
        if(pos>=0){
            ((InputMethodManager)a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(search.getWindowToken(),0);
            search.clearFocus();list.setSelection(pos);
        }
    }
    private void launch(Entry entry){
        ((InputMethodManager)a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(search.getWindowToken(),0);
        search.clearFocus();
        entry.launch.run();
    }
    private final class CatalogAdapter extends BaseAdapter {
        private final ArrayList<Line> rows=new ArrayList<>();
        private final int cols=Math.max(2,Math.min(6,(Math.min(a.wide,1120)-2*a.pad)/145));
        CatalogAdapter(){rebuild();}
        void rebuild(){
            rows.clear();
            String query=a.homeQuery.trim().toLowerCase(Locale.ROOT);
            String family="";
            for(Section s:sections){
                ArrayList<Entry> matches=new ArrayList<>();
                for(Entry e:s.tools){
                    String key=(s.family+" "+s.group+" "+e.title+" "+e.keywords).toLowerCase(Locale.ROOT);
                    boolean ok=true;for(String term:query.split("\\s+"))if(!key.contains(term)){ok=false;break;}
                    if(ok)matches.add(e);
                }
                if(matches.isEmpty())continue;
                if(!family.equals(s.family)){family=s.family;rows.add(new Line(family,true,null));}
                if(!s.group.isEmpty())rows.add(new Line(s.group,false,null));
                for(int i=0;i<matches.size();i+=cols)rows.add(new Line("",false,matches.subList(i,Math.min(matches.size(),i+cols))));
            }
            if(rows.isEmpty())rows.add(new Line("No matching tools",false,null));
            if(failed)rows.add(new Line("Pine Tools could not load. Other tools are available.",false,null));
        }
        int position(String family){for(int i=0;i<rows.size();i++)if(rows.get(i).major&&rows.get(i).title.equals(family))return i;return -1;}
        public int getCount(){return rows.size();}
        public Object getItem(int position){return rows.get(position);}
        public long getItemId(int position){return position;}
        public int getViewTypeCount(){return 2;}
        public int getItemViewType(int p){return rows.get(p).entries==null?0:1;}
        public boolean areAllItemsEnabled(){return false;}
        public boolean isEnabled(int p){return rows.get(p).entries!=null;}
        public View getView(int p,View convert,ViewGroup parent){
            Line r=rows.get(p);
            if(r.entries==null){
                TextView view=convert instanceof TextView?(TextView)convert:a.text("",19,a.ink,true);
                view.setText(r.title);view.setTextSize(r.major?22:15);
                view.setTextColor(r.major?a.ink:a.muted);view.setAccessibilityHeading(true);
                view.setPadding(a.dp(2),a.dp(r.major?16:8),a.dp(2),a.dp(8));return view;
            }
            LinearLayout line=convert instanceof LinearLayout?(LinearLayout)convert:a.box(true);
            line.removeAllViews();line.setGravity(Gravity.TOP);
            line.setPadding(0,0,0,a.dp(8));
            for(int j=0;j<cols;j++){
                if(j>0)a.gap(line,8);
                if(j>=r.entries.size()){line.addView(new Space(a),a.weight());continue;}
                Entry entry=r.entries.get(j);
                LinearLayout tile=a.box(false);tile.setBackground(a.round(a.panel,19));
                a.pad(tile,10,10);tile.setMinimumHeight(a.dp(86));
                LinearLayout head=a.box(true);FrameLayout icon=new FrameLayout(a);icon.setBackground(a.round(entry.color,11));
                icon.addView(new Glyph(a,entry.glyph,Color.WHITE),new FrameLayout.LayoutParams(a.dp(22),a.dp(22),Gravity.CENTER));
                head.addView(icon,a.dp(31),a.dp(31));head.addView(new Space(a),a.weight());head.addView(new Glyph(a,14,a.muted),a.dp(13),a.dp(13));
                tile.addView(head,MATCH_PARENT,WRAP_CONTENT);a.gap(tile,7);
                TextView label=a.text(entry.title,14,a.ink,false);label.setMinLines(2);label.setMaxLines(3);
                label.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
                tile.addView(label,MATCH_PARENT,WRAP_CONTENT);a.tap(tile,()->launch(entry));
                line.addView(tile,a.weight());
            }
            return line;
        }
    }
}
