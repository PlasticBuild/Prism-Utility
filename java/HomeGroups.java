// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.content.SharedPreferences;
import com.plasticbuild.prism.Dashboard.Entry;
import java.util.*;

/** Each shortcut has one Home position. Manual ordering never edits the usage counters. */
final class HomeGroups {
    enum Group {
        PINNED("Pinned tools","Long-press any tool to pin it here."),
        FREQUENT("Frequently used","Tools you use often appear here."),
        RECENT("Recently used","Open a tool to see it here."),
        ESSENTIALS("Essentials","Choose tools in Edit Home.");
        final String title,empty;
        Group(String name,String empty){title=name;this.empty=empty;}
        String key(){return name().toLowerCase(Locale.ROOT);}
    }
    private static final List<String> DEFAULTS=List.of("vedit","aedit","photo-edit","prism-editor.html","convert",
        "photo-convert","extract","merge-pdf.html","photo-combine","acut","split-pdf.html","compress",
        "audio","join","photo-compress","edit-pdf-text.html");
    private final SharedPreferences prefs;
    private final Main a;
    final List<Group> order=new ArrayList<>(Arrays.asList(Group.values()));
    private final EnumMap<Group,List<Entry>> groups=new EnumMap<>(Group.class);
    private final Map<String,Group> membership=new HashMap<>();

    HomeGroups(Main a,Map<String,Entry> catalog,int cols){
        this.a=a;
        prefs=a.getSharedPreferences("prism_home",0);
        for(Group g:order)groups.put(g,new ArrayList<>());
        var pins=tools(Group.PINNED);
        var ranked=tools(Group.FREQUENT);
        var recent=tools(Group.RECENT);
        var essentials=tools(Group.ESSENTIALS);
        var usage=new ToolUsage(a);
        boolean custom=prefs.contains(Group.ESSENTIALS.key());
        var chosen=new LinkedHashSet<>(saved(Group.ESSENTIALS.key()));
        for(Entry e:catalog.values()){
            if(usage.pinned(e.id())>0)pins.add(e);
            else if(chosen.contains(e.id()))essentials.add(e);
            else if(usage.count(e.id())>=2)ranked.add(e);
            else if(usage.count(e.id())>0)recent.add(e);
        }
        pins.sort(Comparator.comparingLong(e->usage.pinned(e.id())));
        Comparator<Entry> newest=Comparator.<Entry>comparingLong(e->usage.last(e.id())).reversed();
        ranked.sort(Comparator.<Entry>comparingInt(e->usage.count(e.id())).reversed().thenComparing(newest));
        int limit=Math.max(3,Math.min(6,cols));
        if(ranked.size()>limit){
            recent.addAll(ranked.subList(limit,ranked.size()));ranked.subList(limit,ranked.size()).clear();
        }
        recent.sort(newest);recent.subList(Math.min(limit,recent.size()),recent.size()).clear();
        if(!custom)for(String id:DEFAULTS){
            Entry e=catalog.get(id);
            if(e!=null&&!pins.contains(e)&&!ranked.contains(e)&&!recent.contains(e))essentials.add(e);
            if(essentials.size()==6)break;
        }
        var sections=saved("sections");
        order.sort(Comparator.comparingInt(g->rank(sections,g.key())));
        for(Group g:order){
            var ids=saved(g.key());
            if(!ids.isEmpty())tools(g).sort(Comparator.comparingInt(e->rank(ids,e.id())));
            for(Entry e:tools(g))membership.put(e.id(),g);
        }
    }
    private List<String> saved(String key){
        String value=prefs.getString(key,"");
        return value.isEmpty()?List.of():Arrays.asList(value.split(","));
    }
    private static int rank(List<String> ids,String id){
        int i=ids.indexOf(id);return i<0?Integer.MAX_VALUE:i;
    }
    List<Entry> tools(Group g){return groups.get(g);}
    Group group(Entry e){return membership.get(e.id());}
    List<String> ids(Group group){
        var ids=new ArrayList<String>();
        if(group==null){for(Group g:order)ids.add(g.key());}
        else for(Entry e:tools(group))ids.add(e.id());
        return ids;
    }
    void move(Group group,String id,int target){
        List<String> ids=ids(group);
        int from=ids.indexOf(id);
        if(from<0||target<0||target>=ids.size()||target==from)return;
        ids.add(target,ids.remove(from));
        prefs.edit().putString(group==null?"sections":group.key(),String.join(",",ids)).apply();
    }
    void choose(Collection<String> chosen){
        for(String id:chosen)if(ToolUsage.pinned(a,id)>0)ToolUsage.pin(a,id,false);
        prefs.edit().putString(Group.ESSENTIALS.key(),String.join(",",chosen)).apply();
    }
    void reset(){prefs.edit().clear().apply();}
}
