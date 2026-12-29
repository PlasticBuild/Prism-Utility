// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.app.AlertDialog;
import android.graphics.Color;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import com.plasticbuild.prism.Dashboard.Entry;
import com.plasticbuild.prism.HomeGroups.Group;
import com.plasticbuild.prism.HomeDragList.Item;
import java.util.*;
import static android.view.ViewGroup.LayoutParams.*;

/** Home editing shares the real grid. The searchable picker has its own cancellable selection. */
final class HomeEditor implements HomeDragList.Moves {
    private final Main a;
    private final Dashboard page;
    private final Map<String,Entry> catalog;
    private final TextView title,edit;
    private final LinearLayout toolbar;
    private final int controls;
    private View picker;
    private HomeGroups groups;
    final HomeDragList list;
    boolean active;

    HomeEditor(Main a,Dashboard page,TextView heading,Map<String,Entry> catalog){
        this.a=a;this.page=page;this.catalog=catalog;title=heading;
        list=new HomeDragList(a,this);
        controls=page.getChildCount();
        var header=(LinearLayout)heading.getParent();
        edit=a.button("Edit Home",false,()->mode(!active));
        edit.setTextSize(14);edit.setMinHeight(a.dp(44));a.pad(edit,14,9);
        edit.setContentDescription("Edit Home");
        header.addView(edit,1);header.addView(new Space(a),2,new LinearLayout.LayoutParams(a.dp(9),a.dp(1)));
        toolbar=a.box(false);
        var actions=a.box(true);
        actions.addView(a.button("Edit Essentials",false,()->pick(false)),a.weight());
        a.gap(actions,8);
        actions.addView(a.button("Reset",false,this::confirmReset));
        toolbar.addView(actions,MATCH_PARENT,WRAP_CONTENT);
        var tip=a.text("Drag a handle to reorder, or tap it for options.",14,a.muted,false);
        a.pad(tip,3,8);toolbar.addView(tip,MATCH_PARENT,WRAP_CONTENT);
        toolbar.setVisibility(View.GONE);page.addView(toolbar,MATCH_PARENT,WRAP_CONTENT);
        searchChanged(!a.homeQuery.isBlank());
    }
    void searchChanged(boolean searching){edit.setVisibility(searching?View.GONE:View.VISIBLE);}
    void restore(){
        if(a.homeQuery.isEmpty()&&a.catalogPositions.getBoolean("editingHome")){
            mode(true);
            if(a.catalogPositions.containsKey("essDraft"))pick(true);
        }
    }
    void leave(){
        a.catalogPositions.remove("editingHome");clearDraft();
    }
    private void mode(boolean enabled){
        active=enabled;
        a.catalogPositions.putBoolean("editingHome",enabled);
        for(int i=0;i<controls;i++)page.getChildAt(i).setVisibility(enabled?View.GONE:View.VISIBLE);
        toolbar.setVisibility(enabled?View.VISIBLE:View.GONE);
        edit.setText(enabled?"Done":"Edit Home");edit.setContentDescription(edit.getText());
        edit.setBackground(a.round(enabled?a.accent:a.soft,22));
        edit.setTextColor(enabled?Appearance.onAccent(a.accent):a.accent);
        list.handles=enabled;
        page.pinsChanged();
    }
    boolean back(){
        if(picker!=null){closePicker();return true;}
        if(active){mode(false);return true;}
        return false;
    }
    void bind(HomeGroups groups){this.groups=groups;}
    View heading(Group g){
        var row=a.box(true);a.pad(row,1,5);
        var text=a.text(g.title,19,a.ink,true);text.setAccessibilityHeading(true);
        row.addView(text,a.weight());row.setTag(g.title);
        row.addView(list.grip(new Item(null,g.key(),g.title),row),a.dp(48),a.dp(44));
        return row;
    }
    void tile(LinearLayout tile,LinearLayout head,Entry e){
        Item item=new Item(groups.group(e),e.id(),e.title());
        a.tap(tile,()->options(item));
        head.addView(list.grip(item,tile),a.dp(42),a.dp(44));
    }
    @Override public void drop(Item source,Item target){
        if(source.group()!=target.group())return;
        move(source,groups.ids(source.group()).indexOf(target.id()));
    }
    private void move(Item item,int index){
        groups.move(item.group(),item.id(),index);
        page.pinsChanged();
        list.announceForAccessibility(item.label()+" moved to position "+(index+1));
    }
    @Override public void options(Item item){
        List<String> ids=groups.ids(item.group());
        int here=ids.indexOf(item.id());
        List<String> labels=new ArrayList<>();
        List<Runnable> actions=new ArrayList<>();
        if(here>1){labels.add("Move to first");actions.add(()->move(item,0));}
        if(here>0){labels.add("Move earlier");actions.add(()->move(item,here-1));}
        if(here+1<ids.size()){labels.add("Move later");actions.add(()->move(item,here+1));}
        if(here+2<ids.size()){labels.add("Move to last");actions.add(()->move(item,ids.size()-1));}
        if(item.group()==Group.ESSENTIALS){
            labels.add("Remove from Essentials");
            actions.add(()->{ids.remove(item.id());groups.choose(ids);page.pinsChanged();});
        }else if(item.group()!=null){
            labels.add(item.group()==Group.PINNED?"Move from pinned to Essentials":"Add to Essentials");
            actions.add(()->{
                var chosen=groups.ids(Group.ESSENTIALS);chosen.add(item.id());groups.choose(chosen);page.pinsChanged();
            });
        }
        a.choose(item.label(),labels.toArray(new String[0]),i->actions.get(i).run());
    }
    private void confirmReset(){
        AlertDialog dialog=new AlertDialog.Builder(a).setTitle("Reset Home?")
            .setMessage("Restore the default Essentials and order. Your pins and usage history will stay.")
            .setNegativeButton("Cancel",null).setPositiveButton("Reset",(d,k)->{
                groups.reset();page.pinsChanged();page.toTop();
            }).create();
        a.choiceDialog=dialog;
        dialog.setOnDismissListener(d->{if(a.choiceDialog==dialog)a.choiceDialog=null;});dialog.show();
    }

