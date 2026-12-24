/* This Source Code Form is subject to the Mozilla Public License, v. 2.0. */
package org.cyphra.browser;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.graphics.drawable.ColorDrawable;
import android.view.Window;
import android.view.WindowInsets;
import android.graphics.Typeface;
import android.view.Gravity;
import android.widget.*;
import org.json.*;
import java.util.*;

final class HomeStudio {
    static final List<String> SECTIONS=Collections.unmodifiableList(Arrays.asList("shortcuts","bookmarks","shields","weather","headlines"));
    private static final String PREFIX="home.studio.";
    static String preset(BrowserStore s){return s.stringPref(PREFIX+"preset","balanced");}
    static int columns(int width,boolean narrow,boolean tiles){
        if(narrow||width<360)return 1;
        return (width>=550?3:2)+(tiles?1:0);
    }
    static String layoutName(String id){
        switch(id){
            case "focused":return "Focused · links and bookmarks";
            case "dashboard":return "Briefing · widgets first";
            default:return "Balanced · links and cards";
        }
    }
    static void applyPreset(BrowserStore s,String desired){
        if(!Arrays.asList("focused","balanced","dashboard").contains(desired))return;
        boolean focused="focused".equals(desired);
        boolean briefing="dashboard".equals(desired);
        List<String> order=briefing?Arrays.asList("weather","headlines","shields","shortcuts","bookmarks"):SECTIONS;
        s.saveHomeLayout(edit->{
            edit.putString(PREFIX+"preset",desired)
                .putString(PREFIX+"order",String.join(",",order))
                .putBoolean(PREFIX+"shortcuts",true)
                .putBoolean(PREFIX+"bookmarks",true)
                .putString(Appearance.PREFIX+"home-links",focused?"compact":briefing?"tiles":"cards")
                .putBoolean(Appearance.PREFIX+"widget-ads",!focused)
                .putBoolean(Appearance.PREFIX+"home-bookmarks",true);
            // Layout changes never reactivate a provider the user hid.
            if(focused)edit.putBoolean(PREFIX+"weather",false).putBoolean(PREFIX+"headlines",false);
        });
    }
    static List<String> order(BrowserStore s){return normalize(s.stringPref(PREFIX+"order",""));}
    static List<String> normalize(String raw){
        LinkedHashSet<String> out=new LinkedHashSet<>();
        for(String n:raw.split(",")) if(SECTIONS.contains(n))out.add(n);
        out.addAll(SECTIONS);return new ArrayList<>(out);
    }
    static boolean visible(BrowserStore s,String key){
        boolean legacy=s.booleanPref(PREFIX+key,true);
        if("bookmarks".equals(key))return s.booleanPref(Appearance.PREFIX+"home-bookmarks",legacy);
        if("shields".equals(key))return s.booleanPref(Appearance.PREFIX+"widget-ads",legacy);
        return legacy;
    }
    static List<Link> links(BrowserStore s){
        ArrayList<Link> rows=new ArrayList<>();
        try{
            JSONArray a=new JSONArray(s.stringPref(PREFIX+"links","[]"));
            for(int i=0;i<Math.min(8,a.length());i++){
                JSONObject row=a.getJSONObject(i);
                Link n=link(row.optString("title"),row.optString("url"));if(n!=null)rows.add(n);
            }
        }catch(JSONException ignored){}
        return rows;
    }
    static final class Link{
        final String title,url; Link(String title,String url){this.title=title;this.url=url;}
    }
    static Link link(String label,String address){
        String name=HomeWidgetData.plain(label.trim(),48); if(name.isEmpty()||label.length()>90||address.length()>1500)return null;
        if(!BrowserStore.isWebURL(address))return null;
        try{
            java.net.URI u=new java.net.URI(address);
            if(u.getHost()==null||u.getUserInfo()!=null)return null;
            return new Link(name,address);
        }catch(Exception e){return null;}
    }
    static void save(BrowserStore s,List<Link> rows){
        JSONArray a=new JSONArray();
        for(Link l:rows)try{a.put(new JSONObject().put("title",l.title).put("url",l.url));}catch(JSONException ignored){}
        s.setStringPref(PREFIX+"links",a.toString());
    }
    static String label(String key){
        switch(key){case "shortcuts":return "Quick links";case "bookmarks":return "Bookmarks";case "shields":return "Ads blocked";case "weather":return "Weather";case "headlines":return "Headlines";default:return key;}
    }
    private String sectionStatus(String key){
        if(!visible(store,key))return "Hidden";
        if("weather".equals(key)){
            String city=store.stringPref(Appearance.PREFIX+"widget-city","");
            if(!AppearancePanel.validCity(city)||
                    !WeatherCredential.configured(store)&&HomeWidgetData.provider(store.stringPref(HomeWidgetData.PROVIDER,"")).isEmpty())
                return "Not configured";
        }
        if("headlines".equals(key)){
            if(HomeWidgetData.feedUri(store.stringPref(HomeWidgetData.FEED,""))==null)return "Not configured";
            if(!store.booleanPref(Appearance.PREFIX+"widget-news",false))return "Off in widget settings";
        }
        return "Shown";
    }
    private final Activity a;private final BrowserStore store;private final Appearance style;private final Runnable update,advanced;
    private final java.util.function.Consumer<Dialog> track;
    private final Runnable cancelFeeds;
    private boolean dirty;
    HomeStudio(Activity a,BrowserStore store,Appearance style,Runnable update,Runnable advanced,java.util.function.Consumer<Dialog> track,Runnable cancelFeeds){this.track=track;this.cancelFeeds=cancelFeeds;this.a=a;this.store=store;this.style=style;this.update=update;this.advanced=advanced;}
    private int dp(int n){return Math.round(n*a.getResources().getDisplayMetrics().density);}
    private LinearLayout col(){LinearLayout p=new LinearLayout(a);p.setOrientation(LinearLayout.VERTICAL);return p;}
    private TextView text(String title,int size,int color){
        TextView v=new TextView(a);v.setText(title);v.setTextColor(color);v.setTextSize(style.sp(size));style.markScaled(v);return v;
    }
    private void heading(LinearLayout p,String title){TextView v=text(title,17,style.text);v.setTypeface(Typeface.DEFAULT,Typeface.BOLD);v.setAccessibilityHeading(true);v.setPadding(0,dp(16),0,dp(5));p.addView(v);}
    private void row(LinearLayout p,String title,Runnable action){
        TextView v=text(title,15,style.text);v.setGravity(Gravity.CENTER_VERTICAL);v.setMinHeight(dp(48));v.setBackground(style.ripple());
        v.setFocusable(true);v.setOnClickListener(w->action.run());p.addView(v);
    }
    static void setVisible(BrowserStore store,String key,boolean shown){
        if(!SECTIONS.contains(key))return;
        store.saveHomeLayout(edit->{
            edit.putBoolean(PREFIX+key,shown);
            if("bookmarks".equals(key))edit.putBoolean(Appearance.PREFIX+"home-bookmarks",shown);
            if("shields".equals(key))edit.putBoolean(Appearance.PREFIX+"widget-ads",shown);
        });
    }
    static void move(BrowserStore store,String key,int delta){
        List<String> sections=order(store);
        int from=sections.indexOf(key),to=from+delta;
        if(from<0||to<0||to>=sections.size())return;
        Collections.swap(sections,from,to);
        store.setStringPref(PREFIX+"order",String.join(",",sections));
    }
    private void control(LinearLayout parent,String title,String description,boolean enabled,Runnable action){
        boolean toggle="Hide".equals(title)||"Show".equals(title);
        Button button=new Button(a);
        button.setAllCaps(false);
        button.setText(title);
        button.setContentDescription(toggle?title+" "+description:description);
        button.setTextSize(style.sp(toggle?15:21));style.markScaled(button);
        button.setTextColor(enabled?style.accentColor:style.muted);
        button.setEnabled(enabled);
        button.setBackground(style.ripple());
        button.setPadding(0,0,0,0);
        button.setMinHeight(dp(48));
        button.setOnClickListener(v->action.run());
        parent.addView(button,new LinearLayout.LayoutParams(0,-2,toggle?2:1));
    }
    private void colorPicker(Runnable refresh){
        LinearLayout panel=col();panel.setPadding(dp(20),dp(10),dp(20),dp(16));
        String first=HomeStyle.pickedColor(store);
        String second=HomeStyle.normalizeColor(HomeStyle.pref(store,HomeStyle.COLOR_END,""));
        String[] colours={first.isEmpty()?"#526AD2":first,second.isEmpty()?"#14B8A6":second};
        boolean[] gradient={"gradient".equals(HomeStyle.pref(store,HomeStyle.COLOR_MODE,"solid"))};
        int[] direction={HomeStyle.number(store,HomeStyle.COLOR_DIRECTION,0,HomeStyle.DIRECTIONS.length-1)};
        int[] blend={HomeStyle.number(store,HomeStyle.COLOR_BLEND,15,20)};
        TextView sample=text("New tab preview",18,style.text);
        sample.setGravity(Gravity.CENTER);sample.setMinHeight(dp(104));panel.addView(sample);
        Runnable paint=()->sample.setBackground(HomeStyle.finish(style.background,colours[0],colours[1],gradient[0],direction[0],10+blend[0]));
        heading(panel,"Style");
        android.widget.Switch mode=new android.widget.Switch(a);
        mode.setText("Gradient");mode.setTextColor(style.text);mode.setChecked(gradient[0]);mode.setMinHeight(dp(48));panel.addView(mode);
        heading(panel,"Presets");
        LinearLayout presets=new LinearLayout(a);panel.addView(presets);
        LinearLayout gradientOptions=col();panel.addView(gradientOptions);
        Button dir=new Button(a);dir.setText("Direction: "+HomeStyle.DIRECTIONS[direction[0]]);gradientOptions.addView(dir);
        dir.setOnClickListener(v->dialog().setTitle("Gradient direction").setSingleChoiceItems(HomeStyle.DIRECTIONS,direction[0],(d,i)->{
            direction[0]=i;dir.setText("Direction: "+HomeStyle.DIRECTIONS[i]);paint.run();d.dismiss();
        }).setNegativeButton("Cancel",null).show());
        heading(panel,"Colours");
        EditText[] fields=new EditText[2];
        for(int i=0;i<2;i++){
            int index=i;
            EditText field=new EditText(a);fields[i]=field;field.setSingleLine(true);field.setTextColor(style.text);
            field.setHintTextColor(style.muted);field.setHint(i==0?"First colour (#RRGGBB)":"Second colour (#RRGGBB)");
            field.setContentDescription(i==0?"First colour":"Second colour");field.setText(colours[i]);
            field.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            field.addTextChangedListener(new android.text.TextWatcher(){
                public void beforeTextChanged(CharSequence value,int start,int count,int after){}
                public void onTextChanged(CharSequence value,int start,int before,int count){
                    String hex=HomeStyle.normalizeColor(value.toString());
                    if(!hex.isEmpty()){colours[index]=hex;field.setError(null);paint.run();}
                }
                public void afterTextChanged(android.text.Editable value){}
            });
            panel.addView(field);
            LinearLayout colourRow=new LinearLayout(a);panel.addView(colourRow);
            field.setTag(colourRow);
            for(String[] swatch:new String[][]{{"Blue","#526AD2"},{"Mint","#14B8A6"},{"Peach","#E78162"},{"Lilac","#A77AEC"}})
                control(colourRow,swatch[0],"Set "+(i==0?"first":"second")+" colour to "+swatch[0],true,()->field.setText(swatch[1]));
        }
        Runnable visibility=()->{
            int visibilityValue=gradient[0]?android.view.View.VISIBLE:android.view.View.GONE;
            gradientOptions.setVisibility(visibilityValue);fields[1].setVisibility(visibilityValue);
            ((android.view.View)fields[1].getTag()).setVisibility(visibilityValue);
            paint.run();
        };
        mode.setOnCheckedChangeListener((v,checked)->{gradient[0]=checked;visibility.run();});
        for(String[] preset:new String[][]{{"Ocean","#526AD2","#14B8A6"},{"Sunset","#E78162","#A77AEC"},{"Dusk","#283553","#A77AEC"}})
            control(presets,preset[0],preset[0]+" gradient preset",true,()->{
                mode.setChecked(true);fields[0].setText(preset[1]);fields[1].setText(preset[2]);
            });
        heading(panel,"Blend with theme");
        TextView blendLabel=text("",13,style.muted);panel.addView(blendLabel);
        SeekBar strength=new SeekBar(a);strength.setMax(20);strength.setProgress(blend[0]);
        strength.setContentDescription("Background colour intensity");panel.addView(strength);
        Runnable blendText=()->blendLabel.setText("Colour intensity: "+(10+blend[0])+"%");
        strength.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar bar){}
            public void onStopTrackingTouch(SeekBar bar){}
            public void onProgressChanged(SeekBar bar,int progress,boolean user){blend[0]=progress;blendText.run();paint.run();}
        });
        visibility.run();blendText.run();
        ScrollView scroll=new ScrollView(a);scroll.addView(panel);
        AlertDialog view=dialog().setTitle("Background Studio").setView(scroll)
          .setNegativeButton("Cancel",null).setNeutralButton("Reset",(d,w)->{
              store.saveHomeLayout(edit->edit.remove(HomeStyle.COLOR).remove(HomeStyle.COLOR_END)
                .remove(HomeStyle.COLOR_MODE).remove(HomeStyle.COLOR_DIRECTION).remove(HomeStyle.COLOR_BLEND));refresh.run();
          }).setPositiveButton("Apply",null).show();
        if(view.getWindow()!=null)view.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        view.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            for(int i=0;i<(gradient[0]?2:1);i++){
                if(HomeStyle.normalizeColor(fields[i].getText().toString()).isEmpty()){
                    fields[i].setError("Enter six hex digits, like #526AD2");fields[i].requestFocus();return;
                }
            }
            store.saveHomeLayout(edit->edit.putString(HomeStyle.COLOR,colours[0]).putString(HomeStyle.COLOR_END,colours[1])
                .putString(HomeStyle.COLOR_MODE,gradient[0]?"gradient":"solid")
                .putString(HomeStyle.COLOR_DIRECTION,""+direction[0]).putString(HomeStyle.COLOR_BLEND,""+blend[0]));
            view.dismiss();refresh.run();
        });
    }
    private AlertDialog.Builder dialog(){return new NativeDialogs.Builder(a,style,track::accept);}
    void show(){show(0);}
    private void show(int restoreScroll){
        if(a.isFinishing()||a.isDestroyed())return;
        Dialog view=new Dialog(style.dialogContext(a),style.dialogTheme());
        track.accept(view);
        view.setOnDismissListener(d->{
            if(dirty&&!a.isFinishing()&&!a.isDestroyed()){
                dirty=false;
                update.run();
            }
        });
        view.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout shell=col();shell.setBackgroundColor(style.background);
        shell.setOnApplyWindowInsetsListener((v,insets)->{
            if(android.os.Build.VERSION.SDK_INT>=30){
                android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                shell.setPadding(bars.left,bars.top,bars.right,bars.bottom);
            }else shell.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;
        });
        LinearLayout header=new LinearLayout(a);header.setPadding(dp(18),0,dp(12),0);header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=text("Customize Home",21,style.text);title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        title.setAccessibilityHeading(true);title.setMinHeight(dp(58));header.addView(title,new LinearLayout.LayoutParams(0,-2,1));title.setGravity(Gravity.CENTER_VERTICAL);
        TextView done=text("Done",14,style.accentColor);done.setGravity(Gravity.CENTER);done.setMinWidth(dp(62));done.setMinHeight(dp(48));done.setBackground(style.ripple());
        done.setFocusable(true);done.setOnClickListener(v->view.dismiss());header.addView(done);shell.addView(header);
        android.view.View divider=new android.view.View(a);divider.setBackgroundColor(style.line);shell.addView(divider,new LinearLayout.LayoutParams(-1,dp(1)));
        ScrollView scroll=new ScrollView(a);scroll.setFillViewport(true);LinearLayout panel=col();panel.setPadding(dp(18),dp(8),dp(18),dp(24));scroll.addView(panel);
        shell.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        view.setContentView(shell);
        Runnable refresh=()->{int offset=scroll.getScrollY();dirty=false;view.dismiss();update.run();show(offset);};
        LinearLayout preview=col();preview.setPadding(dp(16),dp(14),dp(16),dp(14));preview.setBackground(style.surface(a,style.panel,18));
        TextView hintTitle=text("Make Home yours",19,style.text);hintTitle.setTypeface(Typeface.DEFAULT,Typeface.BOLD);preview.addView(hintTitle);
        TextView hint=text("Changes save to this profile. Layouts reset section order and link style. Use ↑ and ↓ to move sections. Set up feeds in widget providers below.",13,style.muted);
        hint.setPadding(0,dp(5),0,0);preview.addView(hint);panel.addView(preview);
        String color=HomeStyle.pickedColor(store);
        row(panel,"Background Studio · "+(color.isEmpty()?"Theme default":("gradient".equals(HomeStyle.pref(store,HomeStyle.COLOR_MODE,""))?"Gradient":"Solid")),()->colorPicker(refresh));
        heading(panel,"Sections");
        LinearLayout sections=col();
        panel.addView(sections);
        renderSections(sections,null);
        row(panel,"Theme, fonts and widget providers",()->{view.dismiss();advanced.run();});
        heading(panel,"Style");
        for(HomeStyle option:HomeStyle.values()){
            int selected=option.index(store);
            row(panel,option.title+" · "+option.labels[selected],()->dialog().setTitle(option.title)
                .setSingleChoiceItems(option.labels,selected,(d,i)->{
                    d.dismiss();
                    store.saveHomeLayout(edit->{
                        edit.putString(Appearance.PREFIX+option.key,option.ids[i]);
                        if(option==HomeStyle.BACKGROUND)edit.remove(HomeStyle.COLOR);
                    });
                    refresh.run();
                }).setNegativeButton("Cancel",null).show());
        }
        row(panel,"Layout · "+layoutName(preset(store)),()->{
            String[] ids={"balanced","focused","dashboard"}, labels={layoutName(ids[0]),layoutName(ids[1]),layoutName(ids[2])};
            dialog().setTitle("Choose a layout").setItems(labels,(d,i)->{applyPreset(store,ids[i]);refresh.run();}).show();
        });
        heading(panel,"Quick links");
        List<Link> rows=links(store);
        if(rows.size()<8)row(panel,"Add a quick link",()->linkEditor(refresh,rows,-1));
        for(int i=0;i<rows.size();i++){int index=i;
            row(panel,rows.get(i).title+" · Edit or move",()->{
                ArrayList<String> actions=new ArrayList<>(Arrays.asList("Edit","Remove"));
                if(index>0)actions.add("Move up");if(index+1<rows.size())actions.add("Move down");
                dialog().setTitle(rows.get(index).title).setItems(actions.toArray(new String[0]),(d,n)->{
                    if(n==0){linkEditor(refresh,rows,index);return;}
                    if(n==1)rows.remove(index);else Collections.swap(rows,index,index+("Move up".equals(actions.get(n))?-1:1));
                    save(store,rows);refresh.run();
                }).show();
            });
        }
        view.show();Window window=view.getWindow();
        if(window!=null){window.setLayout(-1,-1);window.setBackgroundDrawable(new ColorDrawable(style.background));window.getDecorView().requestApplyInsets();}
        style.decorateDialog(view,a);scroll.post(()->scroll.scrollTo(0,restoreScroll));
    }
    private void changed(LinearLayout panel,String key){
        dirty=true;
        cancelFeeds.run();
        renderSections(panel,key);
    }
    private void renderSections(LinearLayout panel,String changed){
        panel.removeAllViews();
        List<String> order=order(store);
        for(int i=0;i<order.size();i++){
            String key=order.get(i);
            String name=label(key);
            TextView status=text((i+1)+". "+name+" · "+sectionStatus(key),15,style.text);
            status.setPadding(0,dp(10),0,0);
            panel.addView(status);
            if(key.equals(changed)){
                status.setFocusableInTouchMode(true);
                status.post(()->{
                    if(!status.isAttachedToWindow())return;
                    status.requestFocusFromTouch();
                    status.announceForAccessibility(status.getText());
                });
            }
            LinearLayout actions=new LinearLayout(a);
            actions.setBackground(style.surface(a,style.panel,12));
            panel.addView(actions);
            boolean shown=visible(store,key);
            control(actions,shown?"Hide":"Show",name,true,()->{
                setVisible(store,key,!shown);
                changed(panel,key);
            });
            control(actions,"↑","Move "+name+" up",i>0,()->{move(store,key,-1);changed(panel,key);});
            control(actions,"↓","Move "+name+" down",i+1<order.size(),()->{move(store,key,1);changed(panel,key);});
        }
    }
    private void linkEditor(Runnable refresh,List<Link> rows,int index){
        LinearLayout form=col();form.setPadding(dp(20),dp(8),dp(20),0);
        EditText name=new EditText(a),url=new EditText(a);name.setSingleLine(true);name.setHint("Link name");
        url.setSingleLine(true);url.setHint("https://example.com");
        url.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);
        if(index>=0){name.setText(rows.get(index).title);url.setText(rows.get(index).url);}
        form.addView(name);form.addView(url);
        AlertDialog edit=dialog().setTitle(index<0?"Add quick link":"Edit quick link").setView(form).setNegativeButton("Cancel",null).setPositiveButton("Save",null).show();
        edit.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(w->{
            String address=url.getText().toString().trim();
            if(!address.contains("://"))address="https://"+address;
            Link link=link(name.getText().toString(),address);
            if(link==null){url.setError("Enter a name and a valid web address");return;}
            if(index<0)rows.add(link);else rows.set(index,link);
            store.setBooleanPref(PREFIX+"shortcuts",true);
            save(store,rows);edit.dismiss();refresh.run();
        });
    }
}
