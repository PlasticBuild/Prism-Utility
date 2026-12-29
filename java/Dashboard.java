// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.util.*;
import static android.view.ViewGroup.LayoutParams.*;

/** Each tab has its own scroll position. A search can find a tool on any tab. */
final class Dashboard extends LinearLayout {
    static final String[] TITLES={"Video Tools","Audio Tools","Photo Tools","PDF Editing","Pine Tools","Files"};
    private static final String[] LABELS={"Video","Audio","Photos","PDF","Pine","Files"};
    private static final int[] ICONS={6,8,25,24,23,12};
    static final int VIDEO=0, AUDIO=1, PHOTOS=2, PDF=3, PINE=4, FILES=5;
    private static final String[] PINE_GROUPS={"Image editing","Image effects","Image analysis","Generators","Files","Text","Lists","Code & data","Numbers & dates","Colors","Random"};
    private final Main a;
    private final int tab;
    private final ListView list;
    private final EditText search;
    private final CatalogAdapter adapter;
    private final ArrayList<Section> sections=new ArrayList<>();
    private record Entry(String title,String keywords,int glyph,int color,ToolHelp.Info help,Runnable launch){}
    private record Section(int tab,String group,List<Entry> tools){}
    private record Line(String title,boolean major,List<Entry> entries){}
    private boolean failed;

    static View navigation(Main a){
        int current=a.page==1?FILES:a.catalogTab;
        boolean expanded=a.wide>=840 && a.getResources().getConfiguration().fontScale<=1.25f;
        LinearLayout nav=a.box(true);
        nav.setBackgroundColor(a.panel);a.pad(nav,expanded?12:4,6);
        for(int i=0;i<LABELS.length;i++){
            final int destination=i;
            boolean active=i==current;
            int tint=active?a.accent:a.muted;
            LinearLayout item=a.box(expanded);item.setGravity(Gravity.CENTER);
            item.setMinimumHeight(a.dp(expanded?48:52));
            item.setSelected(active);item.setContentDescription(TITLES[i]);
            FrameLayout icon=new FrameLayout(a);
            icon.addView(new Glyph(a,ICONS[i],tint),new FrameLayout.LayoutParams(a.dp(23),a.dp(23),Gravity.CENTER));
            if(active)(expanded?item:icon).setBackground(a.round(Appearance.mix(a.panel,a.accent,a.light?.13f:.22f),24));
            item.addView(icon,a.dp(expanded?28:Math.max(32,Math.min(54,(a.wide-8)/LABELS.length-6))),a.dp(30));
            a.gap(item,expanded?7:3);
            TextView caption=a.text(expanded&&(i==PDF||i==PINE)?TITLES[i]:LABELS[i],expanded?14:12,active?a.ink:a.muted,active);
            caption.setGravity(Gravity.CENTER);caption.setSingleLine();caption.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            caption.setAutoSizeTextTypeUniformWithConfiguration(9,expanded?14:12,1,android.util.TypedValue.COMPLEX_UNIT_SP);
            item.addView(caption,expanded?WRAP_CONTENT:MATCH_PARENT,a.dp(expanded?26:20));
            a.tap(item,()->a.selectTab(destination));
            nav.addView(item,a.weight());
        }
        return nav;
    }