    private void pick(boolean restore){
        var draft=restore?a.catalogPositions.getStringArrayList("essDraft"):null;
        var selection=new LinkedHashSet<String>(draft!=null?draft:groups.ids(Group.ESSENTIALS));
        var content=a.box(false);picker=content;
        var search=new EditText(a);
        search.setHint("Find a tool");search.setContentDescription("Find a tool");search.setSingleLine();
        search.setTextSize(16);search.setTextColor(a.ink);search.setHintTextColor(a.muted);
        search.setBackground(a.round(a.panel,20));a.pad(search,16,9);search.setMinHeight(a.dp(48));
        search.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        content.addView(search,MATCH_PARENT,WRAP_CONTENT);
        var options=a.box(true);a.pad(options,0,7);
        var count=a.text("",14,a.muted,true);a.pad(count,4,4);options.addView(count,a.weight());
        options.addView(a.button("Cancel",false,this::closePicker));a.gap(options,8);
        options.addView(a.button("Apply",true,()->{groups.choose(selection);closePicker();page.pinsChanged();}));
        content.addView(options,MATCH_PARENT,WRAP_CONTENT);
        var grid=new GridView(a);grid.setNumColumns(Math.max(1,Math.min(4,a.contentWidth()/340)));
        grid.setHorizontalSpacing(a.dp(8));grid.setVerticalSpacing(a.dp(7));grid.setSelector(android.R.color.transparent);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        var empty=a.text("No matching tools",16,a.muted,false);
        content.addView(empty,MATCH_PARENT,WRAP_CONTENT);grid.setEmptyView(empty);a.flex(content,grid);
        var all=new ArrayList<>(catalog.values());
        all.sort(Comparator.<Entry,Boolean>comparing(e->!selection.contains(e.id()))
            .thenComparing(Entry::title,String.CASE_INSENSITIVE_ORDER));
        var matches=new ArrayList<Entry>();
        class PickerAdapter extends BaseAdapter {
            void save(){
                count.setText(selection.size()+" selected");
                a.catalogPositions.putStringArrayList("essDraft",new ArrayList<>(selection));
            }
            void filter(String query){
                a.catalogPositions.putString("essFilter",query);
                matches.clear();String[] words=query.trim().toLowerCase(Locale.ROOT).split("\\s+");
                outer:for(Entry e:all){
                    String key=(e.title()+" "+e.keywords()).toLowerCase(Locale.ROOT);
                    for(String word:words)if(!key.contains(word))continue outer;
                    matches.add(e);
                }
                notifyDataSetChanged();grid.setSelection(0);
            }
            public int getCount(){return matches.size();}
            public Entry getItem(int i){return matches.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int i,View old,ViewGroup parent){
                Entry e=getItem(i);
                var holder=new FrameLayout(a);
                var row=a.box(true);holder.addView(row,MATCH_PARENT,WRAP_CONTENT);a.pad(row,12,10);
                row.setMinimumHeight(a.dp(60));
                var icon=new FrameLayout(a);icon.setBackground(a.round(e.color(),12));
                icon.addView(new Glyph(a,e.glyph(),Color.WHITE),new FrameLayout.LayoutParams(a.dp(22),a.dp(22),Gravity.CENTER));
                row.addView(icon,a.dp(34),a.dp(34));a.gap(row,12);
                boolean on=selection.contains(e.id());
                boolean pinned=ToolUsage.pinned(a,e.id())>0;
                row.setSelected(on);row.setContentDescription(e.title());
                String note=pinned?(on?"Moves from pinned to Essentials":"Pinned · selecting moves it here"):"";
                row.setStateDescription((on?"Selected":"Not selected")+(pinned?", "+note:""));
                var label=a.box(false);label.addView(a.text(e.title(),15,a.ink,true));
                if(pinned)label.addView(a.text(note,12,a.muted,false));
                row.addView(label,a.weight());a.gap(row,8);
                row.setBackground(a.round(on?Appearance.mix(a.panel,a.accent,.16f):a.panel,16));
                var mark=a.text(on?"✓":"+",19,on?Appearance.onAccent(a.accent):a.accent,true);
                mark.setGravity(Gravity.CENTER);mark.setBackground(a.round(on?a.accent:a.soft,16));
                row.addView(mark,a.dp(30),a.dp(30));
                a.tap(row,()->{
                    if(!selection.remove(e.id()))selection.add(e.id());
                    save();notifyDataSetChanged();
                });
                return holder;
            }
        }
        var adapter=new PickerAdapter();grid.setAdapter(adapter);adapter.save();
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(Editable s){adapter.filter(s.toString());}
        });
        search.setText(restore?a.catalogPositions.getString("essFilter",""):"");search.setSelection(search.length());
        edit.setVisibility(View.GONE);title.setText("Essentials");
        toolbar.setVisibility(View.GONE);list.setVisibility(View.GONE);
        a.flex(page,content);page.requestFocus();
    }
    private void clearDraft(){
        a.catalogPositions.remove("essDraft");a.catalogPositions.remove("essFilter");
    }
    private void closePicker(){
        var imm=a.getSystemService(InputMethodManager.class);
        if(imm!=null)imm.hideSoftInputFromWindow(page.getWindowToken(),0);
        page.removeView(picker);picker=null;clearDraft();
        title.setText("Home");edit.setVisibility(View.VISIBLE);
        toolbar.setVisibility(View.VISIBLE);list.setVisibility(View.VISIBLE);page.requestFocus();
    }
}
