// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.content.Intent;
import java.util.*;

/** The catalog index is the editor's input, while operation IDs identify saved shortcuts. */
final class Pine {
    private Pine(){}
    record Shortcut(int index,Utility tool,String id){}
    record Group(int tab,String title,List<Shortcut> items){
        String heading(){
            return tab==Dashboard.PHOTOS?"Photos  ·  "+title:title;
        }
    }
    private static final class Catalog {
        static final List<Group> groups=build();
        private static List<Group> build(){
            Map<String,List<Shortcut>> byGroup=new LinkedHashMap<>();
            List<Utility> utilities=PineCatalog.INSTANCE.getTools();
            for(int i=0;i<utilities.size();i++){
                Utility u=utilities.get(i);
                byGroup.computeIfAbsent(u.getGroup(),key->new ArrayList<>())
                        .add(new Shortcut(i,u,ToolUsage.pine(u)));
            }
            List<Group> result=new ArrayList<>();
            byGroup.forEach((name,items)->{
                Utility first=items.get(0).tool;
                int tab=first.getImage()||name.equals("Colors")?Dashboard.PHOTOS:
                        first.getOp() instanceof AssistantFileUtilities.Operation?Dashboard.FILES:Dashboard.UTILITIES;
                result.add(new Group(tab,tab==Dashboard.FILES?"File tools":name,List.copyOf(items)));
            });
            List<String> order=List.of("Image editing","Image effects","Image analysis","Generators","Colors",
                    "Text","Lists","Code & data","Numbers & dates","Random","File tools");
            result.sort(Comparator.comparingInt(g->order.indexOf(g.title)));
            return List.copyOf(result);
        }
    }
    static List<Group> groups(){return Catalog.groups;}
    static void open(Main a,int index) {
        a.startActivity(intent(a,index));
    }
    static Intent intent(Main a,int index) {
        return new Intent(a, PineActivity.class).putExtra("pine_index",index).putExtra("bg",a.bg)
                .putExtra("panel",a.panel).putExtra("soft",a.soft).putExtra("ink",a.ink)
                .putExtra("muted",a.muted).putExtra("accent",a.accent);
    }
}