    Dashboard(Main a,TextView heading) {
        super(a);this.a=a;tab=a.catalogTab;setOrientation(VERTICAL);
        setPadding(a.dp(a.pad),a.dp(2),a.dp(a.pad),0);
        setDescendantFocusability(FOCUS_BEFORE_DESCENDANTS);setFocusableInTouchMode(true);
        LinearLayout searchRow=a.box(true);searchRow.setBackground(a.round(a.panel,20));
        a.gap(searchRow,15);searchRow.addView(new Glyph(a,27,a.muted),a.dp(20),a.dp(20));
        search=new EditText(a);
        search.setSingleLine(true);search.setTextColor(a.ink);search.setHintTextColor(a.muted);
        search.setTextSize(16);search.setHint("Search all tools");search.setContentDescription("Search all tools");
        search.setBackground(null);a.pad(search,10,10);search.setMinHeight(a.dp(48));
        search.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        search.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        search.setText(a.homeQuery);search.setSelection(search.length());searchRow.addView(search,a.weight());
        FrameLayout clear=new FrameLayout(a);clear.setContentDescription("Clear search");
        clear.addView(new Glyph(a,17,a.muted),new FrameLayout.LayoutParams(a.dp(21),a.dp(21),Gravity.CENTER));
        a.tap(clear,this::clearSearch);clear.setVisibility(search.length()>0?VISIBLE:GONE);
        searchRow.addView(clear,a.dp(48),a.dp(48));
        addView(searchRow,MATCH_PARENT,WRAP_CONTENT);a.gap(this,10);
        if(!a.sources.isEmpty()&&!ExportService.running) {
            addView(a.button("Resume  ·  "+Main.label(a.tool),false,()->a.go(3)),MATCH_PARENT,WRAP_CONTENT);
            a.gap(this,8);
        }
        list=new ListView(a);list.setDivider(null);list.setDividerHeight(0);list.setClipToPadding(false);
        list.setPadding(0,0,0,a.dp(22));list.setItemsCanFocus(true);
        list.setCacheColorHint(Color.TRANSPARENT);list.setSelector(android.R.color.transparent);
        addView(list,new LayoutParams(MATCH_PARENT,0,1));
        makeSections();adapter=new CatalogAdapter();list.setAdapter(adapter);
        restorePosition();heading.setText(adapter.searching?"Search results":TITLES[tab]);
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(Editable s){
                if(!adapter.searching)rememberPosition();
                clear.setVisibility(s.length()>0?VISIBLE:GONE);
                a.homeQuery=s.toString();adapter.rebuild();adapter.notifyDataSetChanged();
                heading.setText(adapter.searching?"Search results":TITLES[tab]);
                if(adapter.searching)list.setSelection(0);else restorePosition();
            }
        });
        search.setOnEditorActionListener((v,id,event)->{hideKeyboard();return true;});
        requestFocus();
    }

    private void hideKeyboard(){
        InputMethodManager ime=(InputMethodManager)a.getSystemService(Context.INPUT_METHOD_SERVICE);
        if(ime!=null)ime.hideSoftInputFromWindow(search.getWindowToken(),0);
        search.clearFocus();requestFocus();
    }
    void clearSearch(){hideKeyboard();search.setText("");}
    void toTop(){list.setSelection(0);}

    // Use the first tile's identity rather than a row number so a fold or resize
    // can pack a different number of columns without losing the user's place.
    private String key(){return adapter.searching?"search":"tab"+tab;}
    void rememberPosition(){
        View first=list.getChildAt(0);
        if(first==null||!(first.getTag() instanceof String id))return;
        a.catalogPositions.putString(key(),id);
        a.catalogPositions.putInt(key()+"Offset",first.getTop()-list.getPaddingTop());
    }
    private void restorePosition(){
        String id=a.catalogPositions.getString(key(),"");
        int row=adapter.position(id);
        list.setSelectionFromTop(Math.max(0,row),row<0?0:a.catalogPositions.getInt(key()+"Offset"));
    }

    static ToolHelp.Info editorHelp(boolean video){
        return video?new ToolHelp.Info("Trim and reframe a clip, adjust color and speed, apply effects and mix sound before export.","Clip","Edited clip",6,1)
                :new ToolHelp.Info("Cut audio, balance bass and treble, reduce noise, mix a second track and fade in or out.","Recording","Mixed audio",8,10);
    }
    private void makeSections(){
        for(int section=VIDEO;section<=AUDIO;section++){
            ArrayList<Entry> items=new ArrayList<>();
            boolean video=section==VIDEO;
            String editor=video?"vedit":"aedit";
            items.add(new Entry(Main.label(editor),video?"effects crop color filters trim exposure music":"mix sound equalizer noise trim fades volume",
                    video?6:8,video?0xff6544bf:0xff007b75,editorHelp(video),()->{
                a.reset(editor);a.go(3);a.pick("sources");
            }));
            for(int n=section==VIDEO?0:7;n<(section==VIDEO?7:11);n++){
                final int i=n;
                items.add(new Entry(Main.labels[i],Main.tools[i],i,Main.colors[i],ToolHelp.media(i),()->{
                    a.reset(Main.tools[i]);a.go(3);a.pick("sources");
                }));
            }
            sections.add(new Section(section,"",items));
        }
        ArrayList<Entry> photo=new ArrayList<>();
        for(int n=0;n<PhotoActivity.TITLES.length;n++){
            int index=n;
            photo.add(new Entry(PhotoActivity.TITLES[n],PhotoActivity.KEYWORDS[n],25,PhotoActivity.COLORS[n],
                    PhotoActivity.help(n),()->a.startActivity(PhotoActivity.intent(a,index,null))));
        }
        sections.add(new Section(PHOTOS,"",photo));
        int photoOffset=sections.size();
        LinkedHashMap<String,List<Entry>> pdf=new LinkedHashMap<>();
        for(String[] row:PdfCatalog.TOOLS){
            String group=row[0];
            int icon=switch(group){
                case "Annotate & sign" -> 28;
                case "Compress & repair" -> 5;
                case "Convert to PDF" -> 29;
                case "Convert from PDF" -> 30;
                case "Color & appearance" -> 31;
                case "Security & information" -> 32;
                default -> 24;
            };
            pdf.computeIfAbsent(group,key->new ArrayList<>()).add(new Entry(row[1],row[2],icon,0xffa7495d,ToolHelp.pdf(row),()->{
                a.startActivity(new Intent(a,PdfActivity.class).putExtra("path",row[2]));
            }));
        }
        pdf.forEach((key,value)->sections.add(new Section(PDF,key,value)));
        try {
            List<Utility> tools=PineCatalog.INSTANCE.getTools();
            for(String group:PINE_GROUPS){
                int icon=switch(group){
                    case "Image editing","Image effects","Image analysis" -> 25;
                    case "Generators","Random" -> 23;
                    case "Files" -> 12;
                    case "Code & data" -> 33;
                    case "Numbers & dates" -> 34;
                    case "Colors" -> 31;
                    default -> 26;
                };
                ArrayList<Entry> entries=new ArrayList<>(),images=new ArrayList<>();
                for(int i=0;i<tools.size();i++){
                    Utility u=tools.get(i);if(!group.equals(u.getGroup()))continue;
                    final int index=i;
                    entries.add(new Entry(u.getLabel(),u.getOp().name().replace('_',' '),icon,
                            u.getImage()?0xff147d78:0xff6253af,ToolHelp.pine(u),()->Pine.open(a,index)));
                    if(u.getImage()&&!u.getOp().name().equals("MERGE"))images.add(entries.get(entries.size()-1));
                }
                if(!images.isEmpty())sections.add(photoOffset++,new Section(PHOTOS,group,images));
                if(!entries.isEmpty()) sections.add(new Section(PINE,group,entries));
            }
        }catch(RuntimeException|LinkageError e){
            android.util.Log.e("Prism","Pine catalog unavailable",e);
            failed=true;
        }
    }
    private void launch(Entry entry){
        hideKeyboard();entry.launch.run();
    }
    private final class CatalogAdapter extends BaseAdapter {
        private final ArrayList<Line> rows=new ArrayList<>();
        private final int cols=Math.max(1,Math.min(6,(Math.min(a.wide,1120)-2*a.pad+8)/
                Math.round(144*Math.max(1f,Math.min(1.4f,getResources().getConfiguration().fontScale)))));
        private boolean searching;
        CatalogAdapter(){rebuild();}
        void rebuild(){
            rows.clear();
            String query=a.homeQuery.trim().toLowerCase(Locale.ROOT);
            searching=!query.isEmpty();
            String[] terms=query.split("\\s+");
            int family=-1;
            Set<Entry> shown=Collections.newSetFromMap(new IdentityHashMap<>());
            for(Section s:sections){
                if(!searching&&s.tab!=tab)continue;
                ArrayList<Entry> matches=new ArrayList<>();
                for(Entry e:s.tools){
                    if(!searching){matches.add(e);continue;}
                    String key=(TITLES[s.tab]+" "+s.group+" "+e.title+" "+e.keywords).toLowerCase(Locale.ROOT);
                    boolean ok=true;for(String term:terms)if(!key.contains(term)){ok=false;break;}
                    if(ok&&shown.add(e))matches.add(e);
                }
                if(matches.isEmpty())continue;
                if(searching&&family!=s.tab){family=s.tab;rows.add(new Line(TITLES[family],true,null));}
                if(!s.group.isEmpty())rows.add(new Line(s.group,!searching,null));
                for(int i=0;i<matches.size();i+=cols)rows.add(new Line("",false,matches.subList(i,Math.min(matches.size(),i+cols))));
            }
            if(failed&&(tab==PINE||searching))rows.add(new Line("Pine Tools could not load. Other tools are available.",false,null));
            if(rows.isEmpty())rows.add(new Line("No matching tools",false,null));
        }
        int position(String id){
            if(id.isEmpty())return -1;
            for(int i=0;i<rows.size();i++){
                Line line=rows.get(i);
                if(line.entries==null){if(line.title.equals(id))return i;}
                else for(Entry e:line.entries)if(e.title.equals(id))return i;
            }
            return -1;
        }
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
                view.setText(r.title);view.setTag(r.title);view.setTextSize(r.major?20:15);
                view.setTextColor(r.major?a.ink:a.muted);view.setAccessibilityHeading(true);
                view.setPadding(a.dp(2),a.dp(p==0?4:r.major?14:6),a.dp(2),a.dp(9));return view;
            }
            LinearLayout line=convert instanceof LinearLayout?(LinearLayout)convert:a.box(true);
            line.setTag(r.entries.get(0).title);line.removeAllViews();line.setGravity(Gravity.TOP);
            line.setPadding(0,0,0,a.dp(9));
            for(int j=0;j<cols;j++){
                if(j>0)a.gap(line,9);
                if(j>=r.entries.size()){line.addView(new Space(a),a.weight());continue;}
                Entry entry=r.entries.get(j);
                LinearLayout tile=a.box(false);tile.setBackground(a.round(a.panel,19));
                a.pad(tile,12,11);tile.setMinimumHeight(a.dp(90));
                LinearLayout head=a.box(true);FrameLayout icon=new FrameLayout(a);icon.setBackground(a.round(entry.color,12));
                icon.addView(new Glyph(a,entry.glyph,Color.WHITE),new FrameLayout.LayoutParams(a.dp(23),a.dp(23),Gravity.CENTER));
                head.addView(icon,a.dp(35),a.dp(35));head.addView(new Space(a),a.weight());head.addView(new Glyph(a,14,a.muted),a.dp(15),a.dp(15));
                tile.addView(head,MATCH_PARENT,WRAP_CONTENT);a.gap(tile,8);
                TextView label=a.text(entry.title,15,a.ink,false);label.setMinLines(2);
                label.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
                tile.addView(label,MATCH_PARENT,WRAP_CONTENT);a.tap(tile,()->launch(entry));
                tile.setOnLongClickListener(v->{hideKeyboard();ToolHelp.show(a,entry.title,entry.help,entry.color,()->launch(entry));return true;});
                line.addView(tile,a.weight());
            }
            return line;
        }
    }
}
