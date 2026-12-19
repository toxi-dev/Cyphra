/* MPL-2.0 */
package org.cyphra.browser;

import android.graphics.*;
import android.graphics.drawable.*;

enum HomeStyle {
    BACKGROUND("Home background","home-background",new String[]{"solid","aurora","dots"},new String[]{"Solid","Aurora","Dot grid"}),
    SPACING("Home spacing","home-spacing",new String[]{"standard","compact","relaxed"},new String[]{"Standard","Compact","Relaxed"}),
    WIDTH("Home content width","home-width",new String[]{"standard","narrow","wide"},new String[]{"Standard","Narrow","Wide"}),
    LINKS("Quick link layout","home-links",new String[]{"cards","tiles","compact"},new String[]{"Cards","Tiles","Compact list"});

    final String title,key;
    final String[] ids,labels;
    HomeStyle(String title,String key,String[] ids,String[] labels){
        this.title=title;this.key=key;this.ids=ids;this.labels=labels;
    }
    int index(BrowserStore store){
        try {
            String id=store.stringPref(Appearance.PREFIX+key,ids[0]);
            for(int i=0;i<ids.length;i++)if(ids[i].equals(id))return i;
        } catch(ClassCastException ignored) {}
        return 0;
    }
    static final String COLOR=Appearance.PREFIX+"home-color";
    static int sectionSpacing(BrowserStore store){return new int[]{0,0,10}[SPACING.index(store)];}
    static int homeWidth(BrowserStore store){return new int[]{600,480,780}[WIDTH.index(store)];}
    static String normalizeColor(String value){
        String hex=value.trim();
        if(hex.startsWith("#"))hex=hex.substring(1);
        return hex.matches("[0-9a-fA-F]{6}")?"#"+hex.toUpperCase(java.util.Locale.ROOT):"";
    }
    static String pickedColor(BrowserStore store){
        try{return normalizeColor(store.stringPref(COLOR,""));}catch(ClassCastException ignored){return "";}
    }
    static int tint(int base,int chosen){
        return Color.rgb((Color.red(base)*3+Color.red(chosen))/4,
                         (Color.green(base)*3+Color.green(chosen))/4,
                         (Color.blue(base)*3+Color.blue(chosen))/4);
    }
    static Drawable background(BrowserStore store,int accent,int ink,int base,float density){
        String chosen=pickedColor(store);
        if(!chosen.isEmpty())return new ColorDrawable(tint(base,Color.parseColor(chosen)));
        switch(BACKGROUND.index(store)){
            case 1:
                int tint=accent&0xffffff;
                return new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0x22000000|tint,tint,0x14000000|tint});
            case 2:
                Paint dots=new Paint(Paint.ANTI_ALIAS_FLAG);
                dots.setColor(ink);
                dots.setAlpha(36);
                int step=Math.max(1,Math.round(20*density));
                Bitmap tile=Bitmap.createBitmap(step,step,Bitmap.Config.ARGB_8888);
                new Canvas(tile).drawCircle(step/2f,step/2f,density,dots);
                BitmapDrawable pattern=new BitmapDrawable(android.content.res.Resources.getSystem(),tile);
                pattern.setTileModeXY(Shader.TileMode.REPEAT,Shader.TileMode.REPEAT);
                return pattern;
            default:return null;
        }
    }
}
