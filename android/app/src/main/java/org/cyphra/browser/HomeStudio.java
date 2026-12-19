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
        LinearLayout panel=col();panel.setPadding(dp(20),dp(10),dp(20),0);
        EditText code=new EditText(a);code.setHint("#RRGGBB");code.setSingleLine(true);
        code.setTextColor(style.text);code.setHintTextColor(style.muted);
        code.setContentDescription("Hex colour code");
        code.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        panel.addView(code);
        TextView sample=text("Home colour preview",15,style.text);
        sample.setGravity(Gravity.CENTER);sample.setMinHeight(dp(52));panel.addView(sample);
        TextView guidance=text("Pick a colour or enter its hex code. Cyphra softens it to keep text readable.",13,style.muted);
        panel.addView(guidance);
        int[] values={82,106,210};
        String saved=HomeStyle.pickedColor(store);
        if(!saved.isEmpty()){
            int picked=android.graphics.Color.parseColor(saved);
            values[0]=android.graphics.Color.red(picked);values[1]=android.graphics.Color.green(picked);values[2]=android.graphics.Color.blue(picked);
        }
        SeekBar[] sliders=new SeekBar[3];boolean[] updating={false};
        Runnable preview=()->sample.setBackgroundColor(HomeStyle.tint(style.background,android.graphics.Color.rgb(values[0],values[1],values[2])));
        Runnable fromSliders=()->{
            preview.run();updating[0]=true;
            code.setText(String.format(java.util.Locale.ROOT,"#%02X%02X%02X",values[0],values[1],values[2]));
            updating[0]=false;
        };
        String[] channels={"Red","Green","Blue"};
        for(int i=0;i<3;i++){
            int channel=i;
            panel.addView(text(channels[i],13,style.muted));
            SeekBar slider=new SeekBar(a);sliders[i]=slider;slider.setMax(255);
            slider.setProgress(values[i]);slider.setContentDescription(channels[i]+" colour");
            panel.addView(slider);
            slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                public void onStartTrackingTouch(SeekBar bar){}
                public void onStopTrackingTouch(SeekBar bar){}
                public void onProgressChanged(SeekBar bar,int progress,boolean user){
                    if(user){values[channel]=progress;fromSliders.run();}
                }
            });
        }
        code.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence value,int start,int count,int after){}
            public void onTextChanged(CharSequence value,int start,int before,int count){
                if(updating[0])return;
                String hex=HomeStyle.normalizeColor(value.toString());
                if(hex.isEmpty())return;
                int picked=android.graphics.Color.parseColor(hex);
                values[0]=android.graphics.Color.red(picked);values[1]=android.graphics.Color.green(picked);values[2]=android.graphics.Color.blue(picked);
                for(int i=0;i<3;i++)sliders[i].setProgress(values[i]);
                preview.run();
            }
            public void afterTextChanged(android.text.Editable value){}
        });
        fromSliders.run();
        ScrollView scroll=new ScrollView(a);scroll.addView(panel);
        AlertDialog view=dialog().setTitle("Home background colour").setView(scroll)
          .setNegativeButton("Cancel",null).setNeutralButton("Use theme",(d,w)->{
              store.saveHomeLayout(edit->edit.remove(HomeStyle.COLOR));refresh.run();
          }).setPositiveButton("Apply",null).show();
        view.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String hex=HomeStyle.normalizeColor(code.getText().toString());
            if(hex.isEmpty()){code.setError("Enter six hex digits, like #526AD2");return;}
            store.setStringPref(HomeStyle.COLOR,hex);view.dismiss();refresh.run();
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
        heading(panel,"Sections");
        LinearLayout sections=col();
        panel.addView(sections);
        renderSections(sections,null);
        row(panel,"Theme, fonts and widget providers",()->{view.dismiss();advanced.run();});
        heading(panel,"Style");
        String color=HomeStyle.pickedColor(store);
        row(panel,"Home background colour · "+(color.isEmpty()?"Theme default":color),()->colorPicker(refresh));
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
