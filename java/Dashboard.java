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
import java.util.function.Consumer;
import static android.view.ViewGroup.LayoutParams.*;

/** Each tab has its own scroll position. A search can find a tool on any tab. */
final class Dashboard extends LinearLayout {
    static final String[] TITLES={"Home","Video Tools","Audio Tools","Photo Tools","PDF Editing","Utilities","Files"};
    private static final String[] LABELS={"Home","Video","Audio","Photos","PDF","Utilities","Files"};
    private static final int[] ICONS={11,6,8,25,24,23,12};
    static final int HOME=0, VIDEO=1, AUDIO=2, PHOTOS=3, PDF=4, UTILITIES=5, FILES=6;
    private HorizontalScrollView filters;
    private String filter="";
    private final ArrayList<TextView> choices=new ArrayList<>();
    private final Main a;
    private final int tab;
    private final ListView list;
    private final EditText search;
    private final CatalogAdapter adapter;
    private final ArrayList<Section> sections=new ArrayList<>();
    private final LinkedHashMap<String,Entry> catalog=new LinkedHashMap<>();
    private record Entry(String id,String title,String keywords,int glyph,int color,ToolHelp.Info help,Runnable launch){}
    private record Section(int tab,String group,List<Entry> tools){}
    private record Line(String title,boolean major,List<Entry> entries){}
    private boolean failed;

