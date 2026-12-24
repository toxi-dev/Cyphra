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
    static final String COLOR_END=Appearance.PREFIX+"home-color-end";
    static final String COLOR_MODE=Appearance.PREFIX+"home-color-mode";
    static final String COLOR_DIRECTION=Appearance.PREFIX+"home-color-direction";
    static final String COLOR_BLEND=Appearance.PREFIX+"home-color-blend";
    static final String[] DIRECTIONS={"Diagonal","Top to bottom","Left to right","Reverse diagonal"};
    static final GradientDrawable.Orientation[] ORIENTATIONS={
        GradientDrawable.Orientation.TL_BR,GradientDrawable.Orientation.TOP_BOTTOM,
        GradientDrawable.Orientation.LEFT_RIGHT,GradientDrawable.Orientation.TR_BL};
    static String pref(BrowserStore store,String key,String fallback){
        try{return store.stringPref(key,fallback);}catch(ClassCastException ignored){return fallback;}
    }
    static int number(BrowserStore store,String key,int fallback,int max){
        try{return Math.max(0,Math.min(max,Integer.parseInt(pref(store,key,""+fallback))));}
        catch(NumberFormatException ignored){return fallback;}
    }
    static int tint(int base,int chosen){return tint(base,chosen,25);}
    static int tint(int base,int chosen,int strength){
        int n=Math.max(10,Math.min(30,strength)),m=100-n;
        return Color.rgb((Color.red(base)*m+Color.red(chosen)*n)/100,
                         (Color.green(base)*m+Color.green(chosen)*n)/100,
                         (Color.blue(base)*m+Color.blue(chosen)*n)/100);
    }
    static Drawable finish(int base,String first,String second,boolean gradient,int direction,int strength){
        int a=tint(base,Color.parseColor(first),strength);
        if(!gradient||normalizeColor(second).isEmpty())return new ColorDrawable(a);
        int b=tint(base,Color.parseColor(second),strength);
        return new GradientDrawable(ORIENTATIONS[Math.max(0,Math.min(ORIENTATIONS.length-1,direction))],new int[]{a,b});
    }
    static Drawable background(BrowserStore store,int accent,int ink,int base,float density){
        String chosen=pickedColor(store);
        if(!chosen.isEmpty())return finish(base,chosen,normalizeColor(pref(store,COLOR_END,"")),
            "gradient".equals(pref(store,COLOR_MODE,"solid")),number(store,COLOR_DIRECTION,0,DIRECTIONS.length-1),
            10+number(store,COLOR_BLEND,15,20));
        switch(BACKGROUND.index(store)){
            case 1:
                // Previous transparent centre left an almost invisible aurora.
                // Blend against the actual theme; contrast remains bounded.
                return new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{tint(base,accent,23),base,tint(base,accent,12)});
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
