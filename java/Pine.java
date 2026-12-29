// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.content.Intent;

final class Pine {
    static void open(Main a,int index) {
        a.startActivity(intent(a,index));
    }
    static Intent intent(Main a,int index) {
        return new Intent(a, PineActivity.class).putExtra("pine_index",index).putExtra("bg",a.bg)
                .putExtra("panel",a.panel).putExtra("soft",a.soft).putExtra("ink",a.ink)
                .putExtra("muted",a.muted).putExtra("accent",a.accent);
    }
}
