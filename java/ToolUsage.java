// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.content.Context;
import android.content.SharedPreferences;

/** Small, device-local Home history. Store only stable operation IDs, never input URIs. */
final class ToolUsage {
    private final SharedPreferences stats;
    ToolUsage(Context c){stats=prefs(c);}
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences("prism_tools",Context.MODE_PRIVATE);}
    static String photo(int index){
        return switch(index){
            case PhotoActivity.EDIT -> "photo-edit";
            case PhotoActivity.CONVERT -> "photo-convert";
            case PhotoActivity.COMBINE -> "photo-combine";
            case PhotoActivity.COMPRESS -> "photo-compress";
            default -> throw new IllegalArgumentException();
        };
    }
    static String pine(Utility tool){
        // File and text operations both have BASE64_ENCODE/DECODE.
        return (tool.getOp() instanceof AssistantFileUtilities.Operation?"FILE_":"")+tool.getOp().name();
    }
    int count(String id){return stats.getInt("uses."+id,0);}
    long last(String id){return stats.getLong("last."+id,0);}
    long pinned(String id){return stats.getLong("pin."+id,0);}
    static long pinned(Context c,String id){return prefs(c).getLong("pin."+id,0);}
    static void visit(Context c,String id){
        var p=prefs(c);
        long next=p.getLong("sequence",0)+1;
        p.edit().putLong("sequence",next).putLong("last."+id,next).putInt("uses."+id,p.getInt("uses."+id,0)+1).apply();
    }
    static void pin(Context c,String id,boolean saved){
        var p=prefs(c);
        if(saved){
            long next=p.getLong("sequence",0)+1;
            p.edit().putLong("sequence",next).putLong("pin."+id,next).apply();
        }else p.edit().remove("pin."+id).apply();
    }
}