    static View navigation(Main a){
        int current=a.page==1?FILES:a.catalogTab;
        boolean expanded=!a.rail&&a.contentWidth()>=900 && a.getResources().getConfiguration().fontScale<=1.25f;
        boolean compact=!a.rail&&a.contentWidth()<48*LABELS.length+8;
        LinearLayout nav=a.box(!a.rail);
        if(a.rail)nav.setGravity(Gravity.CENTER_HORIZONTAL|Gravity.CENTER_VERTICAL);
        nav.setBackgroundColor(a.panel);a.pad(nav,expanded?12:4,6);
        for(int i=0;i<LABELS.length;i++){
            final int destination=i;
            boolean active=i==current;
            int tint=active?a.accent:a.muted;
            LinearLayout item=a.box(expanded);item.setGravity(Gravity.CENTER);
            item.setMinimumHeight(a.dp(a.rail?68:expanded?48:52));
            item.setSelected(active);item.setContentDescription(TITLES[i]);
            FrameLayout icon=new FrameLayout(a);
            icon.addView(new Glyph(a,ICONS[i],tint),new FrameLayout.LayoutParams(a.dp(23),a.dp(23),Gravity.CENTER));
            if(active)(expanded?item:icon).setBackground(a.round(Appearance.mix(a.panel,a.accent,a.light?.13f:.22f),24));
            item.addView(icon,a.dp(a.rail?56:expanded?28:Math.max(35,Math.min(54,(a.contentWidth()-8)/LABELS.length-6))),a.dp(a.rail?36:30));
            a.gap(item,expanded?7:3);
            TextView caption=a.text(LABELS[i],expanded?14:a.rail?13:12,active?a.ink:a.muted,active);
            caption.setGravity(Gravity.CENTER);caption.setSingleLine();caption.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            caption.setAutoSizeTextTypeUniformWithConfiguration(9,expanded?14:a.rail?13:12,1,android.util.TypedValue.COMPLEX_UNIT_SP);
            caption.setEllipsize(android.text.TextUtils.TruncateAt.END);
            item.addView(caption,expanded?WRAP_CONTENT:MATCH_PARENT,a.dp(expanded?26:20));
            a.tap(item,()->a.selectTab(destination));
            if(a.rail)nav.addView(item,MATCH_PARENT,a.dp(76));
            else if(compact)nav.addView(item,a.dp(50),WRAP_CONTENT);
            else nav.addView(item,a.weight());
        }
        if(compact){
            HorizontalScrollView strip=new HorizontalScrollView(a);
            strip.setHorizontalScrollBarEnabled(false);strip.setBackgroundColor(a.panel);
            strip.addView(nav,WRAP_CONTENT,WRAP_CONTENT);
            strip.post(()->{
                View selected=nav.getChildAt(current);
                strip.scrollTo(selected.getLeft()-(strip.getWidth()-selected.getWidth())/2,0);
            });
            return strip;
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
        makeSections();
        if(tab!=HOME)buildFilters();
        list=new ListView(a);list.setDivider(null);list.setDividerHeight(0);list.setClipToPadding(false);
        list.setPadding(0,0,0,a.dp(22));list.setItemsCanFocus(true);
        list.setCacheColorHint(Color.TRANSPARENT);list.setSelector(android.R.color.transparent);
        addView(list,new LayoutParams(MATCH_PARENT,0,1));
        for(Section section:sections)for(Entry e:section.tools)catalog.putIfAbsent(e.id,e);
        // AV1 is an additional shortcut in the Files picker. It can be pinned too.
        catalog.put("av1",new Entry("av1","Convert to AV1","",0,ToolColors.AV1,ToolHelp.media(11),()->{
            a.reset("convert");a.av1Profile();a.go(3);a.pick("sources");
        }));
        adapter=new CatalogAdapter();list.setAdapter(adapter);
        list.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(r-l>0&&r-l!=or-ol)list.post(()->{
                if(list.isAttachedToWindow())adapter.resize(list.getWidth()/getResources().getDisplayMetrics().density);
            });
        });
        restorePosition();heading.setText(adapter.searching?"Search results":TITLES[tab]);
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(Editable s){
                if(!adapter.searching)rememberPosition();
                clear.setVisibility(s.length()>0?VISIBLE:GONE);
                a.homeQuery=s.toString();adapter.rebuild();adapter.notifyDataSetChanged();
                updateFilters();
                heading.setText(adapter.searching?"Search results":TITLES[tab]);
                if(adapter.searching)list.setSelection(0);else restorePosition();
            }
        });
        search.setOnEditorActionListener((v,id,event)->{hideKeyboard();return true;});
        requestFocus();
    }

    static void styleChip(Main a,TextView button,boolean active){
        button.setSelected(active);
        button.setMinWidth(a.dp(54));button.setMinHeight(a.dp(43));
        button.setGravity(Gravity.CENTER);button.setSingleLine();a.pad(button,15,8);
        button.setTextColor(active?Appearance.onAccent(a.accent):a.ink);
        button.setBackground(a.round(active?a.accent:a.panel,22));
    }

    // Filters narrow a page in place. A global search temporarily supersedes the page filter.
    private void buildFilters(){
        ArrayList<String> labels=new ArrayList<>();labels.add("All");
        for(Section s:sections)if(s.tab==tab&&!s.group.isEmpty())labels.add(s.group);
        if(labels.size()==1)return;
        String saved=a.catalogPositions.getString("filter"+tab,"");
        if(labels.contains(saved))filter=saved;
        filters=new HorizontalScrollView(a);
        filters.setContentDescription("Tool categories");filters.setHorizontalScrollBarEnabled(false);
        LinearLayout strip=a.box(true);
        for(String label:labels){
            String value=label.equals("All")?"":label;
            TextView button=a.text(label,14,a.muted,true);
            button.setTag(value);
            if(!choices.isEmpty())a.gap(strip,7);
            choices.add(button);a.tap(button,()->applyFilter(value));strip.addView(button,WRAP_CONTENT,WRAP_CONTENT);
        }
        filters.addView(strip,WRAP_CONTENT,WRAP_CONTENT);
        filters.setPadding(0,0,0,a.dp(8));
        addView(filters,MATCH_PARENT,WRAP_CONTENT);updateFilters();
    }
    private void updateFilters(){
        if(filters==null)return;
        filters.setVisibility(a.homeQuery.isBlank()?VISIBLE:GONE);
        for(TextView button:choices){
            boolean active=filter.equals(button.getTag());
            styleChip(a,button,active);
            if(active&&filters.getVisibility()==VISIBLE)filters.post(()->{
                if(filters.isAttachedToWindow()&&button.isSelected())
                    filters.scrollTo(button.getLeft()-(filters.getWidth()-button.getWidth())/2,0);
            });
        }
    }
    private void applyFilter(String value){
        hideKeyboard();
        if(filter.equals(value)){toTop();return;}
        rememberPosition();filter=value;
        a.catalogPositions.putString("filter"+tab,value);
        updateFilters();adapter.rebuild();adapter.notifyDataSetChanged();restorePosition();
    }
    boolean clearFilter(){
        if(filter.isEmpty())return false;
        applyFilter("");return true;
    }
    private void hideKeyboard(){
        InputMethodManager ime=(InputMethodManager)a.getSystemService(Context.INPUT_METHOD_SERVICE);
        if(ime!=null)ime.hideSoftInputFromWindow(search.getWindowToken(),0);
        search.clearFocus();requestFocus();
    }
    void clearSearch(){hideKeyboard();search.setText("");}
    void toTop(){list.setSelection(0);}
    void pinsChanged(){
        if(tab==HOME&&!adapter.searching)adapter.rebuild();
        adapter.notifyDataSetChanged();
    }

    // Use the first tile's identity rather than a row number so a fold or resize
    // can pack a different number of columns without losing the user's place.
    private String key(){return adapter.searching?"search":"tab"+tab+filter;}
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
        return video?new ToolHelp.Info("Arrange clips on multiple tracks, layer video, add effects and mix sound before export.","Clip","Edited clip",6,1)
                :new ToolHelp.Info("Arrange and mix multiple audio tracks, trim clips, adjust the EQ and fade in or out.","Recording","Mixed audio",8,10);
    }
    static int pdfGlyph(String group){
        return switch(group){
            case "Annotate & sign" -> 28;
            case "Compress & repair" -> 5;
            case "Convert to PDF" -> 29;
            case "Convert from PDF" -> 30;
            case "Color & appearance" -> 31;
            case "Security & information" -> 32;
            default -> 24;
        };
    }
    static int pineGlyph(String group){
        return switch(group){
            case "Image editing","Image effects","Image analysis" -> 25;
            case "Generators","Random" -> 23;
            case "Files" -> 12;
            case "Code & data" -> 33;
            case "Numbers & dates" -> 34;
            case "Colors" -> 31;
            case "File tools" -> 12;
            default -> 26;
        };
    }
    private void makeSections(){
        for(int section=VIDEO;section<=AUDIO;section++){
            ArrayList<Entry> items=new ArrayList<>();
            boolean video=section==VIDEO;
            String editor=video?"vedit":"aedit";
            items.add(new Entry(editor,Main.label(editor),video?"multitrack timeline layers effects crop color filters trim exposure music":"multitrack timeline mix sound equalizer noise trim fades volume",
                    video?6:8,ToolColors.editor(video),editorHelp(video),()->a.openEditor(editor)));
            for(int n=section==VIDEO?0:7;n<(section==VIDEO?7:11);n++){
                final int i=n;
                items.add(new Entry(Main.tools[i],Main.labels[i],Main.tools[i],i,Main.colors[i],ToolHelp.media(i),()->{
                    a.reset(Main.tools[i]);a.go(3);a.pick("sources");
                }));
            }
            Map<String,List<Entry>> groups=new LinkedHashMap<>();
            for(Entry e:items){
                String category=switch(e.id){
                    case "convert","audio","extract","compress" -> "Convert";
                    case "speed","reverse" -> "Speed & motion";
                    default -> "Edit";
                };
                groups.computeIfAbsent(category,key->new ArrayList<>()).add(e);
            }
            for(var group:groups.entrySet())sections.add(new Section(section,group.getKey(),group.getValue()));
        }
        ArrayList<Entry> photo=new ArrayList<>();
        for(int n=0;n<PhotoActivity.TITLES.length;n++){
            int index=n;
            photo.add(new Entry(ToolUsage.photo(n),PhotoActivity.TITLES[n],PhotoActivity.KEYWORDS[n],25,PhotoActivity.COLORS[n],
                    PhotoActivity.help(n),()->a.startActivity(PhotoActivity.intent(a,index,null))));
        }
        sections.add(new Section(PHOTOS,"Essentials",photo));
        LinkedHashMap<String,List<Entry>> pdf=new LinkedHashMap<>();
        for(String[] row:PdfCatalog.TOOLS){
            String group=row[0];
            int icon=pdfGlyph(group);
            pdf.computeIfAbsent(group,key->new ArrayList<>()).add(new Entry(row[2],row[1],row[2],icon,ToolColors.badge(row[2]),ToolHelp.pdf(row),()->{
                a.startActivity(new Intent(a,PdfActivity.class).putExtra("path",row[2]));
            }));
        }
        pdf.forEach((key,value)->sections.add(new Section(PDF,key,value)));
        try {
            for(Pine.Group group:Pine.groups())
                sections.add(new Section(group.tab(),group.title(),utilities(a,group)));
            sections.sort(Comparator.comparingInt(Section::tab));
        }catch(RuntimeException|LinkageError e){
            android.util.Log.e("Prism","Pine catalog unavailable",e);
            failed=true;
        }
    }
    private static List<Entry> utilities(Main a,Pine.Group group){
        List<Entry> result=new ArrayList<>();
        for(Pine.Shortcut shortcut:group.items()){
            Utility u=shortcut.tool();
            String keywords="pine tools "+u.getOp().name().replace('_',' ');
            result.add(new Entry(shortcut.id(),u.getLabel(),keywords,pineGlyph(group.title()),
                    ToolColors.badge(shortcut.id()),ToolHelp.pine(u),()->Pine.open(a,shortcut.index())));
        }
        return result;
    }
    /** File operations share the exact same cards, help, identifiers and pin state as search. */
    static View fileTools(Main a,float availableDp){
        LinearLayout groupView=a.box(false);
        try{
            for(Pine.Group group:Pine.groups())if(group.tab()==FILES){
                List<Entry> tools=utilities(a,group);
                int columns=Math.min(tools.size(),columnCount(a,availableDp));
                Runnable render=new Runnable(){
                    @Override public void run(){
                        groupView.removeAllViews();
                        TextView heading=a.text(group.title(),20,a.ink,true);
                        heading.setAccessibilityHeading(true);a.pad(heading,2,9);
                        groupView.addView(heading,MATCH_PARENT,WRAP_CONTENT);
                        for(int i=0;i<tools.size();i+=columns){
                            List<Entry> row=tools.subList(i,Math.min(tools.size(),i+columns));
                            groupView.addView(shortcutRow(a,null,row,columns,e->{
                                ToolUsage.visit(a,e.id);e.launch.run();
                            },this),MATCH_PARENT,WRAP_CONTENT);
                        }
                    }
                };
                render.run();
            }
        }catch(RuntimeException|LinkageError e){
            android.util.Log.e("Prism","File utilities unavailable",e);
            groupView.addView(a.text("File tools could not load.",15,a.muted,false));
        }
        return groupView;
    }
    private void launch(Entry entry){
        hideKeyboard();
        ToolUsage.visit(a,entry.id);
        entry.launch.run();
        if(tab==HOME&&a.dashboard==this)pinsChanged();
    }
    private final class CatalogAdapter extends BaseAdapter {
        private final ArrayList<Line> rows=new ArrayList<>();
        private int cols=columnCount(a,a.contentWidth()-2*a.pad);
        private boolean searching;
        CatalogAdapter(){rebuild();}
        void resize(float availableDp){
            int count=columnCount(a,availableDp);
            if(count==cols)return;
            rememberPosition();cols=count;rebuild();notifyDataSetChanged();restorePosition();
        }
        private void tiles(List<Entry> entries){
            for(int i=0;i<entries.size();i+=cols)
                rows.add(new Line("",false,entries.subList(i,Math.min(entries.size(),i+cols))));
        }
        private void homeSection(String label,List<Entry> entries,String empty){
            if(entries.isEmpty()&&empty==null)return;
            rows.add(new Line(label,true,null));
            if(entries.isEmpty())rows.add(new Line(empty,false,null));
            else tiles(entries);
        }
        private void home(){
            ArrayList<Entry> pins=new ArrayList<>(),ranked=new ArrayList<>(),recent=new ArrayList<>(),essentials=new ArrayList<>();
            var usage=new ToolUsage(a);
            for(Entry e:catalog.values()){
                if(usage.pinned(e.id)>0)pins.add(e);
                else if(usage.count(e.id)>=2)ranked.add(e);
                else if(usage.count(e.id)>0)recent.add(e);
            }
            pins.sort(Comparator.comparingLong(e->usage.pinned(e.id)));
            Comparator<Entry> newest=Comparator.<Entry>comparingLong(e->usage.last(e.id)).reversed();
            ranked.sort(Comparator.<Entry>comparingInt(e->usage.count(e.id)).reversed().thenComparing(newest));
            int limit=Math.max(3,Math.min(6,cols));
            if(ranked.size()>limit){
                recent.addAll(ranked.subList(limit,ranked.size()));ranked.subList(limit,ranked.size()).clear();
            }
            recent.sort(newest);recent.subList(Math.min(limit,recent.size()),recent.size()).clear();
            // A promoted tool should not occupy a second slot in the six Essentials.
            for(String id:List.of("vedit","aedit","photo-edit","prism-editor.html","convert","photo-convert","extract",
                    "merge-pdf.html","photo-combine","acut","split-pdf.html","compress","audio","join","photo-compress","edit-pdf-text.html")){
                Entry e=catalog.get(id);
                if(e!=null&&!pins.contains(e)&&!ranked.contains(e)&&!recent.contains(e))essentials.add(e);
                if(essentials.size()==6)break;
            }
            homeSection("Pinned tools",pins,"Long-press any tool to pin it here.");
            homeSection("Frequently used",ranked,"Tools you use often appear here.");
            homeSection("Recently used",recent,"Open a tool to see it here.");
            homeSection("Essentials",essentials,"Your essentials are already shown above.");
        }
        void rebuild(){
            rows.clear();
            String query=a.homeQuery.trim().toLowerCase(Locale.ROOT);
            searching=!query.isEmpty();
            if(!searching&&tab==HOME){home();return;}
            // Keep the short media catalogs in a single compact grid in the All view.
            if(!searching&&filter.isEmpty()&&(tab==VIDEO||tab==AUDIO)){
                ArrayList<Entry> media=new ArrayList<>();
                for(Section s:sections)if(s.tab==tab)media.addAll(s.tools);
                tiles(media);return;
            }
            Set<String> shown=new HashSet<>();
            String[] terms=query.split("\\s+");
            int family=-1;
            for(Section s:sections){
                if(!searching&&(s.tab!=tab||!filter.isEmpty()&&!filter.equals(s.group)))continue;
                ArrayList<Entry> matches=new ArrayList<>();
                for(Entry e:s.tools){
                    if(!searching){if(shown.add(e.id))matches.add(e);continue;}
                    String key=(TITLES[s.tab]+" "+s.group+" "+e.title+" "+e.keywords).toLowerCase(Locale.ROOT);
                    boolean ok=true;for(String term:terms)if(!key.contains(term)){ok=false;break;}
                    if(ok&&shown.add(e.id))matches.add(e);
                }
                if(matches.isEmpty())continue;
                if(searching&&family!=s.tab){family=s.tab;rows.add(new Line(TITLES[family],true,null));}
                if(!s.group.isEmpty())rows.add(new Line(s.group,!searching,null));
                tiles(matches);
            }
            if(failed&&(tab==UTILITIES||tab==PHOTOS||searching))rows.add(new Line("Some utilities could not load.",false,null));
            if(rows.isEmpty())rows.add(new Line("No matching tools",false,null));
        }
        int position(String id){
            if(id.isEmpty())return -1;
            for(int i=0;i<rows.size();i++){
                Line line=rows.get(i);
                if(line.entries==null){if(line.title.equals(id))return i;}
                else for(Entry e:line.entries)if(e.id.equals(id))return i;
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
                view.setTextColor(r.major?a.ink:a.muted);view.setAccessibilityHeading(r.major||searching);
                view.setPadding(a.dp(2),a.dp(p==0?4:r.major?14:6),a.dp(2),a.dp(9));return view;
            }
            return shortcutRow(a,convert,r.entries,cols,Dashboard.this::launch,Dashboard.this::pinsChanged);
        }
    }
    private static int columnCount(Main a,float availableDp){
        float scale=Math.max(1f,Math.min(1.7f,a.getResources().getConfiguration().fontScale));
        float minWidth=Math.max(108,Math.min(126,availableDp/4f))*scale;
        return Math.max(1,(int)((availableDp+9)/(minWidth+9)));
    }
    private static LinearLayout shortcutRow(Main a,View convert,List<Entry> entries,int cols,
                                            Consumer<Entry> launch,Runnable pinsChanged){
        LinearLayout line=convert instanceof LinearLayout?(LinearLayout)convert:a.box(true);
        line.setTag(entries.get(0).id);line.removeAllViews();line.setGravity(Gravity.TOP);
        line.setPadding(0,0,0,a.dp(9));
        for(int j=0;j<cols;j++){
            LayoutParams cell=new LayoutParams(0,MATCH_PARENT,1);
            if(j>0)cell.setMarginStart(a.dp(9));
            if(j>=entries.size()){line.addView(new Space(a),cell);continue;}
            Entry entry=entries.get(j);
            LinearLayout tile=a.box(false);tile.setBackground(a.round(a.panel,19));
            a.pad(tile,12,11);tile.setMinimumHeight(a.dp(90));
            LinearLayout head=a.box(true);FrameLayout icon=new FrameLayout(a);icon.setBackground(a.round(entry.color,12));
            icon.addView(new Glyph(a,entry.glyph,Color.WHITE),new FrameLayout.LayoutParams(a.dp(23),a.dp(23),Gravity.CENTER));
            head.addView(icon,a.dp(35),a.dp(35));head.addView(new Space(a),a.weight());
            boolean pinned=ToolUsage.pinned(a,entry.id)>0;
            head.addView(new Glyph(a,pinned?22:14,pinned?a.accent:a.muted),a.dp(17),a.dp(17));
            if(pinned)tile.setStateDescription("Pinned to Home");
            tile.addView(head,MATCH_PARENT,WRAP_CONTENT);a.gap(tile,8);
            TextView label=a.text(entry.title,cols>=3&&a.contentWidth()<500?14:15,a.ink,false);label.setMinLines(2);
            label.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
            tile.addView(label,MATCH_PARENT,WRAP_CONTENT);a.tap(tile,()->launch.accept(entry));
            tile.setOnLongClickListener(v->{if(a.dashboard!=null)a.dashboard.hideKeyboard();ToolHelp.show(a,entry.id,entry.title,entry.help,entry.color,()->launch.accept(entry),pinsChanged);return true;});
            line.addView(tile,cell);
        }
        return line;
    }
}
