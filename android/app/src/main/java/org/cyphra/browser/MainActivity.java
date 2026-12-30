/* This Source Code Form is subject to the Mozilla Public License, v. 2.0. */
package org.cyphra.browser;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import org.mozilla.geckoview.*;

/** Native Android browser chrome. Work and Personal run in separate processes. */
public abstract class MainActivity extends Activity {
    // Keep Gecko's progress module enabled while ownership crosses Activities.
    // Re-enabling it emits an initial about:blank event even for a live tab.
    // This inert delegate holds no Activity or private-document references.
    private static final GeckoSession.ProgressDelegate RETAINED_PROGRESS = new GeckoSession.ProgressDelegate() {};
    private int BG,PANEL,LINE,TEXT,MUTED;
    private final ExecutorService jobs=Executors.newSingleThreadExecutor();
    private final ArrayList<Tab> tabs=new ArrayList<>();
    private final Set<Dialog> dialogs=Collections.newSetFromMap(new WeakHashMap<>());
    private BrowserStore store;
    private Appearance appearance;
    private AppearancePanel appearancePanel;
    private Engine engine;
    private Engine.Listener engineListener;
    private final Object sessionOwner=new Object();
    private UpdateClient updates;
    private UpdateClient.Offer availableUpdate;
    private TextView updateBanner;
    private boolean updateCheckRunning,updateForeground;
    private final ExecutorService updateJobs=Executors.newSingleThreadExecutor();
    private final Handler updateHandler=new Handler(Looper.getMainLooper());
    private final Runnable deferredUpdateCheck=()->startUpdateCheck(false);
    private static final long UPDATE_INTERVAL=24L*60*60*1000;
    private SyncClient sync;
    private LinearLayout root, top, bottom;
    private FrameLayout content;
    private GeckoView gecko;
    private EditText address;
    private TextView modeLabel, tabCount, startup;
    private ProgressBar loading;
    private ImageButton back, forward, shield;
    private Tab current;
    private Tab lastOrdinary;
    private WebPrompts prompts;
    private String pendingUrl;
    private String loadErrorUri;
    private WebRequestError lastLoadError;
    private boolean ready, fullScreen;
    private boolean tabsRestored;
    private boolean freshLaunch;
    private boolean restoredLoading;
    private ShieldsPanel activeShield;
    private File pendingInstall;
    private UpdateClient.Offer pendingOffer;
    private boolean shuttingDown,destroyed;
    private final BroadcastReceiver modeReceiver=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent){if(mode().equals(intent.getStringExtra("mode")))shutdownProfile();}
    };

    protected abstract boolean workMode();
    public String mode(){return workMode()?"work":"personal";}
    private static final class Tab {
        GeckoSession session;
        Object delegateOwner;
        String url="about:blank",title="New tab";
        final NavigationMemory navigation=new NavigationMemory();
        int group;
        final boolean privateTab;
        boolean canBack,canForward,desktop;
        GeckoSession.ProgressDelegate.SecurityInformation security;
        GeckoSession.ProgressDelegate.SecurityInformation previousSecurity;
        Tab(boolean privateTab){this.privateTab=privateTab;}
    }
    /** Process-local handoff only: private tabs and live documents never enter saved state. */
    private static final class RetainedTabs {
        final ArrayList<Tab> tabs;
        final Tab current,lastOrdinary;
        final String pendingUrl,loadErrorUri;
        final WebRequestError loadError;
        final WebPrompts.PendingAndroidRequests androidRequests;
        final File pendingInstall;
        final UpdateClient.Offer pendingOffer;
        final boolean restored,loading,fullScreen;
        RetainedTabs(MainActivity activity){
            tabs=new ArrayList<>(activity.tabs);current=activity.current;lastOrdinary=activity.lastOrdinary;
            pendingUrl=activity.pendingUrl;loadErrorUri=activity.loadErrorUri;loadError=activity.lastLoadError;
            androidRequests=activity.prompts.pendingAndroidRequests();
            pendingInstall=activity.pendingInstall;pendingOffer=activity.pendingOffer;
            restored=activity.tabsRestored;loading=activity.loading.getVisibility()==View.VISIBLE;fullScreen=activity.fullScreen;
        }
    }
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        if(!EditionPolicy.allowsMode(BuildConfig.EDITION,mode())){finish();return;}
        RetainedTabs retained=(RetainedTabs)getLastNonConfigurationInstance();
        if(retained!=null){
            tabs.addAll(retained.tabs);current=retained.current;lastOrdinary=retained.lastOrdinary;
            pendingUrl=retained.pendingUrl;loadErrorUri=retained.loadErrorUri;lastLoadError=retained.loadError;
            pendingInstall=retained.pendingInstall;pendingOffer=retained.pendingOffer;
            tabsRestored=retained.restored;restoredLoading=retained.loading;fullScreen=retained.fullScreen;
        }else pendingUrl=getIntent().getStringExtra("url");
        store=new BrowserStore(this,mode(),BuildConfig.EDITION);
        freshLaunch=saved==null&&retained==null&&pendingUrl==null
            &&BuildConfig.DEFAULT_MODE.equals(mode())
            &&store.isNewProfile();
        loadAppearance();
        sync=new SyncClient(this,store);
        prompts=new WebPrompts(this,appearance,s->{for(Tab t:tabs)if(t.session==s)return t.url;return "";});
        if(retained!=null)prompts.inheritPendingAndroidRequests(retained.androidRequests);
        buildChrome();
        engineListener=new Engine.Listener(){
            @Override public void onReady(){runOnUiThread(()->engineReady());}
            @Override public void onStats(GeckoSession s,Engine.Stats stats){runOnUiThread(()->{
                if(!destroyed)refreshHomeProtection();
                if(!destroyed && activeShield!=null && activeShield.isShowing() && current!=null && current.session==s) renderShields();
            });}
            @Override public void onFailure(String message){runOnUiThread(()->{
                if(destroyed)return;
                startup.setText("Protection could not start. "+message); startup.setVisibility(View.VISIBLE);
                ready=false; address.setEnabled(false);refreshHomeProtection();
            });}
        };
        engine=Engine.get(this,workMode(),BuildConfig.TEAM,engineListener);
        for(Tab tab:tabs)if(tab.session!=null)bindSession(tab);
        if(engine.isReady()) engineReady();
        IntentFilter closeFilter=new IntentFilter(getPackageName()+".CLOSE_MODE");
        if(Build.VERSION.SDK_INT>=33)registerReceiver(modeReceiver,closeFilter,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(modeReceiver,closeFilter,getPackageName()+".permission.INTERNAL",null);
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0,this::backAction);
    }
    private void buildChrome(){
        root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            if(Build.VERSION.SDK_INT>=30){
                android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                android.graphics.Insets ime=insets.getInsets(WindowInsets.Type.ime());
                if(v==root&&"bottom".equals(appearance.addressPosition)){
                    boolean typing=address.hasFocus()&&insets.isVisible(WindowInsets.Type.ime());
                    bottom.setVisibility(fullScreen||typing?View.GONE:View.VISIBLE);
                }
                v.setPadding(bars.left,bars.top,bars.right,Math.max(bars.bottom,ime.bottom));
            }else v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;
        });
        top=new LinearLayout(this);top.setGravity(Gravity.CENTER_VERTICAL);top.setPadding(dp(8),dp(5),dp(8),dp(5));
        ImageButton home=iconButton("home","Home",()->showHome());
        home.setImageResource(R.drawable.ic_logo);home.setImageTintList(android.content.res.ColorStateList.valueOf(TEXT));top.addView(home,new LinearLayout.LayoutParams(dp(48),dp(48)));
        address=input(BuildConfig.HOME?"Search or type a URL":"Search or enter address");address.setSingleLine(true);address.setTextSize(appearance.sp(15));
        address.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        address.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_GO);
        address.setPadding(dp(14),0,dp(10),0);address.setBackground(appearance.searchSurface(this,PANEL));
        address.setMinimumHeight(dp(48));address.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
        address.setTextDirection(View.TEXT_DIRECTION_LTR);
        address.setSelectAllOnFocus(true);address.setEnabled(false);address.setContentDescription("Address and search");
        address.setOnFocusChangeListener((v,focused)->{
            if(v==address&&"bottom".equals(appearance.addressPosition))root.requestApplyInsets();
        });
        address.setOnEditorActionListener((v,action,event)->{navigateInput(address.getText().toString());return true;});
        LinearLayout.LayoutParams addressLayout=new LinearLayout.LayoutParams(0,-2,1);
        addressLayout.setMarginStart(dp(2));addressLayout.setMarginEnd(dp(2));top.addView(address,addressLayout);
        shield=iconButton("shield","Cyphra Shields",this::showShields);top.addView(shield,new LinearLayout.LayoutParams(dp(48),dp(48)));
        if("top".equals(appearance.addressPosition))root.addView(top);
        updateBanner=text("",14,TEXT);updateBanner.setMinHeight(dp(44));updateBanner.setPadding(dp(16),dp(10),dp(16),dp(10));
        updateBanner.setBackground(selectable());updateBanner.setFocusable(true);
        updateBanner.setOnClickListener(v->{if (availableUpdate!=null && updatesAllowed()) showUpdateOffer(availableUpdate);});
        root.addView(updateBanner,new LinearLayout.LayoutParams(-1,-2));renderUpdateNotice();
        loading=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);loading.setIndeterminate(true);
        loading.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(appearance.accentColor));loading.setVisibility(View.GONE);root.addView(loading,new LinearLayout.LayoutParams(-1,dp(2)));
        startup=text("Starting local protections…",13,MUTED);startup.setPadding(dp(20),dp(8),dp(20),dp(8));root.addView(startup);
        content=new FrameLayout(this);root.addView(content,new LinearLayout.LayoutParams(-1,0,1));
        if(gecko==null)gecko=new GeckoView(this){
            @Override public void onAttachedToWindow(){super.onAttachedToWindow();if(BuildConfig.DEBUG)android.util.Log.d("CyphraViewLifecycle","event=view-attached");}
            @Override public void onDetachedFromWindow(){if(BuildConfig.DEBUG)android.util.Log.d("CyphraViewLifecycle","event=view-detaching");super.onDetachedFromWindow();}
            @Override public void onWindowFocusChanged(boolean focused){super.onWindowFocusChanged(focused);if(BuildConfig.DEBUG)android.util.Log.d("CyphraViewLifecycle",focused?"event=view-focused":"event=view-unfocused");}
        };gecko.setBackgroundColor(BG);
        applyDeviceAutofill(deviceAutofillAllowed());
        View divider=new View(this);divider.setBackgroundColor(LINE);root.addView(divider,new LinearLayout.LayoutParams(-1,dp(1)));
        if("bottom".equals(appearance.addressPosition))root.addView(top);
        bottom=new LinearLayout(this);bottom.setGravity(Gravity.CENTER_VERTICAL);bottom.setPadding(dp(4),0,dp(4),0);
        back=iconButton("back","Back",this::backAction);forward=iconButton("forward","Forward",()->{if(current!=null&&current.session!=null)current.session.goForward();});
        bottom.addView(back,new LinearLayout.LayoutParams(0,dp(appearance.toolbarHeight()),1));
        if(appearance.forward)bottom.addView(forward,new LinearLayout.LayoutParams(0,dp(appearance.toolbarHeight()),1));
        View reload=iconButton("refresh","Reload",this::reloadPage);
        if(appearance.reload)bottom.addView(reload,new LinearLayout.LayoutParams(0,dp(appearance.toolbarHeight()),1));
        modeLabel=text(workMode()?"Work":"Personal",12,TEXT);modeLabel.setGravity(Gravity.CENTER);modeLabel.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        modeLabel.setMaxLines(1);modeLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        modeLabel.setAutoSizeTextTypeUniformWithConfiguration(10,Math.max(11,Math.round(appearance.sp(13))),1,android.util.TypedValue.COMPLEX_UNIT_SP);
        modeLabel.setFocusable(true);
        modeLabel.setContentDescription("Switch Work or Personal profile");modeLabel.setBackground(selectable());modeLabel.setOnClickListener(v->showModes());
        if(BuildConfig.HOME)bottom.addView(iconButton("bookmark","Bookmarks",()->showSaved(false)),new LinearLayout.LayoutParams(0,dp(appearance.toolbarHeight()),1));
        else bottom.addView(modeLabel,new LinearLayout.LayoutParams(0,dp(appearance.toolbarHeight()),1.5f));
        tabCount=text("1",12,TEXT);tabCount.setSingleLine(true);tabCount.setPadding(dp(5),dp(4),dp(5),dp(4));tabCount.setAutoSizeTextTypeUniformWithConfiguration(10,14,1,android.util.TypedValue.COMPLEX_UNIT_DIP);tabCount.setGravity(Gravity.CENTER);tabCount.setBackground(new IconDrawable("tabs",MUTED));
        FrameLayout tabButton=new FrameLayout(this);tabButton.setContentDescription("Tabs");tabButton.setFocusable(true);tabButton.setOnClickListener(v->showTabs());
        FrameLayout.LayoutParams countLayout=new FrameLayout.LayoutParams(dp(32),dp(32),Gravity.CENTER);tabButton.addView(tabCount,countLayout);
        tabButton.setBackground(selectable());bottom.addView(tabButton,new LinearLayout.LayoutParams(0,dp(appearance.toolbarHeight()),1));
        bottom.addView(iconButton("menu","Menu",this::showMenu),new LinearLayout.LayoutParams(0,dp(appearance.toolbarHeight()),1));root.addView(bottom);
        View next=forward;
        bottom.addOnLayoutChangeListener((bar,l,t,r,b,ol,ot,or,ob)->{
            int available=r-l-bar.getPaddingLeft()-bar.getPaddingRight();
            int spare=available-dp(BuildConfig.HOME?192:216);
            boolean fitNext=appearance.forward&&spare>=dp(48);
            next.setVisibility(fitNext?View.VISIBLE:View.GONE);
            reload.setVisibility(appearance.reload&&spare>=dp(fitNext?96:48)?View.VISIBLE:View.GONE);
        });
        setContentView(root);appearance.applyWindow(getWindow());
        if(current==null||"about:blank".equals(current.url))showHomeView();
    }
    private void loadAppearance(){appearance=new Appearance(this,store);appearance.apply(this);BG=appearance.background;PANEL=appearance.panel;LINE=appearance.line;TEXT=appearance.text;MUTED=appearance.muted;}
    private void applyAppearance(){
        int offset=homeOffset();
        boolean wasLoading=loading!=null&&loading.getVisibility()==View.VISIBLE;CharSequence notice=startup==null?"":startup.getText();
        if(activeShield!=null)activeShield.dismiss();loadAppearance();if(prompts!=null)prompts.setAppearance(appearance);buildChrome();
        address.setEnabled(ready);startup.setVisibility(ready?View.GONE:View.VISIBLE);if(!ready)startup.setText(notice);loading.setVisibility(wasLoading?View.VISIBLE:View.GONE);
        if(current!=null&&!"about:blank".equals(current.url)){
            address.setText(current.url);
            if(lastLoadError!=null)showLoadError(loadErrorUri,lastLoadError);
            else{showGecko();if(current.session!=null)attachPasswordManagerSession(current.session);}
        }
        top.setVisibility(fullScreen?View.GONE:View.VISIBLE);bottom.setVisibility(fullScreen?View.GONE:View.VISIBLE);refreshButtons();
        restoreHomeOffset(offset);
        if(appearancePanel!=null)appearancePanel.refresh();
    }
    private int homeOffset(){
        View page=content.getChildAt(0);
        return current!=null&&"about:blank".equals(current.url)&&page instanceof ScrollView?page.getScrollY():0;
    }
    private void restoreHomeOffset(int offset){
        if(offset>0&&content.getChildAt(0) instanceof ScrollView){
            View page=content.getChildAt(0);
            page.post(()->{if(page.isAttachedToWindow())page.scrollTo(0,offset);});
        }
    }
    private void showAppearance(){if(appearancePanel!=null&&appearancePanel.isShowing())return;appearancePanel=new AppearancePanel(this,store,this::applyAppearance,()->appearancePanel=null);appearancePanel.show();}
    private void reloadPage(){if(current!=null&&!"about:blank".equals(current.url)){if(current.session==null)navigate(current.url);else current.session.reload();}}
    private void engineReady(){
        if(ready||shuttingDown||destroyed||isFinishing())return;ready=true;address.setEnabled(true);startup.setVisibility(View.GONE);refreshHomeProtection();
        if(tabsRestored){
            // Reattach the same document/session, including private tabs. Reusing
            // the launch Intent or disk URLs here would create a second load.
            if(current!=null){
                address.setText("about:blank".equals(current.url)?"":current.url);
                if(lastLoadError!=null)showLoadError(loadErrorUri,lastLoadError);
                else if(!"about:blank".equals(current.url)){
                    boolean fresh=current.session==null;prepare(current);showGecko();attachPasswordManagerSession(current.session);current.session.setActive(true);
                    if(fresh)current.session.loadUri(current.url);
                }
            }
            loading.setVisibility(restoredLoading?View.VISIBLE:View.GONE);
            top.setVisibility(fullScreen?View.GONE:View.VISIBLE);bottom.setVisibility(fullScreen?View.GONE:View.VISIBLE);refreshButtons();
            String destination=pendingUrl;pendingUrl=null;if(BrowserStore.isWebURL(destination))navigate(destination);
            return;
        }
        JSONArray stored=store.tabs();
        for(int i=0;i<stored.length()&&tabs.size()<20;i++){
            JSONObject entry=stored.optJSONObject(i);String url=entry==null?stored.optString(i):entry.optString("url");
            if(BrowserStore.isWebURL(url)||"about:blank".equals(url)){Tab tab=new Tab(false);tab.url=url;tab.group=entry==null?0:entry.optInt("group");tab.title="about:blank".equals(url)?"New tab":entry==null?host(url):entry.optString("title",host(url));tabs.add(tab);}
        }
        if(tabs.isEmpty())tabs.add(new Tab(false));
        Tab initial=tabs.get(Math.max(0,Math.min(store.selectedTab(),tabs.size()-1)));
        // Choose the incoming destination before opening Gecko. Loading a saved
        // URI and then another URI during startup can reorder native load events.
        if(BrowserStore.isWebURL(pendingUrl)){
            if(tabs.size()==1&&"about:blank".equals(initial.url))initial.url=pendingUrl;
            else if(tabs.size()<20){initial=new Tab(false);initial.url=pendingUrl;tabs.add(initial);}
            else initial.url=pendingUrl;
        }
        boolean setup=freshLaunch&&pendingUrl==null&&stored.length()==0&&!initial.privateTab;
        freshLaunch=false;
        if(setup)store.setBooleanPref("welcome-dismissed",true);
        pendingUrl=null;tabsRestored=true;select(initial,true);
        if(setup)showSetup();
    }
    private void prepare(Tab tab){prepare(tab,true);}
    private void prepare(Tab tab,boolean open){
        if(tab.session!=null)return;
        tab.session=engine.newSession(tab.privateTab,open);
        if(tab.desktop)tab.session.getSettings().setUserAgentMode(GeckoSessionSettings.USER_AGENT_MODE_DESKTOP);
        bindSession(tab);
    }
    private void bindSession(Tab tab){
        tab.delegateOwner=sessionOwner;
        tab.session.setNavigationDelegate(new GeckoSession.NavigationDelegate(){
            @Override public void onLocationChange(GeckoSession s,String uri,List<GeckoSession.PermissionDelegate.ContentPermission> permissions,Boolean gesture){
                if(!ownsSession(tab,s,"location-stale"))return;
                if(uri!=null&&tab.navigation.location(uri)){tab.url=uri;if(tab==current){address.setText(uri.equals("about:blank")?"":uri);refreshButtons();}saveTabs();}
            }
            @Override public void onCanGoBack(GeckoSession s,boolean value){if(ownsSession(tab,s,"back-state-stale")){tab.canBack=value;refreshButtons();}}
            @Override public void onCanGoForward(GeckoSession s,boolean value){if(ownsSession(tab,s,"forward-state-stale")){tab.canForward=value;refreshButtons();}}
            @Override public GeckoResult<AllowOrDeny> onLoadRequest(GeckoSession s,LoadRequest request){
                if(!ownsSession(tab,s,"load-request-stale"))return GeckoResult.fromValue(AllowOrDeny.DENY);
                String uri=request.uri;
                if(engine.isWebProtectionWarning(uri)||BrowserStore.isWebURL(uri)||"about:blank".equals(uri)||uri.startsWith("blob:")||uri.startsWith("view-source:http")){
                    if(request.target==TARGET_WINDOW_CURRENT){long previous=tab.navigation.serial;tab.navigation.request(uri,request.isRedirect);if(previous!=tab.navigation.serial)tab.previousSecurity=tab.security;}
                    return GeckoResult.fromValue(AllowOrDeny.ALLOW);
                }
                // App links never silently hand a page's request to another application.
                if(request.hasUserGesture&&(uri.startsWith("mailto:")||uri.startsWith("tel:"))){
                    dialogBuilder().setTitle("Open another app?").setMessage(uri)
                        .setPositiveButton("Open",(d,w)->{try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(uri)));}catch(Exception e){toast("No app can open this link.");}})
                        .setNegativeButton("Cancel",null).show();
                }
                return GeckoResult.fromValue(AllowOrDeny.DENY);
            }
            @Override public GeckoResult<GeckoSession> onNewSession(GeckoSession s,String uri){
                if(!ownsSession(tab,s,"new-session-stale"))return GeckoResult.fromValue(null);
                if((!BrowserStore.isWebURL(uri)&&!"about:blank".equals(uri))||tabs.size()>=20)return GeckoResult.fromValue(null);
                Tab child=new Tab(tab.privateTab);child.url=uri;tabs.add(child);prepare(child,false);
                selectPopup(child);return GeckoResult.fromValue(child.session);
            }
            @Override public GeckoResult<String> onLoadError(GeckoSession s,String uri,WebRequestError error){
                if(!ownsSession(tab,s,"load-error-stale"))return GeckoResult.fromValue(null);
                if(tab==current){loading.setVisibility(View.GONE);showLoadError(uri,error);}
                return GeckoResult.fromValue(null);
            }
        });
        tab.session.setProgressDelegate(new GeckoSession.ProgressDelegate(){
            @Override public void onPageStart(GeckoSession s,String uri){
                if(!ownsSession(tab,s,"page-start-stale"))return;
                if(!tab.navigation.acceptsPageStart(uri)){traceNavigation("page-start-ignored",tab);return;}
                traceNavigation("page-start-before",tab);prompts.dismissPending();engine.onPageStart(s,uri);traceNavigation("page-start-after",tab);
                if(tab==current){boolean errorView=lastLoadError!=null;lastLoadError=null;loadErrorUri=null;if(errorView)showGecko();loading.setVisibility(View.VISIBLE);}
            }
            @Override public void onPageStop(GeckoSession s,boolean success){
                if(!ownsSession(tab,s,"page-stop-stale"))return;
                traceNavigation("page-stop",tab);
                if(tab==current)loading.setVisibility(View.GONE);
                if(success&&!tab.privateTab)store.recordVisit(tab.title,tab.url);saveTabs();
            }
            @Override public void onSecurityChange(GeckoSession s,SecurityInformation info){if(ownsSession(tab,s,"security-change-stale"))tab.security=info;}
        });
        tab.session.setContentDelegate(new GeckoSession.ContentDelegate(){
            @Override public void onTitleChange(GeckoSession s,String title){if(!ownsSession(tab,s,"title-change-stale"))return;traceNavigation("title-change",tab);if(title!=null){tab.title=title;tab.navigation.title(title);}saveTabs();}
            @Override public void onFullScreen(GeckoSession s,boolean value){
                if(!ownsSession(tab,s,"full-screen-stale")||tab!=current)return;fullScreen=value;top.setVisibility(value?View.GONE:View.VISIBLE);bottom.setVisibility(value?View.GONE:View.VISIBLE);
            }
            @Override public void onContextMenu(GeckoSession s,int x,int y,ContextElement element){
                if(!ownsSession(tab,s,"context-menu-stale"))return;
                String url=element.linkUri;if(url==null||!BrowserStore.isWebURL(url))return;
                dialogBuilder().setTitle(host(url)).setItems(new String[]{"Open in new tab","Copy link","Copy link without tracking"},(d,w)->{
                    if(w==0)newTab(tab.privateTab,url);else if(w==1)copy(url);else cleanLink(url,false);
                }).show();
            }
            @Override public void onExternalResponse(GeckoSession s,WebResponse response){download(tab,s,response);}
            @Override public void onCrash(GeckoSession s){
                traceNavigation(tab.session==s?"session-crash-current":"session-crash-stale",tab);
                if(!ownsSession(tab,s,"session-crash-stale"))return;tab.session=null;toast("This tab stopped. Reload to open it again.");
            }
            @Override public void onKill(GeckoSession s){
                traceNavigation(tab.session==s?"session-kill-current":"session-kill-stale",tab);
                if(!ownsSession(tab,s,"session-kill-stale"))return;tab.session=null;
            }
        });
        tab.session.setPromptDelegate(prompts);
        tab.session.setPermissionDelegate(prompts);
        BasicSelectionActionDelegate selections = new BasicSelectionActionDelegate(this);
        selections.enableExternalActions(false);
        tab.session.setSelectionActionDelegate(selections);
    }
    private void detachSessions(){
        if(gecko!=null)gecko.releaseSession();
        for(Tab tab:tabs)if(tab.session!=null&&tab.delegateOwner==sessionOwner){
            tab.delegateOwner=null;
            tab.session.setNavigationDelegate(null);
            tab.session.setProgressDelegate(isChangingConfigurations()&&!shuttingDown?RETAINED_PROGRESS:null);
            tab.session.setContentDelegate(null);
            tab.session.setPromptDelegate(null);tab.session.setPermissionDelegate(null);tab.session.setSelectionActionDelegate(null);
        }
    }
    private void selectPopup(Tab tab){
        forgetClose();
        prompts.dismissPending();
        lastLoadError=null;loadErrorUri=null;
        if(current!=null&&current.session!=null)current.session.setActive(false);
        current=tab;if(!tab.privateTab)lastOrdinary=tab;showGecko();attachPasswordManagerSession(tab.session);tab.session.setActive(true);refreshButtons();saveTabs();
    }
    private void select(Tab tab){select(tab,false);}
    private void select(Tab tab,boolean firstEngineSelection){
        if(undoRow!=null)forgetClose();
        final boolean unowned=current==null;
        prompts.dismissPending();
        lastLoadError=null;loadErrorUri=null;
        if(current!=null&&current.session!=null)current.session.setActive(false);
        current=tab;if(!tab.privateTab)lastOrdinary=tab;tabCount.setText(Integer.toString(tabs.size()));
        address.setText("about:blank".equals(tab.url)?"":tab.url);
        if("about:blank".equals(tab.url)){
            if(!reuseStartupHome(firstEngineSelection,unowned,tab))showHomeView();
        }else{
            clearStartupHome();
            boolean fresh=tab.session==null;prepare(tab);showGecko();attachPasswordManagerSession(tab.session);tab.session.setActive(true);
            if(fresh)tab.session.loadUri(tab.url);
        }
        refreshButtons();saveTabs();
    }
    private void navigateInput(String raw){try{navigate(BrowserStore.navigation(raw));}catch(Exception e){toast(e.getMessage());}}
    private void navigate(String url){
        if(!ready){pendingUrl=url;return;}
        if(current==null)newTab(false,null);
        lastLoadError=null;loadErrorUri=null;current.previousSecurity=current.security;current.navigation.prepare(url);current.url=url;prepare(current);showGecko();attachPasswordManagerSession(current.session);current.session.setActive(true);current.session.loadUri(url);
        address.clearFocus();((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(address.getWindowToken(),0);
        address.setText(url);saveTabs();
    }
    private void newTab(boolean privateTab,String url){
        if(!ready){toast("Local protections are still starting.");return;}if(tabs.size()>=20){toast("Close a tab before opening another.");return;}
        Tab tab=new Tab(privateTab);tabs.add(tab);select(tab);if(url!=null)navigate(url);
    }
    // Only the foreground Tabs dialog can redeem this snapshot. Never retain a renderer.
    private static final class ClosedTab {
        final Tab copy=new Tab(false);
        final int index;
        final boolean selected,last,wasLastOrdinary;
        final long deadline;
        ClosedTab(Tab source,int index,boolean selected,boolean last,boolean wasLastOrdinary,long deadline){
            copy.url=source.url;
            copy.title=source.title==null||source.title.length()>512?source.url:source.title;
            copy.group=source.group;
            copy.desktop=source.desktop;
            this.index=index;
            this.selected=selected;
            this.last=last;
            this.wasLastOrdinary=wasLastOrdinary;
            this.deadline=deadline;
        }
    }
    private ClosedTab closedTab;
    private View undoRow;
    private int clearingData;
    private final Runnable expireClose=this::forgetClose;

    private void forgetClose(){
        updateHandler.removeCallbacks(expireClose);
        closedTab=null;
        if(undoRow!=null)undoRow.setVisibility(View.GONE);
        undoRow=null;
    }
    private void close(Tab tab){
        forgetClose();
        int index=tabs.indexOf(tab);
        if(index<0)return;
        boolean selected=current==tab;
        if(!tab.privateTab&&!shuttingDown&&clearingData==0&&updateForeground
                &&("about:blank".equals(tab.url)||BrowserStore.isWebURL(tab.url))){
            android.view.accessibility.AccessibilityManager manager=
                    getSystemService(android.view.accessibility.AccessibilityManager.class);
            int flags=android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS
                    |android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT;
            int timeout=Math.min(60000,manager.getRecommendedTimeoutMillis(12000,flags));
            closedTab=new ClosedTab(tab,index,selected,tabs.size()==1,tab==lastOrdinary,SystemClock.elapsedRealtime()+timeout);
            updateHandler.postDelayed(expireClose,timeout);
        }
        tab.delegateOwner=null;
        if(tab.session!=null){
            if(gecko.getSession()==tab.session)gecko.releaseSession();
            tab.session.close();
            tab.session=null;
        }
        tabs.remove(index);
        if(tabs.isEmpty())tabs.add(new Tab(false));
        if(lastOrdinary==tab)lastOrdinary=null;
        if(selected){
            loading.setVisibility(View.GONE);
            select(tabs.get(Math.min(index,tabs.size()-1)));
        }
        else {refreshButtons();saveTabs();}
    }
    private void undoClose(View body){
        ClosedTab saved=closedTab;
        if(undoRow==null||undoRow.getParent()!=body)return;
        forgetClose();
        if(saved==null||SystemClock.elapsedRealtime()>=saved.deadline||!updateForeground
                ||destroyed||shuttingDown||isFinishing()||clearingData!=0||tabs.size()>=20)return;
        if(saved.last&&tabs.size()==1&&current==tabs.get(0)&&!current.privateTab
                &&current.session==null&&"about:blank".equals(current.url))tabs.clear();
        tabs.add(Math.min(saved.index,tabs.size()),saved.copy);
        if(saved.wasLastOrdinary)lastOrdinary=saved.copy;
        dismissDialog(body);
        if(saved.selected){
            loading.setVisibility(View.GONE);
            select(saved.copy);
        }
        else {refreshButtons();saveTabs();}
    }
    // GeckoView owns the Android Autofill delegate. Cyphra does not read,
    // transmit, cache or import credentials; the service is selected by the user
    // in Android settings. Preserve the existing ordinary TAB behavior.
    private static final String DEVICE_AUTOFILL_PREF="device-autofill";
    private boolean deviceAutofillAllowed(){
        return current!=null&&!current.privateTab&&store.booleanPref(DEVICE_AUTOFILL_PREF,true);
    }
    private void applyDeviceAutofill(boolean enabled){
        if(gecko==null)return;
        gecko.setAutofillEnabled(enabled);
        gecko.setImportantForAutofill(enabled?View.IMPORTANT_FOR_AUTOFILL_AUTO:
            View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
    }
    private void attachPasswordManagerSession(GeckoSession session){
        boolean allowed=deviceAutofillAllowed();
        // Clear the view delegate before attaching a private tab.
        if(!allowed)applyDeviceAutofill(false);
        gecko.setSession(session);
        if(allowed)applyDeviceAutofill(true);
    }
    private void showGecko(){
        clearStartupHome();
        homeFeedAbort.run();homeFeedAbort=()->{};homeAdsCount=null;homeAdsDetail=null;
        // Ordinary navigation keeps the same view/session. Detaching it destroys
        // the display surface and deactivates Gecko before reattaching it.
        if(gecko.getParent()==content&&content.getChildCount()==1&&content.getChildAt(0)==gecko){
            if(current!=null)traceNavigation("view-host-retained",current);return;
        }
        if(current!=null)traceNavigation("view-host-attach",current);
        content.removeAllViews();if(gecko.getParent()!=null)((android.view.ViewGroup)gecko.getParent()).removeView(gecko);content.addView(gecko,new FrameLayout.LayoutParams(-1,-1));
    }
    private void showHome(){
        lastLoadError=null;loadErrorUri=null;
        if(current==null){showHomeView();return;}
        prompts.dismissPending();
        if(current.session!=null){gecko.releaseSession();current.session.close();current.session=null;}
        current.canBack=false;current.canForward=false;current.security=null;current.url="about:blank";current.title="New tab";current.navigation.home();
        loading.setVisibility(View.GONE);address.setText("");showHomeView();saveTabs();
    }
    // Only the native ordinary Home already attached while protections initialized
    // may survive the very first Engine selection. Never cache a page or private tab.
    private View startupHome,startupWelcome;
    private boolean startupHomeHasRemoteWidget;
    private void clearStartupHome(){startupHome=null;startupWelcome=null;startupHomeHasRemoteWidget=false;}
    private boolean reuseStartupHome(boolean initial,boolean unowned,Tab tab){
        if(!StartupHomePolicy.reuse(initial,unowned,!tab.privateTab&&"about:blank".equals(tab.url),
                startupHome!=null&&startupHome.getParent()==content,startupHomeHasRemoteWidget))return false;
        // engineReady still opens the real first-run wizard. The legacy card
        // would have been omitted by the discarded second Home inflation.
        if(startupWelcome!=null&&store.booleanPref("welcome-dismissed",false)
                &&startupWelcome.getParent() instanceof android.view.ViewGroup)
            ((android.view.ViewGroup)startupWelcome.getParent()).removeView(startupWelcome);
        clearStartupHome();
        return true;
    }
    private TextView homeAdsCount,homeAdsDetail;
    private Runnable homeFeedAbort=()->{};
    private void refreshHomeProtection(){
        if(homeAdsCount==null||homeAdsDetail==null)return;
        if(engine==null||!engine.isReady()){
            boolean failed=engine!=null&&engine.homeProtectionFailed();
            homeAdsCount.setText(failed?R.string.widget_unavailable:R.string.widget_starting);
            homeAdsDetail.setText(R.string.widget_local_note);
        }else{
            homeAdsCount.setText(java.text.NumberFormat.getIntegerInstance().format(engine.homeBlocks()));
            homeAdsDetail.setText(R.string.widget_local_note);
        }
    }
    private void openHomeStudio(){
        new HomeStudio(this,store,appearance,this::applyAppearance,this::showAppearance,dialogs::add,()->homeFeedAbort.run()).show();
    }
    private void homeShields(LinearLayout body){
        if(HomeStudio.visible(store,"shields")){
            LinearLayout card=widgetCard(body,getString(R.string.widget_ads));
            homeAdsCount=text("",26,TEXT);homeAdsCount.setPadding(0,dp(6),0,dp(2));card.addView(homeAdsCount);
            homeAdsDetail=text("",13,MUTED);card.addView(homeAdsDetail);
            refreshHomeProtection();
            widgetAction(card,getString(R.string.widget_reset_count),()->dialogBuilder().setTitle(R.string.widget_reset_count)
                .setMessage(R.string.widget_reset_note).setPositiveButton(R.string.local_save,(d,w)->{
                    if(engine!=null)engine.resetHomeBlocks();refreshHomeProtection();
                }).setNegativeButton(R.string.local_cancel,null).show());
        }
    }
    private void homeRemote(LinearLayout body,String section){
        String city=store.stringPref(Appearance.PREFIX+"widget-city","");
        String provider=store.stringPref(HomeWidgetData.PROVIDER,"");
        String feed=store.stringPref(HomeWidgetData.FEED,"");
        boolean managed=WeatherCredential.configured(store);
        if("weather".equals(section)&&AppearancePanel.validCity(city)&&(managed||!HomeWidgetData.provider(provider).isEmpty()))
            remoteWidget(body,getString(R.string.widget_weather),"weather",(managed?"WeatherAPI":provider)+"|"+city,HomeWidgetData.WEATHER_FRESH,
                request->managed?HomeWidgetData.weatherApi(WeatherCredential.load(store),city,request):HomeWidgetData.weather(provider,city,request));
        if("headlines".equals(section)&&store.booleanPref(Appearance.PREFIX+"widget-news",false)&&HomeWidgetData.feedUri(feed)!=null)
            remoteWidget(body,getString(R.string.widget_news),"news",feed,HomeWidgetData.NEWS_FRESH,request->HomeWidgetData.rss(HomeWidgetData.fetch(HomeWidgetData.feedUri(feed),"application/rss+xml, application/atom+xml, application/xml, text/xml",request)));
    }
    private void emptyCollection(LinearLayout body,boolean stacked,String icon,String name,String action,Runnable open){
        LinearLayout row=new LinearLayout(this);
        row.setMinimumHeight(dp(52));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPaddingRelative(dp(8),dp(7),dp(8),dp(7));
        row.setBackground(selectable());
        row.setFocusable(true);
        row.setOnClickListener(v->open.run());
        ImageView glyph=new ImageView(this);
        glyph.setImageDrawable(new IconDrawable(icon,appearance.accentColor));
        row.addView(glyph,new LinearLayout.LayoutParams(dp(20),dp(20)));

        LinearLayout copy=new LinearLayout(this);
        copy.setOrientation(stacked?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
        copy.setGravity(Gravity.CENTER_VERTICAL);
        copy.setPaddingRelative(dp(12),0,0,0);
        TextView label=text(name,16,TEXT);
        label.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        copy.addView(label,stacked?new LinearLayout.LayoutParams(-1,-2):new LinearLayout.LayoutParams(0,-2,1));
        copy.addView(text(action,14,appearance.accentColor),new LinearLayout.LayoutParams(-2,-2));
        row.addView(copy,new LinearLayout.LayoutParams(0,-2,1));
        body.addView(row,new LinearLayout.LayoutParams(-1,-2));
    }
    private void homeQuickLinks(LinearLayout body,boolean narrow){
        java.util.List<HomeStudio.Link> links=HomeStudio.links(store);
        if(links.isEmpty()){
            emptyCollection(body,narrow,"plus","Quick links","Add links",this::openHomeStudio);
            return;
        }
        section(body,"Quick links");
        int layoutIndex=HomeStyle.LINKS.index(store);
        if(layoutIndex==2){
            for(HomeStudio.Link link:links)homeLink(body,link.title,host(link.url),()->navigate(link.url));
            return;
        }
        boolean tiles=layoutIndex==1;
        LinearLayout row=null;
        int columns=HomeStudio.columns(Math.min(getResources().getConfiguration().screenWidthDp,HomeStyle.homeWidth(store)),narrow,tiles);
        for(int i=0;i<links.size();i++){
            HomeStudio.Link link=links.get(i);
            if(i%columns==0){
                row=new LinearLayout(this);row.setMinimumHeight(dp(72));row.setBaselineAligned(false);
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(8);body.addView(row,lp);
            }
            View shortcut;
            if(tiles){
                TextView tile=text(link.title,14,TEXT);
                tile.setGravity(Gravity.CENTER);
                tile.setPadding(dp(8),dp(10),dp(8),dp(10));
                tile.setMinimumHeight(dp(80));
                tile.setMaxLines(3);
                tile.setEllipsize(android.text.TextUtils.TruncateAt.END);
                tile.setContentDescription(link.title+", "+host(link.url));
                tile.setBackground(shape(PANEL,18,LINE));
                tile.setForeground(selectable());
                tile.setFocusable(true);
                tile.setOnClickListener(v->navigate(link.url));
                shortcut=tile;
            }else shortcut=homeShortcut(link.title,host(link.url),()->navigate(link.url));
            LinearLayout.LayoutParams layout=new LinearLayout.LayoutParams(0,-2,1);
            if(i%columns!=columns-1)layout.setMarginEnd(dp(8));
            row.addView(shortcut,layout);
        }
        int leftover=links.size()%columns;
        if(leftover>0)for(int i=leftover;i<columns;i++){
            // Empty cells match the gutters of complete rows.
            LinearLayout.LayoutParams empty=new LinearLayout.LayoutParams(0,0,1);
            if(i<columns-1)empty.setMarginEnd(dp(8));
            row.addView(new View(this),empty);
        }
    }
    private LinearLayout widgetCard(LinearLayout parent,String name){
        LinearLayout card=column(); int pad=dp(appearance.compact()?12:16);
        card.setPadding(pad,pad,pad,dp(10));
        card.setBackground(appearance.surface(this,PANEL,16));
        boolean split=parent.getOrientation()==LinearLayout.HORIZONTAL;
        LinearLayout.LayoutParams lp=split?new LinearLayout.LayoutParams(0,-1,1):new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(12); if(split&&parent.getChildCount()>0)lp.setMarginStart(dp(10));
        parent.addView(card,lp);
        TextView heading=text(name,16,TEXT);
        heading.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        heading.setAccessibilityHeading(true);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        String icon=name.equals(getString(R.string.widget_ads))?"shield":
            name.equals(getString(R.string.widget_weather))?"sun":
            name.equals(getString(R.string.widget_news))?"news":
            name.equals("Bookmarks")?"bookmark":"plus";
        IconDrawable glyph=new IconDrawable(icon,appearance.accentColor);
        glyph.setBounds(0,0,dp(20),dp(20));
        heading.setCompoundDrawablesRelative(glyph,null,null,null);
        heading.setCompoundDrawablePadding(dp(8));
        heading.setPadding(0,0,0,dp(6));
        card.addView(heading);
        return card;
    }
    private void widgetAction(LinearLayout card,String title,Runnable run){
        TextView action=text(title,13,appearance.accentColor);
        action.setMinimumHeight(dp(48));action.setGravity(Gravity.CENTER_VERTICAL);action.setBackground(selectable());
        action.setFocusable(true);action.setOnClickListener(v->run.run());card.addView(action);
    }
    private final ExecutorService homeNetwork=Executors.newSingleThreadExecutor();
    private interface WidgetLoad { JSONObject load(HomeWidgetData.Request request) throws Exception; }
    private void remoteWidget(LinearLayout parent,String title,String kind,String key,long fresh,WidgetLoad loader){
        // Its initial update returns while there is no ordinary selected tab;
        // a real second render after selection is required for opt-in feeds.
        if(!ready&&current==null)startupHomeHasRemoteWidget=true;
        LinearLayout card=widgetCard(parent,title);
        LinearLayout contents=column();card.addView(contents);
        TextView footer=text("",12,MUTED);footer.setPadding(0,dp(4),0,0);card.addView(footer);
        final String cacheKey="widget-cache-"+kind;
        final boolean[] stopped={false},running={false};
        final HomeWidgetData.Request[] pending={null};
        Runnable last=homeFeedAbort;homeFeedAbort=()->{
            stopped[0]=true;if(pending[0]!=null)pending[0].cancel();last.run();
        };
        java.util.function.Consumer<Boolean> update=manual->{
            if(stopped[0]||running[0]||destroyed||current==null||current.privateTab)return;
            JSONObject hit=null; long age=Long.MAX_VALUE,lastFetched=0;
            try{
                JSONObject entry=new JSONObject(store.stringPref(cacheKey,""));
                if(key.equals(entry.optString("key"))){
                    lastFetched=entry.getLong("time");age=HomeWidgetData.cacheAge(System.currentTimeMillis(),lastFetched);if(HomeWidgetData.hasSavedSnapshot(age))hit=entry.getJSONObject("payload");
                }
            }catch(Exception ignored){}
            if(hit!=null)renderWidget(contents,kind,hit);
            if(!homeNetworkAvailable()){
                if(hit!=null)footer.setText("Offline · "+homeDataTime(lastFetched));
                else{contents.removeAllViews();contents.addView(text("Offline · No saved data",14,MUTED));footer.setText("");}
                return;
            }
            if(hit!=null&&!HomeWidgetData.needsFetch(age,fresh,manual)){footer.setText(homeDataTime(lastFetched));return;}
            if(hit==null){contents.removeAllViews();contents.addView(text(getString(R.string.widget_loading),14,MUTED));}
            footer.setText(hit==null?"":getString(R.string.widget_updating));
            JSONObject previous=hit;long previousFetched=lastFetched;running[0]=true;
            HomeWidgetData.Request request=new HomeWidgetData.Request();
            pending[0]=request;
            homeNetwork.execute(()->{
                JSONObject got=null;
                try(HomeWidgetData.Request token=request){token.remaining();got=loader.load(token);}
                catch(Exception ignored){}
                JSONObject result=got;
                runOnUiThread(()->{
                    running[0]=false;pending[0]=null;
                    if(stopped[0]||destroyed||current==null||current.privateTab)return;
                    if(result!=null){
                        try{store.setStringPref(cacheKey,new JSONObject().put("key",key).put("time",System.currentTimeMillis()).put("payload",result).toString());}catch(Exception ignored){}
                        renderWidget(contents,kind,result);footer.setText(homeDataTime(System.currentTimeMillis()));
                    }else if(previous!=null){footer.setText(getString(R.string.widget_stale)+" · "+homeDataTime(previousFetched));}
                    else{contents.removeAllViews();contents.addView(text(getString(R.string.widget_offline),14,MUTED));footer.setText("");}
                });
            });
        };
        widgetAction(card,getString(R.string.widget_refresh),()->update.accept(true));
        if("weather".equals(kind)){
            boolean managed=key.startsWith("WeatherAPI|");
            widgetAction(card,managed?"Weather data by WeatherAPI.com":getString(R.string.widget_weather_credit),
                ()->navigate(managed?"https://www.weatherapi.com/":"https://open-meteo.com/en/license"));
        }
        update.accept(false);
    }
    private boolean homeNetworkAvailable(){
        android.net.ConnectivityManager cm=(android.net.ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
        return cm==null||cm.getActiveNetwork()!=null;
    }
    private String homeDataTime(long when){
        return "Updated "+java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.SHORT).format(new java.util.Date(when));
    }
    private void renderWidget(LinearLayout box,String kind,JSONObject card){
        box.removeAllViews();
        if("weather".equals(kind)){
            if(!(card.opt("temperature") instanceof Number)){
                box.addView(text(getString(R.string.widget_unavailable),14,MUTED));
                return;
            }
            TextView value=text(card.optInt("temperature")+" °C",30,appearance.accentColor);
            box.addView(value);
            box.addView(text(card.optString("place")+" · "+card.optString("condition"),13,MUTED));
            if(card.optLong("observedAt",0)>0)box.addView(text("Observed "+java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
                .format(new java.util.Date(card.optLong("observedAt"))),12,MUTED));
            JSONArray days=card.optJSONArray("days");
            if(days!=null)for(int i=0;i<days.length();i++){
                JSONObject day=days.optJSONObject(i);if(day==null)continue;
                TextView forecast=text(day.optString("date")+"  "+day.optInt("low")+"° / "+day.optInt("high")+"°  "+day.optString("condition"),12,TEXT);
                forecast.setPadding(0,dp(5),0,0);box.addView(forecast);
            }
        } else {
            JSONArray items=card.optJSONArray("items");
            if(items!=null)for(int i=0;i<items.length();i++){
                JSONObject entry=items.optJSONObject(i);if(entry==null)continue;
                String url=entry.optString("url");
                if(HomeWidgetData.https(url)!=null){
                    String source=entry.optString("source"),date=entry.optString("date");
                    if(source.equals("freemalta.com")||source.equals("www.freemalta.com"))source="FreeMalta";
                    homeLink(box,entry.optString("title"),source+(date.isEmpty()?"":" · "+date),()->navigate(url));
                }
            }
            if(box.getChildCount()==0)box.addView(text(getString(R.string.widget_no_headlines),14,MUTED));
        }
    }
    // Use the browser's real address entry, not a second search engine or web form.
    private void focusHomeAddress(){
        if(!ready||address==null||!address.isEnabled()){toast("The browser is still starting.");return;}
        address.requestFocus();
        InputMethodManager keyboard=(InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);
        if(keyboard!=null)keyboard.showSoftInput(address,InputMethodManager.SHOW_IMPLICIT);
    }
    private View homeSearch(){
        LinearLayout search=new LinearLayout(this);
        search.setGravity(Gravity.CENTER_VERTICAL);
        search.setPaddingRelative(dp(16),dp(10),dp(14),dp(10));
        search.setMinimumHeight(dp(54));
        search.setBackground(appearance.surface(this,PANEL,24));
        search.setForeground(selectable());
        search.setFocusable(true);
        search.setContentDescription("Search or enter an address");
        ImageView glyph=new ImageView(this);
        glyph.setImageDrawable(new IconDrawable("search",appearance.accentColor));
        search.addView(glyph,new LinearLayout.LayoutParams(dp(24),dp(24)));
        TextView hint=text("Search or enter an address",16,MUTED);
        hint.setPaddingRelative(dp(12),0,dp(6),0);
        search.addView(hint,new LinearLayout.LayoutParams(0,-2,1));
        ImageView arrow=new ImageView(this);
        arrow.setImageDrawable(new IconDrawable("forward",appearance.accentColor));
        search.addView(arrow,new LinearLayout.LayoutParams(dp(18),dp(18)));
        // A single accessible target; the visual label is already announced by its parent.
        glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        hint.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        search.setOnClickListener(v->focusHomeAddress());
        return search;
    }
    private void showHomeView(){
        // Native Home contains no website login fields.
        applyDeviceAutofill(false);
        clearStartupHome();
        final boolean preReadyOrdinary=!ready&&current==null;
        homeFeedAbort.run();homeFeedAbort=()->{};
        content.removeAllViews();
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setVerticalScrollBarEnabled(false);
        FrameLayout canvas=new FrameLayout(this);scroll.addView(canvas);
        // Measure the window after insets. A split-screen pane can be much
        // smaller than the physical display, particularly on tablets.
        int width=getResources().getConfiguration().screenWidthDp;
        boolean narrow=width<360||getResources().getConfiguration().fontScale*appearance.textScale>1.2f;
        boolean privateTab=current!=null&&current.privateTab;
        int spacing=privateTab?0:HomeStyle.SPACING.index(store);
        int inset=dp(narrow?12:spacing==1?12:spacing==2?24:18);
        int top=spacing==1?6:spacing==2?28:appearance.compact()?8:16;
        LinearLayout body=column();
        body.setPadding(inset,dp(top),inset,dp(spacing==2?30:18));
        FrameLayout.LayoutParams page=new FrameLayout.LayoutParams(-1,-2,Gravity.TOP|Gravity.CENTER_HORIZONTAL);
        canvas.addView(body,page);
        final int homeWidth=dp(privateTab?600:HomeStyle.homeWidth(store));
        canvas.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            int available=r-l;
            if(available>0&&page.width!=Math.min(available,homeWidth)){
                page.width=Math.min(available,homeWidth);body.setLayoutParams(page);
            }
        });
        boolean centered="center".equals(appearance.homeAlignment);
        if(!privateTab)canvas.setBackground(HomeStyle.background(store,appearance.accentColor,TEXT,BG,getResources().getDisplayMetrics().density));
        LinearLayout identity=new LinearLayout(this);
        identity.setGravity(Gravity.CENTER_VERTICAL|(centered?Gravity.CENTER_HORIZONTAL:Gravity.START));
        ImageView brand=new ImageView(this);
        brand.setImageResource(R.drawable.ic_logo);
        brand.setImageTintList(android.content.res.ColorStateList.valueOf(appearance.accentColor));
        brand.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams mark=new LinearLayout.LayoutParams(dp(narrow?30:36),dp(narrow?30:36));
        mark.setMarginEnd(dp(12));identity.addView(brand,mark);
        TextView title=text(BuildConfig.HOME?"Cyphra Home":"Cyphra",narrow?23:29,TEXT);
        if(BuildConfig.HOME){
            android.text.SpannableString wordmark=new android.text.SpannableString(title.getText());
            wordmark.setSpan(new android.text.style.ForegroundColorSpan(appearance.accentColor),
                "Cyphra ".length(),wordmark.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            title.setText(wordmark);
        }
        title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        title.setLetterSpacing(-.035f);title.setAccessibilityHeading(true);
        identity.addView(title);
        if(!privateTab){
            LinearLayout masthead=column();masthead.setPadding(dp(6),0,dp(6),dp(4));
            masthead.addView(identity);
            if(store.booleanPref(Appearance.PREFIX+"home-date",true)){
                TextView date=text(java.text.DateFormat.getDateInstance(java.text.DateFormat.FULL).format(new java.util.Date()),14,MUTED);
                date.setPadding(0,dp(2),0,0);
                date.setGravity(centered?Gravity.CENTER_HORIZONTAL:Gravity.START);
                masthead.addView(date);
            }
            body.addView(masthead);
        }else body.addView(identity);
        String context=privateTab?"Private tab":BuildConfig.HOME?"":BuildConfig.TEAM?"Byte Team · "+(workMode()?"Work":"Personal"):(workMode()?"Work profile":"");
        if(!context.isEmpty()){
            TextView profile=text(context,13,MUTED);
            profile.setGravity(centered?Gravity.CENTER_HORIZONTAL:Gravity.START);
            profile.setPadding(0,dp(5),0,0);body.addView(profile);
        }

        // All home layouts, including private tabs, can open the same real address bar.
        LinearLayout.LayoutParams searchLayout=new LinearLayout.LayoutParams(-1,-2);
        searchLayout.topMargin=dp(spacing==1?10:spacing==2?24:16);
        searchLayout.bottomMargin=dp(4);
        body.addView(homeSearch(),searchLayout);

        if(!privateTab && !store.booleanPref("welcome-dismissed",false)){
            LinearLayout welcome=column();
            if(preReadyOrdinary)startupWelcome=welcome;
            welcome.setBackground(appearance.searchSurface(this,PANEL));
            LinearLayout.LayoutParams welcomeLayout=new LinearLayout.LayoutParams(-1,-2);
            welcomeLayout.topMargin=dp(16);
            body.addView(welcome,welcomeLayout);
            Runnable dismiss=()->{
                store.setBooleanPref("welcome-dismissed",true);
                welcome.setVisibility(View.GONE);
            };
            row(welcome,getString(R.string.welcome_start,getString(R.string.app_name)),
                getString(R.string.welcome_detail),()->{dismiss.run();showAppearance();});
            row(welcome,getString(R.string.local_organize),null,this::organize);
            if(canImport())row(welcome,getString(R.string.import_title),null,this::chooseImport);
            row(welcome,getString(R.string.welcome_skip),null,()->{
                dismiss.run();
                if(!address.isInTouchMode())address.requestFocus();
            });
        }
        if(!privateTab&&appearance.quickActions){
            LinearLayout actions=new LinearLayout(this);actions.setGravity(Gravity.CENTER_VERTICAL);
            actions.setBaselineAligned(false);actions.setBackground(appearance.surface(this,PANEL,18));
            LinearLayout.LayoutParams actionLayout=new LinearLayout.LayoutParams(-1,-2);actionLayout.topMargin=dp(8);body.addView(actions,actionLayout);
            if(BuildConfig.HOME)homeAction(actions,"history","History",()->showSaved(true));
            else homeAction(actions,"bookmark","Bookmarks",()->showSaved(false));
            homeAction(actions,"private","Private tab",()->newTab(true,null));
            homeAction(actions,"tune","Customize Home",this::openHomeStudio);
        }
        if(!privateTab&&!appearance.quickActions){
            TextView customize=text("Customize Home",14,appearance.accentColor);
            customize.setMinimumHeight(dp(48));customize.setGravity(Gravity.CENTER);
            IconDrawable tune=new IconDrawable("tune",appearance.accentColor);
            tune.setBounds(0,0,dp(20),dp(20));customize.setCompoundDrawablesRelative(null,null,tune,null);
            customize.setCompoundDrawablePadding(dp(6));customize.setPaddingRelative(dp(15),0,dp(15),0);
            customize.setBackground(selectable());customize.setFocusable(true);
            customize.setOnClickListener(v->openHomeStudio());
            body.addView(customize,new LinearLayout.LayoutParams(-1,-2));
        }
        homeAdsCount=null;homeAdsDetail=null;
        if(!privateTab)for(String module:HomeStudio.order(store)){
            if(!HomeStudio.visible(store,module))continue;
            int first=body.getChildCount();
            switch(module){
                case "shortcuts":homeQuickLinks(body,narrow);break;
                case "bookmarks":homeBookmarks(body,narrow);break;
                case "shields":homeShields(body);break;
                case "weather":case "headlines":homeRemote(body,module);break;
            }
            if(spacing==2&&body.getChildCount()>first){
                android.view.View v=body.getChildAt(first);
                if(v.getLayoutParams() instanceof LinearLayout.LayoutParams){
                    LinearLayout.LayoutParams layout=(LinearLayout.LayoutParams)v.getLayoutParams();
                    layout.topMargin+=dp(10);v.setLayoutParams(layout);
                }
            }
        }
        if(!privateTab&&appearance.reading){
            section(body,"Security reading");
            homeLink(body,"CISA","Alerts and advisories",()->navigate("https://www.cisa.gov/news-events/cybersecurity-advisories"));
            homeLink(body,"PortSwigger","Research and web security",()->navigate("https://portswigger.net/research"));
            homeLink(body,"NCSC","Guidance and news",()->navigate("https://www.ncsc.gov.uk/section/keep-up-to-date/all-blogs"));
        }
        if(privateTab){
            TextView notice=text("Private tabs close when Cyphra exits.",13,MUTED);
            notice.setPadding(0,dp(14),0,dp(4));body.addView(notice);
        }
        content.addView(scroll,new FrameLayout.LayoutParams(-1,-1));
        if(preReadyOrdinary)startupHome=scroll;
        refreshButtons();
    }
    private void homeBookmarks(LinearLayout body,boolean narrow){
        JSONArray bookmarks=store==null?new JSONArray():store.bookmarks();
        if(appearance.bookmarks){
            LinearLayout gridRow=null;int shown=0;
            if(bookmarks.length()==0){
                emptyCollection(body,narrow,"bookmark","Bookmarks","Import",this::chooseImport);
                return;
            }
            section(body,"Bookmarks");
            for(int i=0;i<Math.min(appearance.bookmarkCount,bookmarks.length());i++){
                JSONObject bookmark=bookmarks.optJSONObject(i);if(bookmark==null)continue;String url=bookmark.optString("url");
                if(!narrow&&"grid".equals(appearance.homeLayout)){
                    if(shown%2==0){gridRow=new LinearLayout(this);LinearLayout.LayoutParams layout=new LinearLayout.LayoutParams(-1,-2);layout.bottomMargin=dp(8);body.addView(gridRow,layout);}
                    View shortcut=homeShortcut(bookmark.optString("title",host(url)),host(url),()->navigate(url));
                    LinearLayout.LayoutParams layout=new LinearLayout.LayoutParams(0,-1,1);if(shown%2==0)layout.setMarginEnd(dp(8));gridRow.addView(shortcut,layout);shown++;
                }else homeLink(body,bookmark.optString("title",host(url)),host(url),()->navigate(url));
            }
            if(gridRow!=null&&shown%2==1)gridRow.addView(new View(this),new LinearLayout.LayoutParams(0,0,1));
        }
    }
    private void homeAction(LinearLayout parent,String icon,String label,Runnable action){
        LinearLayout item=new LinearLayout(this);item.setGravity(Gravity.CENTER);item.setMinimumHeight(dp(48));item.setPadding(dp(4),dp(6),dp(4),dp(6));item.setBackground(selectable());item.setFocusable(true);
        boolean stacked=Math.min(getResources().getConfiguration().screenWidthDp,HomeStyle.homeWidth(store))<540
            ||getResources().getConfiguration().fontScale*appearance.textScale>1.15f;
        if(stacked)item.setOrientation(LinearLayout.VERTICAL);
        ImageView image=new ImageView(this);image.setImageDrawable(new IconDrawable(icon,appearance.accentColor));item.addView(image,new LinearLayout.LayoutParams(dp(18),dp(18)));
        TextView title=text(label,13,TEXT);title.setGravity(Gravity.CENTER);title.setPaddingRelative(stacked?0:dp(8),stacked?dp(4):0,0,0);item.addView(title);item.setOnClickListener(v->action.run());parent.addView(item,new LinearLayout.LayoutParams(0,-2,1));
    }
    private void homeLink(LinearLayout body,String title,String detail,Runnable action){
        LinearLayout item=new LinearLayout(this);item.setGravity(Gravity.CENTER_VERTICAL);
        item.setMinimumHeight(dp(54));item.setBackground(selectable());item.setFocusable(true);
        item.setPadding(0,dp(appearance.compact()?7:10),0,dp(appearance.compact()?7:10));
        LinearLayout copy=column();
        TextView label=text(title,15,TEXT);label.setMaxLines(2);label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        TextView sub=text(detail,13,MUTED);sub.setPadding(0,dp(2),0,0);sub.setMaxLines(2);sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        copy.addView(label);copy.addView(sub);item.addView(copy,new LinearLayout.LayoutParams(0,-2,1));
        ImageView arrow=new ImageView(this);arrow.setImageDrawable(new IconDrawable("forward",MUTED));
        item.addView(arrow,new LinearLayout.LayoutParams(dp(16),dp(16)));
        item.setOnClickListener(v->action.run());body.addView(item,new LinearLayout.LayoutParams(-1,-2));
    }
    private View homeShortcut(String title,String domain,Runnable action){
        LinearLayout item=column();item.setPadding(dp(14),dp(14),dp(14),dp(14));item.setFocusable(true);item.setMinimumHeight(dp(72));item.setBackground(shape(PANEL,14,LINE));item.setForeground(selectable());
        TextView label=text(title,15,TEXT);
        label.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        label.setMaxLines(2);label.setEllipsize(android.text.TextUtils.TruncateAt.END);item.addView(label);
        TextView detail=text(domain,12,MUTED);detail.setSingleLine(true);detail.setEllipsize(android.text.TextUtils.TruncateAt.END);detail.setPadding(0,dp(5),0,0);item.addView(detail);item.setOnClickListener(v->action.run());return item;
    }
    private void refreshButtons(){
        if(back==null)return;back.setAlpha(current!=null&&current.canBack?.9f:.35f);forward.setAlpha(current!=null&&current.canForward?.9f:.35f);
        modeLabel.setText(current!=null&&current.privateTab?"Private":workMode()?"Work":"Personal");
        modeLabel.setContentDescription(modeLabel.getText()+", switch Work or Personal profile");
        if(current!=null&&current.privateTab)getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if(Build.VERSION.SDK_INT>=33)setRecentsScreenshotEnabled(!workMode()&&(current==null||!current.privateTab));
        if(tabCount!=null)tabCount.setText(Integer.toString(Math.max(1,tabs.size())));
    }
    private void saveTabs(){
        if(store==null||!tabsRestored)return;
        JSONArray saved=new JSONArray();int selected=0;
        for(Tab tab:tabs)if(!tab.privateTab){
            if(tab==lastOrdinary)selected=saved.length();
            JSONObject o=new JSONObject();try{o.put("url",tab.url);o.put("title",tab.title);if(tab.group!=0)o.put("group",tab.group);}catch(JSONException ignored){}saved.put(o);
        }
        store.saveTabs(saved,selected);
    }
    private void backAction(){if(fullScreen&&current!=null&&current.session!=null){current.session.exitFullScreen();return;}if(current!=null&&current.canBack&&current.session!=null){current.session.goBack();return;}if(current!=null&&!current.url.equals("about:blank")){showHome();return;}moveTaskToBack(true);}
    // Stable slots keep local membership independent of the displayed name.
    private String slotKey(boolean folder,int slot){
        return (folder?"local-folder-":"local-group-")+slot;
    }
    private String slotName(boolean folder,int slot){
        return store.stringPref(slotKey(folder,slot),"");
    }
    private void organize(){
        if(current==null||current.privateTab)return;
        LinearLayout body=column();
        for(boolean folder:new boolean[]{false,true}){
            section(body,getString(folder?R.string.local_folders:R.string.local_groups));
            for(int index=1;index<=2;index++){
                final int slot=index;
                String name=slotName(folder,slot);
                String suggestion=getString(slot==1?R.string.local_reading:R.string.local_projects);
                row(body,name.isEmpty()?suggestion:name,getString(name.isEmpty()?R.string.local_create:R.string.local_edit),
                    ()->{dismissDialog(body);editSlot(folder,slot,suggestion);});
            }
        }
        dialog(getString(R.string.local_organize),body);
    }
    private void editSlot(boolean folder,int slot,String suggestion){
        LinearLayout body=column();
        body.setPadding(dp(16),0,dp(16),0);
        String old=slotName(folder,slot);
        EditText name=input(getString(R.string.local_name));
        name.setSingleLine(true);
        name.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(60)});
        name.setText(old.isEmpty()?suggestion:old);
        body.addView(name);
        row(body,getString(R.string.local_members),getString(R.string.local_hint),null);
        Map<Tab,CheckBox> tabChoices=new LinkedHashMap<>();
        Map<String,CheckBox> bookmarkChoices=new LinkedHashMap<>();
        if(folder){
            JSONArray entries=store.bookmarks();
            for(int i=0;i<entries.length();i++){
                JSONObject entry=entries.optJSONObject(i);
                if(entry==null)continue;
                String url=entry.optString("url");
                bookmarkChoices.put(url,member(body,entry.optString("title")+" · "+host(url),entry.optInt("folder")==slot));
            }
        }else{
            for(Tab tab:tabs)if(!tab.privateTab)tabChoices.put(tab,member(body,tab.title,tab.group==slot));
        }
        ScrollView scroll=new ScrollView(this);
        scroll.addView(body);
        AlertDialog editor=dialogBuilder()
            .setTitle(getString(folder?R.string.local_folders:R.string.local_groups))
            .setView(scroll).setNegativeButton(R.string.local_cancel,null)
            .setNeutralButton(old.isEmpty()?null:getString(R.string.local_remove),null)
            .setPositiveButton(R.string.local_save,null).show();
        View.OnClickListener save=button->{
            boolean remove=button==editor.getButton(AlertDialog.BUTTON_NEUTRAL);
            String value=remove?"":name.getText().toString().trim();
            if(!remove&&(value.isEmpty()||value.equalsIgnoreCase(slotName(folder,3-slot)))){
                name.setError(getString(R.string.local_invalid));name.requestFocus();return;
            }
            if(current==null||current.privateTab)return;
            try{
                if(folder){
                    Map<String,Boolean> choices=new HashMap<>();
                    bookmarkChoices.forEach((url,box)->choices.put(url,!remove&&box.isChecked()));
                    store.saveFolder(slotKey(true,slot),value,slot,choices);
                }else{
                    store.setStringPref(slotKey(false,slot),value);
                    tabChoices.forEach((tab,box)->{
                        if(!remove&&box.isChecked())tab.group=slot;
                        else if(tab.group==slot)tab.group=0;
                    });
                    saveTabs();
                }
            }catch(IllegalStateException error){
                toast(getString(R.string.local_error));return;
            }
            editor.dismiss();
            if(folder)showSaved(false);else showTabs();
        };
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(save);
        if(!old.isEmpty())editor.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(save);
    }
    private CheckBox member(LinearLayout body,String title,boolean selected){
        CheckBox box=new CheckBox(this);
        box.setText(title);box.setTextColor(TEXT);box.setChecked(selected);
        box.setMinHeight(dp(48));body.addView(box);return box;
    }
    private void organizationLinks(LinearLayout body,boolean folder){
        if(current==null||current.privateTab)return;
        for(int index=1;index<=2;index++){
            final int slot=index;
            String name=slotName(folder,slot);
            if(!name.isEmpty())row(body,name,getString(R.string.local_open),()->{
                dismissDialog(body);
                if(folder)showSaved(false,slot);else showTabs(slot);
            });
        }
    }
    // Local filtering only: no URL paths, network lookup, history mutation or persisted search text.
    private static final class LocalRow {
        final View view; final String title,site;
        LocalRow(View view,String title,String site){this.view=view;this.title=LocalListSearch.normalized(title);this.site=LocalListSearch.normalized(site);}
    }
    private final class LocalListFilter {
        final ArrayList<LocalRow> rows=new ArrayList<>();
        final EditText field;
        final TextView count;
        LocalListFilter(LinearLayout body,String placeholder){
            LinearLayout strip=new LinearLayout(MainActivity.this);strip.setGravity(Gravity.CENTER_VERTICAL);
            strip.setPadding(dp(16),dp(8),dp(12),dp(3));
            field=new EditText(MainActivity.this);field.setSingleLine(true);field.setHint(placeholder);
            field.setContentDescription(placeholder);field.setTextColor(TEXT);field.setHintTextColor(MUTED);
            field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            field.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING|android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
            field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            field.setSaveEnabled(false);
            field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(120)});
            strip.addView(field,new LinearLayout.LayoutParams(0,dp(48),1));
            strip.addView(iconButton("close","Clear search",()->field.setText("")),new LinearLayout.LayoutParams(dp(48),dp(48)));
            body.addView(strip);
            count=text("",12,MUTED);count.setPadding(dp(16),0,dp(16),dp(8));
            count.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);body.addView(count);
            field.addTextChangedListener(new android.text.TextWatcher(){
                public void beforeTextChanged(CharSequence s,int start,int count,int after){}
                public void onTextChanged(CharSequence s,int start,int before,int count){apply();}
                public void afterTextChanged(android.text.Editable s){}
            });
        }
        void add(View row,String title,String site){rows.add(new LocalRow(row,title,site));}
        void apply(){
            String[] words=LocalListSearch.normalized(field.getText().toString()).split(" +");
            int shown=0;
            for(LocalRow item:rows){
                boolean match=LocalListSearch.matchesWords(words,item.title,item.site);
                item.view.setVisibility(match?View.VISIBLE:View.GONE);if(match)shown++;
            }
            count.setText(shown==0?(rows.isEmpty()?"No entries yet":"No matching entries"):shown+" of "+rows.size()+" entries");
        }
    }
    private void showTabs(){showTabs(0);}
    private void showTabs(int group){
        LinearLayout body=column();
        if(closedTab!=null){
            undoRow=row(body,"Undo close tab","Reopen the last standard tab",()->undoClose(body));
            undoRow.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        }
        int index=0;
        LinearLayout actions=new LinearLayout(this);
        homeAction(actions,"plus","New tab",()->{newTab(false,null);dismissDialog(body);});
        homeAction(actions,"private","New private tab",()->{newTab(true,null);dismissDialog(body);});
        if(group==0){body.addView(actions);organizationLinks(body,false);}
        else row(body,slotName(false,group),getString(R.string.local_edit),()->{dismissDialog(body);editSlot(false,group,"");});
        LocalListFilter filter=new LocalListFilter(body,"Search tabs");
        for(Tab tab:new ArrayList<>(tabs)){
            if(group!=0&&(tab.privateTab||tab.group!=group))continue;
            boolean active=tab==current;
            LinearLayout item=new LinearLayout(this);item.setGravity(Gravity.CENTER_VERTICAL);
            if(active&&BuildConfig.HOME)item.setBackgroundColor(PANEL);
            else if(active)item.setBackgroundColor((appearance.accentColor&0x00ffffff)|0x16000000);
            LinearLayout select=column();select.setPaddingRelative(dp(16),dp(11),dp(8),dp(11));
            select.setMinimumHeight(dp(52));select.setGravity(Gravity.CENTER_VERTICAL);
            select.setBackground(selectable());select.setFocusable(true);select.setSelected(active);
            String name="about:blank".equals(tab.url)?"New tab":tab.title;
            TextView label=text(name,15,TEXT);label.setMaxLines(2);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            if(active)label.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
            select.addView(label);
            String domain=host(tab.url);
            String detail=(active?"Current · ":"")+(tab.privateTab?"Private · ":"")+(domain.isEmpty()?("about:blank".equals(tab.url)?"Home":"Local page"):domain);
            TextView subtitle=text(detail,12,MUTED);subtitle.setPadding(0,dp(3),0,0);
            subtitle.setMaxLines(2);subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
            select.addView(subtitle);
            select.setOnClickListener(v->{select(tab);dismissDialog(body);});
            item.addView(select,new LinearLayout.LayoutParams(0,-2,1));
            item.addView(iconButton("close","Close tab "+(++index),()->{close(tab);dismissDialog(body);showTabs(group);}),new LinearLayout.LayoutParams(dp(48),dp(48)));
            body.addView(item);filter.add(item,name,domain);
        }
        filter.apply();
        AlertDialog list=dialog(BuildConfig.HOME?"Tabs":"Tabs · "+(workMode()?"Work":"Personal"),body);
        list.setOnDismissListener(d->{
            if(undoRow!=null&&undoRow.getParent()==body)forgetClose();
        });
        list.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        if(undoRow!=null)undoRow.requestFocus();
    }
    private void showModes(){if(BuildConfig.HOME)return;dialogBuilder().setTitle("Profiles").setMessage("Work and Personal keep separate cookies, bookmarks and settings. Switching closes the current profile; its ordinary tabs are restored next time.")
        .setItems(new String[]{"Work · stricter protection","Personal · everyday browsing"},(d,w)->{
            if((w==0)==workMode())return;Intent intent=new Intent(this,LauncherActivity.class).putExtra("mode",w==0?"work":"personal").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);startActivity(intent);
        }).show();}
    private void showMenu(){
        ArrayList<String> actions=new ArrayList<>(Arrays.asList("New tab","New private tab","Reload","Forward","Bookmarks","History","Downloads","Save bookmark","Desktop site","Share page","Site information"));
        if(BuildConfig.HOME){
            if(current==null||!BrowserStore.isWebURL(current.url)){
                actions.removeAll(Arrays.asList("Save bookmark","Share page","Site information"));
            }else if(current.privateTab)actions.remove("Save bookmark");
        }else actions.add("Tools");
        if(current!=null&&BrowserStore.isWebURL(current.url)){
            int share=actions.indexOf("Share page");
            actions.add(share+1,"Copy link without tracking");actions.add(share+2,"Share link without tracking");
        }
        if(ordinaryReady())actions.add("Passwords");
        actions.add("Settings");
        dialogBuilder().setTitle(getString(R.string.app_name)).setItems(actions.toArray(new String[0]),(d,w)->{switch(actions.get(w)){
            case "New tab":newTab(false,null);break;case "New private tab":newTab(true,null);break;case "Reload":reloadPage();break;
            case "Forward":if(current!=null&&current.session!=null)current.session.goForward();break;case "Bookmarks":showSaved(false);break;case "History":showSaved(true);break;case "Save bookmark":bookmark();break;
            case "Desktop site":if(current!=null&&current.session!=null){current.desktop=!current.desktop;current.session.getSettings().setUserAgentMode(current.desktop?GeckoSessionSettings.USER_AGENT_MODE_DESKTOP:GeckoSessionSettings.USER_AGENT_MODE_MOBILE);current.session.reload();}break;
            case "Downloads":showWebsiteDownloads();break;
            case "Share page":if(current!=null&&BrowserStore.isWebURL(current.url))startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,current.url),"Share page"));break;
            case "Copy link without tracking":if(current!=null)cleanLink(current.url,false);break;
            case "Share link without tracking":if(current!=null)cleanLink(current.url,true);break;
            case "Site information":siteInfo();break;case "Tools":showTools();break;case "Passwords":showPasswordManager();break;case "Settings":showSettings();break;
        }}).show();
    }
    private void showSaved(boolean history){showSaved(history,0);}
    private void showSaved(boolean history,int folder){
        JSONArray entries=history?store.history():store.bookmarks();LinearLayout body=column();
        if(folder!=0)row(body,slotName(true,folder),getString(R.string.local_edit),()->{dismissDialog(body);editSlot(true,folder,"");});
        else if(!history)organizationLinks(body,true);
        if(entries.length()==0)row(body,history?"No saved history":"No bookmarks yet",history?(workMode()?"History is off by default in Work.":"The pages you visit will appear here when history is on."):"Save a page from the menu.",null);
        LocalListFilter filter=new LocalListFilter(body,history?"Search history":"Search bookmarks");
        for(int i=0;i<entries.length();i++){JSONObject item=entries.optJSONObject(i);if(item==null||(folder!=0&&item.optInt("folder")!=folder))continue;String url=item.optString("url");String title=item.optString("title",host(url)),site=host(url);View entry=row(body,title,site,()->{navigate(url);dismissDialog(body);});filter.add(entry,title,site);
            if(!history)entry.setOnLongClickListener(v->{dialogBuilder().setTitle("Remove bookmark?").setMessage(item.optString("title",url)).setPositiveButton("Remove",(d,w)->{store.removeBookmark(url);dismissDialog(body);showSaved(false);}).setNegativeButton("Cancel",null).show();return true;});}
        filter.apply();
        if(history&&entries.length()>0)row(body,"Clear history","",()->{forgetClose();store.clearHistory();dismissDialog(body);showSaved(true);});
        AlertDialog library=dialog(history?"History":"Bookmarks",body);
        library.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
    }
    private void bookmark(){if(current==null||!BrowserStore.isWebURL(current.url)){toast("Open a website to save it.");return;}if(current.privateTab){toast("Bookmarks are disabled in private tabs.");return;}store.addBookmark(current.title,current.url);toast(BuildConfig.HOME?"Bookmark saved.":"Bookmark saved in "+mode()+".");}
    private void showShields(){
        if(engine==null){toast("Protections are starting.");return;}
        if(activeShield!=null&&activeShield.isShowing()){renderShields();return;}
        activeShield=new ShieldsPanel(this,workMode(),appearance,value->{
            String site=current==null?"":host(current.url);if(site.isEmpty())return;
            engine.setShieldsForHost(site,value);renderShields();if(current!=null&&current.session!=null)current.session.reload();
        },()->activeShield=null);
        renderShields();activeShield.show();
    }
    private void renderShields(){
        if(activeShield==null||engine==null)return;String site=current==null?"":host(current.url);
        Engine.Stats stats=site.isEmpty()||current==null||current.session==null?null:engine.snapshot(current.session);
        activeShield.render(site,stats,engine.shieldsEnabled(site),engine.dnsChoice(),engine.dnsUri(),current!=null&&current.privateTab);
    }
    private void siteInfo(){
        if(current==null||!BrowserStore.isWebURL(current.url)){toast("Open a website first.");return;}String info=current.url;
        if(current.security!=null){info+="\n\n"+(current.security.isSecure?"Encrypted HTTPS connection":"Connection is not verified HTTPS");if(current.security.certificate!=null)info+="\n\nCertificate issuer:\n"+current.security.certificate.getIssuerX500Principal().getName();}
        dialogBuilder().setTitle("Site information").setMessage(info).setPositiveButton("Done",null).show();
    }
    private void showLoadError(String uri,WebRequestError error){
        loadErrorUri=uri;lastLoadError=error;
        boolean encryptedDNS=engine!=null&&!engine.dnsChoice().equals("system");
        LoadErrorInfo info=LoadErrorInfo.from(error.code,error.category,encryptedDNS);
        LinearLayout body=column();body.setPadding(dp(28),dp(44),dp(28),dp(24));body.addView(text(info.title,24,TEXT));row(body,host(uri),info.message,null);
        if(info.dnsRelated&&encryptedDNS)row(body,BuildConfig.HOME?"DNS provider":"Encrypted DNS",BuildConfig.HOME?dnsLabel(engine.dnsChoice()):engine.dnsUri()+"\nNo silent fallback to System DNS.",null);
        row(body,"Retry","",()->navigate(uri));
        if(info.dnsRelated)row(body,"DNS settings","",this::showDns);
        if(!BuildConfig.HOME)row(body,"Technical details","Error "+error.code+" · category "+error.category,null);
        content.removeAllViews();content.addView(body);
    }
    private void settingsHeading(LinearLayout body,String title){
        TextView heading=text(title,13,appearance.accentColor);
        heading.setPaddingRelative(dp(16),dp(15),dp(16),dp(3));
        heading.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        heading.setAccessibilityHeading(true);body.addView(heading);
    }
    private static final int PICK_IMPORT=74;
    private boolean pickingImport;
    private boolean canImport(){
        return !destroyed&&!isFinishing()&&current!=null&&!current.privateTab;
    }
    private void chooseImport(){
        if(!canImport()||pickingImport)return;
        dialogBuilder().setTitle(R.string.import_title).setMessage(R.string.import_help)
            .setNegativeButton(R.string.local_cancel,null)
            .setPositiveButton(R.string.import_choose,(d,w)->{
                if(!canImport())return;
                Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                    .putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"application/json","text/html"})
                    .putExtra(Intent.EXTRA_LOCAL_ONLY,true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                pickingImport=true;
                try{startActivityForResult(intent,PICK_IMPORT);}
                catch(RuntimeException error){pickingImport=false;toast(getString(R.string.import_failed));}
            }).show();
    }
    private void importResult(int result,Intent data){
        boolean expected=pickingImport;
        pickingImport=false;
        if(!expected||result==RESULT_CANCELED||!canImport())return;
        Uri uri=data==null?null:data.getData();
        if(result!=RESULT_OK||uri==null||!"content".equals(uri.getScheme())||data.getClipData()!=null){
            toast(getString(R.string.import_failed));return;
        }
        // A slow document provider must not block the shared jobs queue or trap the UI.
        AlertDialog loading=dialogBuilder().setMessage(R.string.import_reading)
            .setNegativeButton(R.string.local_cancel,null).show();
        CancellationSignal signal=new CancellationSignal();
        Handler handler=new Handler(Looper.getMainLooper());
        Runnable timeout=()->{
            if(!loading.isShowing())return;
            loading.dismiss();
            if(canImport())toast(getString(R.string.import_failed));
        };
        Thread reader=new Thread(()->{
            BrowserStore.ImportPreview resultPlan=null;
            try{
                if(android.provider.DocumentsContract.isDocumentUri(this,uri)){
                    try(android.content.res.AssetFileDescriptor file=getContentResolver().openAssetFileDescriptor(uri,"r",signal)){
                        if(file!=null&&file.getLength()<=LocalImport.MAX_BYTES){
                            try(InputStream input=file.createInputStream()){
                                resultPlan=store.preview(LocalImport.parse(input));
                            }
                        }
                    }
                }
            }catch(Exception invalid){ /* Never expose paths, provider errors or file contents. */ }
            BrowserStore.ImportPreview preview=resultPlan;
            handler.post(()->{
                if(!loading.isShowing())return;
                loading.dismiss();
                if(canImport())reviewImport(preview);
            });
        },"Cyphra local import");
        loading.setOnDismissListener(d->{
            dialogs.remove(loading);
            handler.removeCallbacks(timeout);
            reader.interrupt();
            signal.cancel();
        });
        handler.postDelayed(timeout,15000);
        reader.start();
    }
    private void reviewImport(BrowserStore.ImportPreview preview){
        if(preview==null){toast(getString(R.string.import_failed));return;}
        if(preview.added==0){toast(getString(R.string.import_duplicate));return;}
        String summary=preview.bookmarks
            ?getString(R.string.import_links,mode(),preview.added,preview.skipped,preview.changes)
            :getString(R.string.import_preferences,mode(),preview.added,preview.changes);
        dialogBuilder().setTitle(R.string.import_review).setMessage(summary)
            .setNegativeButton(R.string.local_cancel,null)
            .setPositiveButton(R.string.import_confirm,(d,w)->{
                if(!canImport())return;
                try{preview.confirm();}
                catch(RuntimeException failed){toast(getString(R.string.import_failed));return;}
                if(!preview.bookmarks)applyAppearance();
                else if("about:blank".equals(current.url))showHomeView();
                toast(getString(R.string.import_done));
            }).show();
    }
    private boolean ordinaryReady(){
        return ready&&!shuttingDown&&canImport()&&engine.isReady();
    }
    private void showSetup(){
        if(!ordinaryReady())return;
        address.clearFocus();
        ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(address.getWindowToken(),0);
        new SetupWizard().open(0,null,0);
    }
    private final class SetupWizard {
        private AlertDialog window;
        private ScrollView scroll;
        private LinearLayout body;
        private View focus;
        private boolean moreStyle;
        // HomeStudio owns both the preset key and all layout effects.
        private String preset(){return HomeStudio.preset(store);}
        private final String[] titles={"Make it yours","Bring your data","Choose your extensions"};

        void open(int step,String restore,int offset){
            if(window!=null)window.dismiss();
            if(!ordinaryReady())return;
            scroll=new ScrollView(MainActivity.this);
            body=column();scroll.addView(body);
            body.setBackgroundColor(BG);
            TextView progress=text("SETUP  ·  "+(step+1)+" / 3",13,appearance.accentColor);
            progress.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
            progress.setLetterSpacing(.035f);
            LinearLayout wizard=column();
            wizard.setBackgroundColor(BG);
            wizard.setAccessibilityPaneTitle(progress.getText()+" · "+titles[step]);
            progress.setPadding(dp(20),dp(12),dp(20),0);
            wizard.addView(progress);
            LinearLayout track=new LinearLayout(MainActivity.this);
            for(int i=0;i<3;i++){
                View bar=new View(MainActivity.this);
                GradientDrawable segment=new GradientDrawable();
                segment.setColor(i<=step?appearance.accentColor:LINE);
                segment.setCornerRadius(dp(3));bar.setBackground(segment);
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(4),1);
                lp.setMargins(0,dp(10),dp(4),dp(16));track.addView(bar,lp);
            }
            track.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            track.setPadding(dp(20),0,dp(16),0);
            wizard.addView(track);
            wizard.addView(scroll,new LinearLayout.LayoutParams(-1,-2,1));
            body.setPadding(dp(20),0,dp(20),dp(16));
            TextView heading=text(titles[step],27,TEXT);
            heading.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
            heading.setLetterSpacing(-.025f);
            heading.setAccessibilityHeading(true);heading.setFocusableInTouchMode(true);
            // Keep programmatic and accessibility focus, not the platform's large grey paint.
            heading.setDefaultFocusHighlightEnabled(false);
            heading.setPadding(0,0,0,dp(10));body.addView(heading);focus=heading;
            if(step==0){
                body.addView(text("Your choices save as you go. You can run setup again in Settings.",14,MUTED));
                options("Address bar","address-position",appearance.addressPosition,restore,"top","bottom");
                options("Home layout","preset",preset(),restore,"balanced","focused","dashboard");
                if(!moreStyle){
                    row(body,"More style options","Theme, accent and spacing",()->{
                        moreStyle=true;
                        open(0,"theme",scroll.getScrollY());
                    });
                }else{
                    options("Theme","theme",appearance.theme,restore,"system","graphite","black","light");
                    options("Accent","accent",appearance.accent,restore,"system","neutral","blue","teal","amber");
                    options("Spacing","density",appearance.density,restore,"comfortable","compact");
                }
            }else if(step==1){
                body.addView(text("Choose a file to review before saving. Existing bookmarks stay in place.",15,TEXT));
                section(body,"Bookmarks");
                body.addView(text("HTML or JSON · up to 250 bookmarks. Folders become one list.",14,MUTED));
                section(body,"Cyphra appearance");
                body.addView(text("Version 1 settings JSON. Passwords cannot be imported on Android.",14,MUTED));
                section(body,"Privacy");
                body.addView(text("Files are read on this device. Bookmarks may sync if you already use sync.",14,MUTED));
                row(body,"Choose a local file","UTF-8 · up to 128 KiB",MainActivity.this::chooseImport);
            }else{
                body.addView(text("Extensions are optional. Choosing Install contacts Mozilla. Review permissions before you approve.",15,MUTED));
                for(AddonCatalog entry:AddonCatalog.values()){
                    section(body,entry.name);
                    body.addView(text(entry.detail,14,MUTED));
                    row(body,"View "+entry.name,"Install or manage",()->browse(entry));
                }
                section(body,"Bitwarden · Password manager");
                body.addView(text("Bitwarden recommends the official Android app. This edition uses native Android password autofill.",14,MUTED));
                row(body,"Set up Bitwarden","Use the device password manager",MainActivity.this::showPasswordManager);
            }
            AlertDialog.Builder builder=dialogBuilder().setView(wizard)
                .setPositiveButton(step==2?"Finish":"Next",(d,w)->{
                    if(step<2)open(step+1,null,0);
                });
            if(step<2)builder.setNegativeButton("Skip setup",null);
            if(step>0)builder.setNeutralButton("Back",(d,w)->open(step-1,null,0));
            window=builder.create();
            if(step>0)window.setOnCancelListener(d->{if(ordinaryReady())open(step-1,null,0);});
            window.show();
            window.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(appearance.accentColor);
            if(step<2)window.getButton(AlertDialog.BUTTON_POSITIVE).setContentDescription("Next, "+titles[step+1]);
            View target=focus;ScrollView page=scroll;
            page.post(()->{
                if(!page.isAttachedToWindow())return;
                target.requestFocusFromTouch();
                page.scrollTo(0,offset);
                if(restore!=null)
                    target.requestRectangleOnScreen(new android.graphics.Rect(0,0,target.getWidth(),target.getHeight()));
            });
        }
        private void options(String label,String key,String current,String restore,String... values){
            section(body,label);
            android.content.res.Configuration config=getResources().getConfiguration();
            int columns=config.screenWidthDp>=360&&config.fontScale*appearance.textScale<=1.15f
                &&!"preset".equals(key)?2:1;
            LinearLayout line=null;
            for(int i=0;i<values.length;i++){
                String value=values[i];
                if(i%columns==0){
                    line=new LinearLayout(MainActivity.this);
                    body.addView(line,new LinearLayout.LayoutParams(-1,-2));
                }
                RadioButton option=new RadioButton(MainActivity.this);
                option.setText("preset".equals(key)?HomeStudio.layoutName(value):Character.toUpperCase(value.charAt(0))+value.substring(1));
                option.setTextSize(appearance.sp(15));appearance.markScaled(option);option.setTextColor(TEXT);option.setButtonTintList(appearance.controlTint());
                option.setChecked(value.equals(current));option.setMinHeight(dp(48));
                option.setFocusable(true);
                option.setPaddingRelative(dp(6),dp(4),dp(6),dp(4));
                option.setBackground(appearance.surface(MainActivity.this,
                    option.isChecked()?HomeStyle.tint(PANEL,appearance.accentColor,10):PANEL,12));
                option.setForeground(selectable());
                if("accent".equals(key)){
                    int color=Appearance.resolveAccent(MainActivity.this,value,appearance.light);
                    option.setButtonTintList(android.content.res.ColorStateList.valueOf(color));
                    if(option.isChecked()){
                        GradientDrawable swatch=new GradientDrawable();
                        swatch.setShape(GradientDrawable.OVAL);
                        swatch.setColor(color);
                        swatch.setStroke(dp(1),TEXT);
                        swatch.setBounds(0,0,dp(12),dp(12));
                        option.setCompoundDrawablesRelative(null,null,swatch,null);
                        option.setCompoundDrawablePadding(dp(6));
                    }
                }
                option.setContentDescription(label+", "+option.getText());
                if(key.equals(restore)&&option.isChecked())focus=option;
                option.setOnClickListener(v->{
                    if(!ordinaryReady()||value.equals(current))return;
                    int offset=scroll.getScrollY();
                    if("preset".equals(key))HomeStudio.applyPreset(store,value);
                    else store.setStringPref(Appearance.PREFIX+key,value);
                    applyAppearance();
                    open(0,key,offset);
                });
                LinearLayout.LayoutParams choiceLayout=new LinearLayout.LayoutParams(0,-2,1);
                choiceLayout.bottomMargin=dp(6);
                if(columns>1&&i%columns==0)choiceLayout.setMarginEnd(dp(6));
                line.addView(option,choiceLayout);
                if(columns>1&&i==values.length-1&&i%columns==0)
                    line.addView(new View(MainActivity.this),new LinearLayout.LayoutParams(0,0,1));
            }
        }
    }
    // A canceled Gecko download may still dispatch its permission callback.
    // Keep an Activity-free denial delegate until a new explicit review.
    private static final WebExtensionController.PromptDelegate DENY_INSTALLS=new WebExtensionController.PromptDelegate(){
        @Override public GeckoResult<WebExtension.PermissionPromptResponse> onInstallPromptRequest(
                WebExtension addon,String[] permissions,String[] origins,String[] data){
            return GeckoResult.fromValue(new WebExtension.PermissionPromptResponse(false,false,false));
        }
    };
    private final Handler addonHandler=new Handler(Looper.getMainLooper());
    private final ExecutorService addonLookup=Executors.newSingleThreadExecutor();
    private InstallPrompt installPrompt;
    private void showExtensions(){browse(null);}
    private void browse(AddonCatalog selected){
        if(!ordinaryReady())return;
        if(installPrompt!=null){toast("An extension review is in progress.");return;}
        WebExtensionController controller=engine.runtime.getWebExtensionController();
        controller.list().accept(items->{
            if(!ordinaryReady()||installPrompt!=null)return;
            LinearLayout body=column();
            for(AddonCatalog entry:AddonCatalog.values()){
                if(selected!=null&&entry!=selected)continue;
                WebExtension found=null;
                for(WebExtension item:items)if(entry.id.equals(item.id)){found=item;break;}
                final WebExtension installed=found;
                if(selected==null){
                    String state=installed==null?"Available":installed.metaData.enabled?"Enabled":"Disabled";
                    row(body,entry.name,state+" · "+entry.detail,()->{dismissDialog(body);browse(entry);});
                }else if(installed==null){
                    row(body,entry.name,entry.detail,null);
                    row(body,"Install "+entry.name,"Download from Mozilla and review requested access. Private browsing stays off.",
                        ()->{dismissDialog(body);startInstall(entry);});
                }else{
                    boolean enabled=installed.metaData.enabled;
                    row(body,(enabled?"Enabled":"Disabled")+" · "+installed.metaData.version,entry.detail,null);
                    row(body,enabled?"Disable":"Enable","For this profile",()->{
                        if(!ordinaryReady())return;
                        dismissDialog(body);
                        int source=WebExtensionController.EnableSource.USER;
                        (enabled?controller.disable(installed,source):controller.enable(installed,source))
                            .accept(value->browse(entry),error->extensionError("Could not change extension state."));
                    });
                    row(body,"Remove","Uninstall from this profile",()->{
                        dismissDialog(body);
                        dialogBuilder().setTitle("Remove "+entry.name+"?")
                            .setNegativeButton("Cancel",null).setPositiveButton("Remove",(d,w)->{
                                if(ordinaryReady())controller.uninstall(installed).accept(value->showExtensions(),
                                    error->extensionError("Could not remove extension."));
                            }).show();
                    });
                }
            }
            if(selected==null){
                section(body,"Passwords");
                row(body,"Bitwarden · Android app","Use the native Android password autofill service with Bitwarden.",
                    ()->{dismissDialog(body);showPasswordManager();});
            }
            dialog(selected==null?"Extensions":selected.name,body);
        },error->extensionError("Could not read installed extensions."));
    }
    private void startInstall(AddonCatalog entry){
        if(!ordinaryReady()||installPrompt!=null)return;
        InstallPrompt request=new InstallPrompt();
        installPrompt=request;
        request.loading=dialogBuilder().setTitle(entry.name).setMessage("Downloading from Mozilla and verifying the file…")
            .setNegativeButton("Cancel",(d,w)->request.close()).create();
        request.loading.setOnCancelListener(d->request.close());
        request.loading.show();
        addonHandler.postDelayed(request.timeout,60000);
        request.worker=addonLookup.submit(()->{
            try{
                AddonCatalog.Release release=entry.lookup(request.transfer);
                request.transfer.download(release,getCacheDir());
                if(!addonHandler.post(()->request.install(release)))request.transfer.discard();
            }catch(Exception failure){
                request.transfer.discard();
                addonHandler.post(request::failed);
            }
        });
    }
    private void extensionError(String message){
        if(ordinaryReady())toast(message);
    }
    private final class InstallPrompt implements WebExtensionController.PromptDelegate {
        private GeckoResult<WebExtension.PermissionPromptResponse> pending;
        private boolean prompted,cancelled,approved;
        private final AddonCatalog.Transfer transfer=new AddonCatalog.Transfer();
        private Future<?> worker;
        private GeckoResult<WebExtension> installing;

        void install(AddonCatalog.Release checked){
            if(installPrompt!=this){transfer.discard();return;}
            if(!ordinaryReady()){close();return;}
            try{
                String local=transfer.localUri();
                release=checked;
                loading.setMessage("Gecko is checking the package signature…");
                WebExtensionController controller=engine.runtime.getWebExtensionController();
                controller.setPromptDelegate(this);
                installing=controller.install(local);
                installing.accept(item->{
                    // Gecko has committed its own installed copy at this point.
                    installing=null;
                    if(installPrompt!=this)return;
                    close();
                    if(approved&&checked.matches(item))browse(checked.entry);
                    else extensionError("Unexpected installation result. Check Extensions.");
                },error->{installing=null;failed();});
            }catch(IOException|RuntimeException failure){failed();}
        }
        private final Runnable timeout=()->{
            if(installPrompt==this&&pending==null)failed();
        };
        private AlertDialog loading;
        private AddonCatalog.Release release;
        void failed(){
            if(installPrompt!=this)return;
            close();
            if(!cancelled)extensionError("Could not verify or install this Android release. Try again later.");
        }
        private AlertDialog dialog;
        @Override public GeckoResult<WebExtension.PermissionPromptResponse> onInstallPromptRequest(
                WebExtension addon,String[] permissions,String[] origins,String[] data){
            if(installPrompt!=this||prompted||!ordinaryReady()||release==null||!release.matches(addon)||permissions==null||origins==null||data==null)
                return GeckoResult.fromValue(response(false));
            prompted=true;addonHandler.removeCallbacks(timeout);loading.dismiss();
            GeckoResult<WebExtension.PermissionPromptResponse> result=new GeckoResult<>();
            pending=result;
            dialog=dialogBuilder().setTitle("Install "+release.entry.name+"?")
                .setMessage(release.entry.detail+"\n\n"+addon.id+" · "+addon.metaData.version+
                    "\n\nPermissions\n"+describe(permissions)+"\n\nSites\n"+describe(origins)+
                    "\n\nData collection\n"+describe(data)+"\n\nPrivate browsing access is off.")
                .setNegativeButton("Cancel",null)
                .setPositiveButton("Install",(d,w)->answer(installPrompt==this&&ordinaryReady()&&release.matches(addon))).create();
            dialog.setOnDismissListener(d->answer(false));
            dialog.show();
            return result;
        }
        private String describe(String[] values){
            return values.length==0?"None":String.join("\n",values);
        }
        private WebExtension.PermissionPromptResponse response(boolean allow){
            return new WebExtension.PermissionPromptResponse(allow,false,false);
        }
        private void answer(boolean allow){
            if(pending==null)return;
            cancelled=!allow;approved=allow;
            if(installPrompt==this)addonHandler.postDelayed(timeout,60000);
            GeckoResult<WebExtension.PermissionPromptResponse> result=pending;
            pending=null;
            result.complete(response(allow));
        }
        void close(){
            if(installPrompt!=this)return;
            installPrompt=null;
            addonHandler.removeCallbacks(timeout);
            loading.dismiss();
            if(worker!=null)worker.cancel(true);
            try{
                if(release!=null)engine.runtime.getWebExtensionController().setPromptDelegate(DENY_INSTALLS);
                answer(false);
                if(installing!=null)installing.cancel();
            }finally{
                transfer.discard();
                if(dialog!=null)dialog.dismiss();
            }
        }
    }
    private void showPasswordManager(){
        if(!ordinaryReady())return;
        LinearLayout body=column();
        section(body,"Bitwarden");
        body.addView(text("Use Bitwarden’s official Android app to sign in to your vault, save and fill website logins. Cyphra uses Android’s own autofill integration and leaves password storage and saving to the service you choose.",14,MUTED));
        row(body,"Get Bitwarden","Open the official download page in a new tab",()->{
            if(!ordinaryReady())return;
            dismissDialog(body);newTab(false,"https://bitwarden.com/download/");
        });
        row(body,"Android settings","Search for Passwords, passkeys & autofill. Select Bitwarden under your preferred service.",()->{
            if(!ordinaryReady())return;
            try{startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));}
            catch(ActivityNotFoundException e){toast("Open Android Settings and search for Autofill.");}
        });
        section(body,"Website autofill");
        android.view.autofill.AutofillManager manager=getSystemService(android.view.autofill.AutofillManager.class);
        boolean supported=manager!=null&&manager.isAutofillSupported();
        body.addView(text(!supported?"Android autofill is unavailable on this device.":
            manager.isEnabled()?"A device autofill service is enabled. Its settings determine which logins it offers.":
            "No device autofill service is enabled. Turn on autofill in Bitwarden’s app settings.",14,MUTED));
        Switch allow=new Switch(this);
        allow.setText("Allow device autofill on standard tabs");
        allow.setTextColor(TEXT);allow.setThumbTintList(appearance.controlTint());
        allow.setMinHeight(dp(48));allow.setPadding(dp(16),dp(10),dp(16),dp(10));
        allow.setChecked(store.booleanPref(DEVICE_AUTOFILL_PREF,true));
        allow.setEnabled(supported);
        allow.setOnCheckedChangeListener((control,enabled)->{
            if(!ordinaryReady())return;
            store.setBooleanPref(DEVICE_AUTOFILL_PREF,enabled);
            applyDeviceAutofill(deviceAutofillAllowed()&&gecko.getSession()!=null&&BrowserStore.isWebURL(current.url));
        });
        body.addView(allow);
        body.addView(text("This setting stays in the current Cyphra profile. Private tabs do not hand website login fields to the device autofill service. Bitwarden may offer to save on supported forms; review before saving.",14,MUTED));
        dialog("Passwords",body);
    }
    private void showSettings(){
        LinearLayout body=column();
        if(!BuildConfig.HOME)row(body,"Profiles",workMode()?"Work":"Personal",this::showModes);
        settingsHeading(body,"General");
        if(ordinaryReady()){
            row(body,"Run setup again","Style, local import and extensions",()->{dismissDialog(body);showSetup();});
            row(body,"Extensions","Browse, enable or remove add-ons",()->{dismissDialog(body);showExtensions();});
            row(body,"Passwords","Bitwarden and Android autofill",()->{dismissDialog(body);showPasswordManager();});
        }
        if(current!=null&&!current.privateTab)row(body,getString(R.string.local_organize),null,()->{dismissDialog(body);organize();});
        if(canImport())row(body,getString(R.string.import_title),null,()->{dismissDialog(body);chooseImport();});
        row(body,"Appearance",AppearancePanel.themeLabel(appearance.theme)+" · "+(appearance.compact()?"Compact":"Comfortable"),()->{dismissDialog(body);showAppearance();});
        row(body,"Default browser","Choose Cyphra in Android settings",()->{
            android.app.role.RoleManager roles=(android.app.role.RoleManager)getSystemService(ROLE_SERVICE);
            if(roles!=null&&roles.isRoleAvailable(android.app.role.RoleManager.ROLE_BROWSER))startActivityForResult(roles.createRequestRoleIntent(android.app.role.RoleManager.ROLE_BROWSER),53);
        });
        settingsHeading(body,"Privacy");
        row(body,"Built-in ad blocker",BuildConfig.HOME?"Blocks ads and trackers on this device by default":workMode()?"On by default · Strict":"On by default · Standard",()->{dismissDialog(body);showAdBlockerSettings();});
        row(body,"Live web protection","Blocks known phishing sites by default",()->{dismissDialog(body);showThreatSettings();});
        row(body,"DNS provider",dnsLabel(engine.dnsChoice()),this::showDns);
        Switch history=new Switch(this);history.setText("Save browsing history");history.setTextColor(TEXT);history.setSwitchPadding(dp(12));history.setThumbTintList(appearance.controlTint());history.setMinHeight(dp(48));history.setPadding(dp(16),dp(16),dp(16),dp(16));history.setChecked(store.booleanPref("save-history",!workMode()));history.setOnCheckedChangeListener((v,on)->store.setBooleanPref("save-history",on));body.addView(history);
        row(body,"Encrypted sync",sync.isPaired()?"Paired · manual sync":"Not paired",this::showSync);
        settingsHeading(body,"Cyphra");
        row(body,"Updates",availableUpdate==null?"Installed "+BuildConfig.VERSION_NAME:"Update available · "+availableUpdate.version,()->{dismissDialog(body);showUpdates();});
        row(body,"Clear browsing data","Cookies, website storage, cache and local history",()->dialogBuilder().setTitle(BuildConfig.HOME?"Clear browsing data?":"Clear "+mode()+" browsing data?").setMessage("Bookmarks and settings are kept. This signs you out of websites in this profile.")
            .setPositiveButton("Clear",(d,w)->{
                forgetClose();
                clearingData++;
                engine.runtime.getStorageController().clearData(StorageController.ClearFlags.ALL).accept(v->{
                    clearingData--;
                    forgetClose();
                    store.clearHistory();
                    engine.resetHomeBlocks();
                    refreshHomeProtection();
                    toast("Browsing data cleared.");
                },e->{
                    clearingData--;
                    toast("Could not clear browsing data.");
                });
            }).setNegativeButton("Cancel",null).show());
        row(body,"About "+getString(R.string.app_name),"Version "+BuildConfig.VERSION_NAME+" (build "+BuildConfig.VERSION_CODE+")",()->dialogBuilder().setTitle(getString(R.string.app_name)+" "+BuildConfig.VERSION_NAME).setMessage((BuildConfig.HOME?"Home edition":BuildConfig.TEAM?"Byte Team edition":"Public edition")+"\nGeckoView "+BuildConfig.GECKOVIEW_VERSION+"\n\nTelemetry is disabled. Optional update checks run only while Cyphra is open, never in the background.\n\nAndroid source and license notices are in the release.").setPositiveButton("Done",null).show());dialog("Settings",body);
    }
    private void showAdBlockerSettings(){
        LinearLayout body=column();
        row(body,"Built-in ad blocker",workMode()?"On by default · Strict":"On by default · Standard",null);
        row(body,"How it works","Cyphra blocks ads and trackers on this device using EasyList and EasyPrivacy. It does not depend on your DNS provider.",null);
        row(body,"Live web protection","Always on · Known phishing sites blocked before requests, independently of site exceptions. Source: CERT Polska Warning List (independent, not affiliated). Browsing stays local.",null);
        if(current!=null&&BrowserStore.isWebURL(current.url)){
            row(body,"Protection for this site","View this site's protection and exceptions",()->{dismissDialog(body);showShields();});
        }else{
            row(body,"Site exceptions","Open a website and tap the shield next to the address bar.",null);
        }
        TextView filterStatus=text(filterListDate(),14,TEXT);
        filterStatus.setPadding(dp(16),dp(8),dp(16),dp(12));
        filterStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(filterStatus);
        View update=row(body,"Update filter lists","Manually refresh EasyList and EasyPrivacy",null);
        update.setClickable(true);update.setFocusable(true);
        update.setOnClickListener(v->{
            if(engine==null){filterStatus.setText("Protection is still starting. Try again in a moment.");return;}
            if(engine.filterListsUpdating()){filterStatus.setText("An update is already running.");return;}
            update.setEnabled(false);filterStatus.setText("Checking for newer filter lists…");
            boolean sent=engine.requestFilterListUpdate(ok->{
                update.setEnabled(true);
                filterStatus.setText(ok?"Filter lists updated. "+filterListDate():"Couldn’t update. Your previous filter lists are still active.");
                if(ok)renderShields();
            });
            if(!sent){update.setEnabled(true);filterStatus.setText("The blocker isn’t ready yet. Your previous lists are unchanged.");}
        });
        dialog("Built-in ad blocker",body);
    }
    private void showThreatSettings(){
        LinearLayout body=column();
        row(body,"Live web protection","Always on · Known phishing domains blocked before making network requests. Separate from ad blocking.",null);
        TextView status=text(engine==null?"Starting protection…":engine.threatListStatus(),14,TEXT);
        status.setPadding(dp(16),dp(8),dp(16),dp(12));body.addView(status);
        View update=row(body,"Update threat list","Download current CERT Polska Warning List",null);
        update.setClickable(true);update.setFocusable(true);
        update.setOnClickListener(v->{
            if(current!=null&&current.privateTab){status.setText("Update from a normal tab.");return;}
            if(engine==null){status.setText("Protection is still starting.");return;}
            update.setEnabled(false);status.setText("Updating known threats…");
            boolean sent=engine.requestThreatUpdate(ok->{update.setEnabled(true);status.setText(ok?engine.threatListStatus():"Update failed. Previous list remains active.");});
            if(!sent){update.setEnabled(true);status.setText("An update is already running or protection is starting.");}
        });
        EditText check=input("Website address (example.org)");check.setSingleLine(true);check.setSaveEnabled(false);check.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);check.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(2048)});body.addView(check);
        TextView verdict=text("Local check only. No website is visited.",14,TEXT);body.addView(verdict);
        row(body,"Check website","Compare against the list on this device",()->{
            if(engine==null||!engine.inspectThreat(check.getText().toString(),value->{
                switch(value){case "listed":verdict.setText("Listed threat: this destination is blocked.");break;case "not-listed":verdict.setText("Not listed. This is not a guarantee of safety.");break;case "invalid":verdict.setText("Enter a valid HTTP(S) website without credentials.");break;default:verdict.setText("Protection is unavailable. Try again.");}
            }))verdict.setText("Protection is starting or a check is running.");
        });
        row(body,"Threat intelligence source","CERT Polska Warning List · No affiliation. Visited URLs are not sent to the provider.",null);
        dialog("Live web protection",body);
    }
    private String filterListDate(){
        String date=engine==null?"":engine.filterListsUpdatedAt();
        return date.length()>=10?"Filter lists last updated: "+date.substring(0,10):"Bundled filter lists.";
    }
    private String dnsLabel(String choice){switch(choice){case "system":return "System DNS";case "toxitech":return "Toxitech";case "quad9":return "Quad9";case "cloudflare":return "Cloudflare";default:return "Custom provider";}}
    private void showDns(){
        String[] choices={"toxitech","system","quad9","cloudflare","custom"};String[] labels={"Toxitech · encrypted","System DNS","Quad9 · encrypted","Cloudflare · encrypted","Custom HTTPS"};int selected=Arrays.asList(choices).indexOf(engine.dnsChoice());
        dialogBuilder().setTitle(BuildConfig.HOME?"DNS provider":"DNS for "+mode()).setSingleChoiceItems(labels,selected,(d,w)->{
            d.dismiss();if(w==4){EditText custom=input("https://resolver.example/dns-query");custom.setText(engine.dnsChoice().equals("custom")?engine.dnsUri():"");LinearLayout body=column();body.setPadding(dp(16),0,dp(16),0);body.addView(custom);
                AlertDialog dialog=dialogBuilder().setTitle("Custom encrypted DNS").setView(body).setPositiveButton("Save",null).setNegativeButton("Cancel",null).create();dialog.setOnShowListener(x->dialog.getButton(-1).setOnClickListener(v->{try{engine.setDns("custom",custom.getText().toString());toast("Custom DNS saved.");dialog.dismiss();}catch(Exception e){custom.setError(e.getMessage());}}));dialog.show();
            }else{try{engine.setDns(choices[w],"");toast(BuildConfig.HOME?"DNS provider saved.":"DNS saved for "+mode()+".");}catch(Exception e){toast(e.getMessage());}}
        }).setNegativeButton("Cancel",null).show();
    }
    private SharedPreferences updatePrefs(){return getSharedPreferences("android-update-status",MODE_PRIVATE);}
    private boolean updatesAllowed(){return !isFinishing()&&!destroyed&&!shuttingDown&&(current==null||!current.privateTab);}
    private UpdateClient updateClient(){
        if(updates==null)updates=new UpdateClient(this,store,new UpdateClient.Config(BuildConfig.EDITION,BuildConfig.REPOSITORY,
            BuildConfig.UPDATE_KEY_ID,BuildConfig.UPDATE_KEY_SPKI,BuildConfig.ASSET_PREFIX,BuildConfig.VERSION_NAME,
            BuildConfig.VERSION_CODE,getPackageName()));
        return updates;
    }
    private void renderUpdateNotice(){
        if(updateBanner==null)return;
        boolean visible=availableUpdate!=null&&updatesAllowed()&&!fullScreen
            && updatePrefs().getLong("dismissed-code",0)!=availableUpdate.versionCode;
        if(visible)updateBanner.setText("Cyphra "+availableUpdate.version+" is available · Review");
        updateBanner.setVisibility(visible?View.VISIBLE:View.GONE);
    }
    private void scheduleUpdateCheck(){
        // First-ever launch remains entirely independent of updater availability.
        if(!updatePrefs().getBoolean("opened-once",false)){updatePrefs().edit().putBoolean("opened-once",true).apply();return;}
        updateHandler.removeCallbacks(deferredUpdateCheck);
        if(updatePrefs().getBoolean("automatic",true))updateHandler.postDelayed(deferredUpdateCheck,8000);
    }
    private void showUpdates(){
        if(!updatesAllowed()){toast("Updates are disabled in private tabs.");return;}
        final UpdateClient client;
        try{client=updateClient();}catch(Exception e){toast("Updates are unavailable for this installation.");return;}
        LinearLayout body=column();
        row(body,"Installed version",BuildConfig.VERSION_NAME+" (build "+BuildConfig.VERSION_CODE+") · "+(BuildConfig.HOME?"Home":BuildConfig.TEAM?"Byte Team":"Normal"),null);
        long last=updatePrefs().getLong("last-checked",0);
        row(body,"Status",availableUpdate!=null?"Cyphra "+availableUpdate.version+" is available":last==0?"Not checked yet":"Last checked "+java.text.DateFormat.getDateTimeInstance().format(new Date(last)),null);
        row(body,"Check now",BuildConfig.TEAM?"Private Team repository":"Checks this edition on GitHub",()->{dismissDialog(body);startUpdateCheck(true);});
        if(pendingInstall!=null&&pendingOffer!=null)row(body,"Install downloaded update",pendingOffer.version,()->{dismissDialog(body);installUpdate();});
        else if(availableUpdate!=null)row(body,"Review update",availableUpdate.version,()->{dismissDialog(body);showUpdateOffer(availableUpdate);});
        Switch notify=new Switch(this);notify.setText("Notify me about updates");notify.setTextColor(TEXT);notify.setMinHeight(dp(48));notify.setPadding(dp(16),0,dp(16),0);
        notify.setChecked(updatePrefs().getBoolean("automatic",true));
        notify.setOnCheckedChangeListener((v,on)->{updatePrefs().edit().putBoolean("automatic",on).apply();if(on)scheduleUpdateCheck();else updateHandler.removeCallbacks(deferredUpdateCheck);});
        body.addView(notify);row(body,"Automatic checks","At most daily while Cyphra is open. Downloads and Android installation always need your approval.",null);
        if(BuildConfig.TEAM){row(body,"Repository read token",client.hasToken()?"Stored with Android Keystore":"Required for private releases",()->{EditText token=input("GitHub repository read token");token.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);LinearLayout holder=column();holder.setPadding(dp(16),0,dp(16),0);holder.addView(token);
            AlertDialog d=dialogBuilder().setTitle("Private GitHub updates").setMessage("Use a token limited to Cyphra-Browser, Contents: read.").setView(holder).setPositiveButton("Save",null).setNegativeButton("Cancel",null).create();d.setOnShowListener(x->d.getButton(-1).setOnClickListener(v->{try{client.configureToken(token.getText().toString());token.setText("");d.dismiss();toast("Token saved.");}catch(Exception e){token.setError(e.getMessage());}}));d.show();});
            if(client.hasToken())row(body,"Remove token","",()->{try{client.forgetToken();toast("Token removed.");}catch(Exception e){toast("Could not remove token.");}});}
        dialog("Updates",body);
    }
    private void startUpdateCheck(boolean manual){
        if(!updatesAllowed()||(!manual&&!updateForeground))return;
        if(updateCheckRunning){if(manual)toast("An update check is already running.");return;}
        final UpdateClient client;
        try{client=updateClient();}catch(Exception e){if(manual)toast("Updates are unavailable for this installation.");return;}
        if(BuildConfig.TEAM&&!client.hasToken()){if(manual){toast("Add a repository read token in Updates first.");showUpdates();}return;}
        long now=System.currentTimeMillis(), last=updatePrefs().getLong("last-attempt",0);
        if(!manual&&last>0&&now>=last&&now-last<UPDATE_INTERVAL)return;
        updatePrefs().edit().putLong("last-attempt",now).apply();
        updateCheckRunning=true;if(manual)toast("Checking for updates…");
        updateJobs.submit(()->{
            try{UpdateClient.Offer offer=client.check();runOnUiThread(()->{
                updateCheckRunning=false;
                if(destroyed)return;
                updatePrefs().edit().putLong("last-checked",System.currentTimeMillis()).apply();
                availableUpdate=offer!=null&&offer.newer?offer:null;renderUpdateNotice();
                if(!updatesAllowed()||!updateForeground)return;
                if(manual){if(availableUpdate==null)toast("Cyphra is up to date.");else showUpdateOffer(offer);}
                else if(availableUpdate!=null&&updatePrefs().getLong("announced-code",0)<offer.versionCode){
                    updatePrefs().edit().putLong("announced-code",offer.versionCode).apply();
                    toast("Cyphra "+offer.version+" is available.");
                }
            });}catch(Exception e){runOnUiThread(()->{
                updateCheckRunning=false;
                if(manual&&updateForeground&&updatesAllowed())dialogBuilder().setTitle("Couldn't check for updates")
                    .setMessage(e.getMessage()==null?"Check your connection and try again.":e.getMessage()).setPositiveButton("Done",null).show();
            });}
        });
    }
    private void showUpdateOffer(UpdateClient.Offer offer){
        if(!updatesAllowed())return;
        dialogBuilder().setTitle("Cyphra "+offer.version+" is available")
            .setMessage("Download "+Math.round(offer.size/(1024.0*1024.0))+" MB. Cyphra will check the package, version and signing certificate before opening Android’s installer.")
            .setPositiveButton("Download",(d,w)->downloadUpdate(offer))
            .setNegativeButton("Later",(d,w)->{updatePrefs().edit().putLong("dismissed-code",offer.versionCode).apply();renderUpdateNotice();}).show();
    }
    private void downloadUpdate(UpdateClient.Offer offer){
        if(!updatesAllowed())return;
        final UpdateClient client=updateClient();
        ProgressDialog progress=new ProgressDialog(appearance.dialogContext(this),appearance.dialogTheme());
        dialogs.add(progress);progress.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);progress.setMax(100);
        progress.setMessage("Downloading update…");progress.setCancelable(true);
        java.util.concurrent.atomic.AtomicBoolean cancelled=new java.util.concurrent.atomic.AtomicBoolean();
        final java.util.concurrent.Future<?>[] job=new java.util.concurrent.Future<?>[1];
        Runnable cancel=()->{cancelled.set(true);if(job[0]!=null)job[0].cancel(true);};
        progress.setButton(DialogInterface.BUTTON_NEGATIVE,"Cancel",(d,w)->cancel.run());
        progress.setOnCancelListener(d->cancel.run());progress.show();appearance.decorateDialog(progress,this);
        job[0]=updateJobs.submit(()->{
            try{
                int[] last={-1};
                File file=client.download(offer,read->{
                    int percent=(int)Math.min(100,read*100L/offer.size);
                    if(percent!=last[0]){last[0]=percent;runOnUiThread(()->{if(!cancelled.get()&&progress.isShowing())progress.setProgress(percent);});}
                });
                client.verifyForInstall(file,offer);
                runOnUiThread(()->{
                    progress.dismiss();
                    if(cancelled.get()||!updatesAllowed())return;
                    pendingInstall=file;pendingOffer=offer;
                    if(updateForeground)installUpdate();else toast("Download is ready. Open Updates to install.");
                });
            }catch(Exception e){runOnUiThread(()->{progress.dismiss();if(!cancelled.get()&&updateForeground&&updatesAllowed())
                dialogBuilder().setTitle("Could not download update").setMessage(e.getMessage()==null?"Please try again.":e.getMessage()).setPositiveButton("Done",null).show();});}
        });
    }
    private void installUpdate(){
        if(pendingInstall==null||pendingOffer==null||!updatesAllowed())return;
        final UpdateClient client=updateClient();
        final File apk=pendingInstall; final UpdateClient.Offer offer=pendingOffer;
        if(!getPackageManager().canRequestPackageInstalls()){
            dialogBuilder().setTitle("Allow Cyphra updates").setMessage("Android needs permission for Cyphra to open its package installer. Return here after allowing it.")
                .setPositiveButton("Open settings",(d,w)->startActivityForResult(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+getPackageName())),52)).setNegativeButton("Cancel",null).show();return;
        }
        busy("Verifying APK…",()->{client.verifyForInstall(apk,offer);return apk;},value->{
            if(!updateForeground||!updatesAllowed())return;
            Uri uri=UpdateProvider.uri(this,(File)value);
            Intent intent=new Intent(Intent.ACTION_INSTALL_PACKAGE).setData(uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.setClipData(ClipData.newRawUri("Cyphra update",uri));
            try{startActivity(intent);}catch(Exception e){toast("Android's installer is unavailable.");}
        });
    }
    private boolean syncAllowed(){
        return !isFinishing()&&!destroyed&&!shuttingDown&&(current==null||!current.privateTab);
    }
    private void showSync(){
        if(!syncAllowed()){toast("Sync is disabled in private tabs.");return;}
        LinearLayout body=column();
        row(body,sync.isPaired()?"Linked":"Not linked",
            (workMode()?"Work":"Personal")+" · "+BuildConfig.EDITION,null);
        if(sync.isPaired()){
            long when=sync.lastSuccessfulSync();
            row(body,"Sync server",sync.endpoint(),null);
            row(body,"Last successful sync",when>0?java.text.DateFormat.getDateTimeInstance().format(new Date(when)):
                "Not recorded yet. Use Sync now to refresh.",null);
            row(body,"Sync now","Merge changes to bookmarks and supported settings",()->{
                dismissDialog(body);
                busy("Syncing encrypted bookmarks…",()->sync.sync(),result->{if(syncAllowed()){toast(result.toString());showSync();}});
            });
            row(body,"Copy linking code","Paste into Settings → Encrypted sync on your other device",()->{
                dismissDialog(body);
                syncCode(false);
            });
            row(body,"Show linking code","View the private code instead of using the clipboard",()->{
                dismissDialog(body);
                syncCode(true);
            });
            row(body,"Disconnect this device","Local bookmarks and settings stay here",()->{
                dismissDialog(body);
                dialogBuilder().setTitle("Disconnect this device?").setMessage("Local bookmarks and settings stay here. Any previously copied linking code remains valid.")
                    .setPositiveButton("Disconnect",(d,v)->{
                        if(!syncAllowed())return;
                        busy("Disconnecting this device…",()->{sync.disconnect();return null;},result->{if(syncAllowed()){toast("Sync disconnected.");showSync();}});
                    }).setNegativeButton("Cancel",(d,v)->{if(syncAllowed())showSync();}).show();
            });
        }else{
            row(body,"Link this device","Already have a vault? Paste its linking code",()->{dismissDialog(body);syncSetup(false);});
            row(body,"Set up first device","Create a private vault with a server invitation",()->{dismissDialog(body);syncSetup(true);});
        }
        row(body,"What sync includes","HTTP(S) bookmarks and supported settings. Passwords, browsing history, open tabs and cookies stay local.",null);
        row(body,"Keep your code private","The code grants full vault access. Use the same Cyphra edition and profile on your own devices.",null);
        dialog("Encrypted sync",body);
    }
    private void syncCode(boolean show){
        if(!syncAllowed())return;
        busy("Preparing private linking code…",()->sync.pairingCode(),result->{
            if(!syncAllowed())return;
            String value=(String)result;
            if(!show){copySyncCode(value);showSync();return;}
            AlertDialog codeDialog=dialogBuilder().setTitle("Private linking code").setMessage(
                "Anyone with this code can read or change your vault. Share it only with your own devices.\n\n"+value)
                .setPositiveButton("Copy",(d,v)->{if(syncAllowed())copySyncCode(value);})
                .setNegativeButton("Done",null).create();
            codeDialog.setOnDismissListener(d->{if(syncAllowed())showSync();});
            if(codeDialog.getWindow()!=null)codeDialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            codeDialog.show();
        });
    }
    private void copySyncCode(String value){
        try{
            ClipData clip=ClipData.newPlainText("Private Cyphra linking code",value);
            PersistableBundle extras=new PersistableBundle();
            extras.putBoolean("android.content.extra.IS_SENSITIVE",true);
            clip.getDescription().setExtras(extras);
            ((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(clip);
            toast("Code copied. Paste on your other device; avoid public chats and shared clipboards.");
        }catch(RuntimeException e){toast("Clipboard unavailable. Use Show linking code instead.");}
    }
    private void syncSetup(boolean create){
        if(!syncAllowed())return;
        LinearLayout body=column();body.setPadding(dp(18),0,dp(18),0);
        body.addView(text(create?"Enter the HTTPS sync server and private invitation. Creating a vault uploads an encrypted copy of supported local data.":
            "On your linked Cyphra device, open Settings → Encrypted sync → Copy linking code. Paste that complete code below. No separate server address is needed.",14,MUTED));
        EditText endpoint=input("HTTPS sync server");
        if(create){endpoint.setText(BuildConfig.TEAM?"https://dns.toxitechnetwork.org/cyphra-sync":"");endpoint.setSingleLine(true);body.addView(endpoint);}
        EditText secret=input(create?"Vault creation invitation":"Linking code");
        secret.setSingleLine(true);
        secret.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        secret.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(create?128:4096)});
        secret.setSaveEnabled(false);
        if(android.os.Build.VERSION.SDK_INT>=26)secret.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        body.addView(secret);
        TextView preview=text("",13,MUTED);body.addView(preview);
        AlertDialog d=dialogBuilder().setTitle(create?"Set up first device":"Link this device").setView(body)
            .setPositiveButton(create?"Create encrypted vault":"Link & sync",null).setNegativeButton("Cancel",null).create();
        if(d.getWindow()!=null)d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        boolean[] submitted={false};
        d.setOnDismissListener(x->{secret.setText("");if(!submitted[0]&&syncAllowed())showSync();});
        d.setOnShowListener(x->{
            Runnable validate=()->{
                boolean valid=false;
                String value=secret.getText().toString().trim();
                if(create){
                    try{SyncClient.endpointURL(endpoint.getText().toString());valid=value.matches("[A-Za-z0-9_-]{43}");}catch(Exception ignored){}
                    preview.setText(valid?"Ready to create your encrypted vault.":"Enter the server address and complete invitation.");
                }else if(value.isEmpty()){
                    preview.setText("The code includes its server and profile.");
                }else{
                    try{
                        JSONObject parsed=SyncClient.parsePairingCode(value),scope=parsed.getJSONObject("scope");
                        valid=store.edition().equals(scope.getString("edition"))&&store.mode().equals(scope.getString("mode"));
                        preview.setText(valid?"Connect to "+parsed.getString("endpoint")+" · Code format matches. The vault is verified when you link.":
                            "This code is for "+scope.getString("edition")+" · "+scope.getString("mode")+". Open the matching Cyphra edition and profile.");
                    }catch(Exception ignored){preview.setText("Paste the complete linking code from your other device.");}
                }
                d.getButton(-1).setEnabled(valid&&syncAllowed());
            };
            android.text.TextWatcher watch=new android.text.TextWatcher(){
                public void beforeTextChanged(CharSequence s,int start,int count,int after){}
                public void onTextChanged(CharSequence s,int start,int before,int count){validate.run();}
                public void afterTextChanged(android.text.Editable s){}
            };
            secret.addTextChangedListener(watch);
            endpoint.addTextChangedListener(watch);
            d.getButton(-1).setOnClickListener(v->{
                if(!syncAllowed())return;
                String server=endpoint.getText().toString(),code=secret.getText().toString();
                submitted[0]=true;d.dismiss();
                busy(create?"Creating encrypted vault…":"Verifying code and merging bookmarks…",
                    ()->{if(create){sync.create(server,code);return null;}return sync.linkAndSync(code);},
                    result->{if(syncAllowed()){toast(create?"Vault created. Copy its linking code to add another device.":result.toString());showSync();}});
            });
            validate.run();
        });
        d.show();
    }
    private void showTools(){if(BuildConfig.HOME)return;dialogBuilder().setTitle("Tools").setItems(new String[]{"JSON format","Base64 encode","Base64 decode","URL encode","URL decode","SHA-256","Page source"},(d,w)->{if(w==6){if(current!=null&&BrowserStore.isWebURL(current.url))navigate("view-source:"+current.url);return;}tool(w);}).show();}
    private void tool(int operation){
        if(BuildConfig.HOME)return;
        LinearLayout body=column();body.setPadding(dp(16),0,dp(16),0);EditText input=input("Input");input.setMinLines(3);input.setMaxLines(6);body.addView(input);TextView output=text("",14,TEXT);output.setTextIsSelectable(true);body.addView(output);
        AlertDialog d=dialogBuilder().setTitle(new String[]{"JSON format","Base64 encode","Base64 decode","URL encode","URL decode","SHA-256"}[operation]).setView(body).setPositiveButton("Run",null).setNegativeButton("Close",null).setNeutralButton("Copy output",(x,w)->copy(output.getText().toString())).create();
        d.setOnShowListener(x->d.getButton(-1).setOnClickListener(v->{try{String value=input.getText().toString();if(value.length()>1024*1024)throw new IllegalArgumentException("Input is too large.");String result;
            switch(operation){case 0:result=value.trim().startsWith("[")?new JSONArray(value).toString(2):new JSONObject(value).toString(2);break;case 1:result=android.util.Base64.encodeToString(value.getBytes(StandardCharsets.UTF_8),android.util.Base64.NO_WRAP);break;case 2:result=new String(android.util.Base64.decode(value,android.util.Base64.DEFAULT),StandardCharsets.UTF_8);break;case 3:result=URLEncoder.encode(value,"UTF-8");break;case 4:result=URLDecoder.decode(value,"UTF-8");break;default:byte[] bytes=MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));StringBuilder hex=new StringBuilder();for(byte b:bytes)hex.append(String.format(Locale.ROOT,"%02x",b&255));result=hex.toString();}output.setText(result);
        }catch(Exception error){output.setText("Could not process this input: "+error.getMessage());}}));d.show();
    }
    private void download(Tab tab,GeckoSession respondingSession,WebResponse response){
        if(!ownsSession(tab,respondingSession,"external-response-stale")||!respondingSession.isOpen()){if(response.body!=null)WebsiteDownloads.discard(response.body,null);return;}
        // An attachment response is not a committed document. Keep the existing
        // page (or native Home) and never restore an attachment as a saved tab.
        traceNavigation("external-response-before",tab);
        boolean restored=tab.navigation.external(response.uri);long navigation=tab.navigation.serial;
        traceNavigation(restored?"external-response-restored":"external-response-stale",tab);
        if(restored){
            engine.restoreDocument(respondingSession,tab.navigation.documentUrl);
            traceNavigation("external-context-restored",tab);
            tab.url=tab.navigation.documentUrl;tab.title=tab.navigation.documentTitle;tab.security=tab.previousSecurity;
            if(tab==current){lastLoadError=null;loadErrorUri=null;loading.setVisibility(View.GONE);address.setText("about:blank".equals(tab.url)?"":tab.url);if("about:blank".equals(tab.url)){if(!WebsiteDownloads.owns(respondingSession))respondingSession.setActive(false);showHomeView();}refreshButtons();}
        }
        saveTabs();
        Runnable finish=()->runOnUiThread(()->{
            // A refused/canceled second prompt can refer to the first transfer's session.
            // Close only its body; never retire the renderer owned by another download.
            if(WebsiteDownloads.owns(respondingSession))return;
            if(!destroyed&&!updateForeground&&tab.session==respondingSession&&respondingSession.isOpen())respondingSession.setActive(false);
            if(!destroyed&&restored&&tab.navigation.serial==navigation&&tab.session==respondingSession&&"about:blank".equals(tab.url)&&"about:blank".equals(tab.navigation.documentUrl)){
                if(gecko.getSession()==respondingSession)gecko.releaseSession();if(respondingSession.isOpen())respondingSession.close();tab.session=null;tab.canBack=false;tab.canForward=false;tab.security=null;if(!destroyed&&tab==current)refreshButtons();
            }
        });
        if(response.body==null){finish.run();return;}
        DownloadPolicy.Metadata metadata=DownloadPolicy.derive(response.uri,response.headers.get("Content-Disposition"),response.headers.get("Content-Type"));
        long total=DownloadPolicy.contentLength(response.headers.get("Content-Length"),
                response.headers.get("Content-Encoding"),response.headers.get("Transfer-Encoding"));
        String message=metadata.filename+"\n\n"+host(response.uri);
        if(tab.privateTab)message+="\n\nThis file will be saved to shared Android Downloads.";
        boolean[] accepted={false};
        AlertDialog confirmation=dialogBuilder().setTitle("Download file?").setMessage(message).setPositiveButton("Download",(d,w)->{
            if(WebsiteDownloads.active()){
                toast("A download is already running. Try again when it finishes.");
                return;
            }
            WebsiteDownloads.Job job=WebsiteDownloads.start(this,workMode(),metadata,response.body,respondingSession,tab.privateTab,total,finish);
            if(job==null){toast("Could not start this download. Try again from the page.");return;}
            accepted[0]=true;
            showDownloadProgress(job);
        }).setNegativeButton("Cancel",null).create();
        confirmation.setOnDismissListener(d->{if(!accepted[0])WebsiteDownloads.discard(response.body,finish);});
        confirmation.show();
    }
    private void showWebsiteDownloads(){
        boolean privateTab=current!=null&&current.privateTab;
        WebsiteDownloads.Job job=WebsiteDownloads.visible(privateTab);
        if(job!=null){showDownloadProgress(job);return;}
        DownloadReceipt receipt=WebsiteDownloads.recent(privateTab);
        if(receipt!=null){
            AlertDialog recent=dialogBuilder().setTitle("Downloads")
                .setMessage(receipt.filename+"\n\n"+receipt.outcome.message)
                .setPositiveButton("Open Downloads",(d,w)->openAndroidDownloads())
                .setNegativeButton("Close",null).create();
            recent.show();
            return;
        }
        openAndroidDownloads();
    }
    private void openAndroidDownloads(){
        try{
            // Downloads is the system owner and display surface, not a private browser history.
            startActivity(new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS));
        }catch(ActivityNotFoundException e){toast("Open the Files app and look in Downloads/Cyphra.");}
    }
    private void showDownloadProgress(WebsiteDownloads.Job job){
        LinearLayout body=column();body.setPadding(dp(20),dp(8),dp(20),0);
        body.addView(text(job.metadata.filename,16,TEXT));
        ProgressBar progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        body.addView(progress,new LinearLayout.LayoutParams(-1,dp(22)));
        TextView status=text("",14,MUTED);body.addView(status);
        TextView background=text("You can leave Cyphra while this downloads.",13,MUTED);
        background.setPadding(0,dp(8),0,dp(8));body.addView(background);
        TextView notify=null;
        if(!job.privateTab&&Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
            notify=text("Show progress in notifications",14,TEXT);
            notify.setPadding(0,dp(12),0,dp(8));notify.setMinHeight(dp(48));notify.setFocusable(true);
            notify.setBackground(selectable());
            notify.setOnClickListener(v->requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},91));
            body.addView(notify);
        }
        final TextView noticeAction=notify;
        AlertDialog panel=dialogBuilder().setTitle("Downloading").setView(body)
            .setPositiveButton("Hide",null).setNegativeButton("Cancel download",null).create();
        Handler ui=new Handler(Looper.getMainLooper());
        Runnable refresh=new Runnable(){@Override public void run(){
            if(!panel.isShowing())return;
            boolean terminal=job.stopped;
            int percent=job.success?100:DownloadPolicy.percent(job.copied,job.total);
            boolean indeterminate=!terminal&&job.total<=0;
            if(progress.isIndeterminate()!=indeterminate)progress.setIndeterminate(indeterminate);
            if(progress.getProgress()!=percent)progress.setProgress(percent);
            String summary=job.total>0?percent+"% downloaded":"Download progress";
            if(!summary.contentEquals(progress.getContentDescription()==null?"":progress.getContentDescription()))
                progress.setContentDescription(summary);
            String detail=job.success?"Saved to Downloads/Cyphra":terminal?
                (job.canceled?"Download canceled":"Download failed. Try again."):(job.canceled?"Canceling…":
                (job.total>0?percent+"% · ":"")+WebsiteDownloads.sizes(MainActivity.this,job)+WebsiteDownloads.transferDetail(MainActivity.this,job));
            if(!detail.contentEquals(status.getText()))status.setText(detail);
            panel.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(!terminal&&!job.canceled);
            background.setVisibility(terminal?View.GONE:View.VISIBLE);
            if(noticeAction!=null)noticeAction.setVisibility(terminal||
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)==android.content.pm.PackageManager.PERMISSION_GRANTED?View.GONE:View.VISIBLE);
            if(terminal){
                panel.setTitle(job.success?"Download complete":job.canceled?"Download canceled":"Download failed");
                panel.getButton(AlertDialog.BUTTON_POSITIVE).setText(job.success?"Open Downloads":"Close");
                panel.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{panel.dismiss();if(job.success)openAndroidDownloads();});
            }else ui.postDelayed(this,1350);
        }};
        panel.setOnDismissListener(d->ui.removeCallbacks(refresh));
        panel.show();
        panel.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v->job.cancel());
        refresh.run();
    }
    private void traceNavigation(String event,Tab tab){
        if(!BuildConfig.DEBUG)return;
        Engine.Stats stats=tab.session==null?null:engine.snapshot(tab.session);
        android.util.Log.d("CyphraNavigation","event="+event+" serial="+tab.navigation.serial
            +" retained="+tab.navigation.retainingDocument()+" blocked="+(stats==null?0:stats.blocked)
            +" nativeBlocked="+(stats==null?0:stats.nativeBlocked));
    }
    private boolean ownsSession(Tab tab,GeckoSession session,String staleEvent){
        // A tab can retain its identity after Home retires its GeckoSession.
        // Delayed callbacks from that old renderer do not own its replacement.
        if(!isFinishing()&&!destroyed&&!shuttingDown&&tab.session==session&&tab.delegateOwner==sessionOwner)return true;
        traceNavigation(staleEvent,tab);return false;
    }
    private interface Task{Object run() throws Exception;}
    private void busy(String label,Task task,java.util.function.Consumer<Object> done){
        ProgressDialog dialog=new ProgressDialog(appearance.dialogContext(this),appearance.dialogTheme());dialogs.add(dialog);appearance.applyAccent(dialog.getContext());dialog.setMessage(label);dialog.setCancelable(false);dialog.show();appearance.decorateDialog(dialog,this);
        jobs.submit(()->{try{Object value=task.run();runOnUiThread(()->{dialog.dismiss();if(!isFinishing()&&!destroyed)done.accept(value);});}catch(Exception e){runOnUiThread(()->{dialog.dismiss();if(!isFinishing()&&!destroyed)dialogBuilder().setTitle("Could not complete this action").setMessage(e.getMessage()==null?"Please try again.":e.getMessage()).setPositiveButton("Done",null).show();});}});
    }
    private AlertDialog dialog(String title,LinearLayout body){ScrollView scroll=new ScrollView(this);scroll.addView(body);AlertDialog d=dialogBuilder().setTitle(title).setView(scroll).setNegativeButton("Done",null).create();body.setTag(d);d.show();return d;}
    private AlertDialog.Builder dialogBuilder(){return new NativeDialogs.Builder(this,appearance,dialogs::add);}
    private void dismissDialog(View body){Object tag=body.getTag();if(tag instanceof Dialog)((Dialog)tag).dismiss();}
    private LinearLayout column(){LinearLayout v=new LinearLayout(this);v.setOrientation(LinearLayout.VERTICAL);return v;}
    private TextView text(String value,float size,int color){TextView v=new TextView(this);v.setText(value);v.setTextSize(appearance.sp(size));v.setTextColor(color);appearance.markScaled(v);return v;}
    private EditText input(String hint){EditText v=new EditText(this);v.setHint(hint);v.setTextColor(TEXT);v.setHintTextColor(MUTED);v.setTextSize(appearance.sp(15));appearance.markScaled(v);return v;}
    private void section(LinearLayout body,String label){TextView v=text(label,14,TEXT);v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));v.setPadding(0,dp(appearance.compact()?18:25),0,dp(7));v.setAccessibilityHeading(true);body.addView(v);}
    private View row(LinearLayout body,String title,String detail,Runnable action){LinearLayout item=column();item.setGravity(Gravity.CENTER_VERTICAL);item.setMinimumHeight(dp(48));item.setPadding(dp(16),dp(appearance.rowPadding()),dp(16),dp(appearance.rowPadding()));item.addView(text(title,15,TEXT));if(detail!=null&&!detail.isEmpty()){TextView sub=text(detail,13,MUTED);sub.setPadding(0,dp(3),0,0);item.addView(sub);}if(action!=null){item.setFocusable(true);item.setBackground(selectable());item.setOnClickListener(v->action.run());}body.addView(item,new LinearLayout.LayoutParams(-1,-2));return item;}
    private android.graphics.drawable.Drawable selectable(){return appearance.ripple();}
    private ImageButton iconButton(String icon,String label,Runnable action){ImageButton v=new ImageButton(this);v.setImageDrawable(new IconDrawable(icon,TEXT));v.setPadding(dp(12),dp(12),dp(12),dp(12));v.setBackground(selectable());v.setContentDescription(label);v.setOnClickListener(w->action.run());return v;}
    private GradientDrawable shape(int color,int radius,int border){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));d.setStroke(dp(1),border);return d;}
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private String host(String url){try{String host=Uri.parse(url).getHost();return host==null?"":host;}catch(Exception e){return "";}}
    private void toast(String message){Toast.makeText(this,message==null?"Could not complete the action.":message,Toast.LENGTH_SHORT).show();}
    private void cleanLink(String raw,boolean share){
        CleanLink.Result result=CleanLink.inspect(raw);
        if(result.url()==null){toast(result.status().equals("sensitive")?"Address may contain a private token or signature. Not copied or shared.":"This address cannot be cleaned.");return;}
        String detail=result.removed()>0?result.removed()+" known tracking "+(result.removed()==1?"parameter":"parameters")+" removed.":"No known tracking parameters found.";
        if(share){
            toast(detail);
            startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,result.url()),"Share cleaned link"));
        }else{
            try{((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Cyphra link",result.url()));toast("Copied. "+detail);}
            catch(RuntimeException e){toast("Clipboard unavailable. Nothing copied.");}
        }
    }
    private void copy(String value){((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Cyphra",value));toast("Copied.");}
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);forgetClose();setIntent(intent);String url=intent.getStringExtra("url");if(BrowserStore.isWebURL(url))navigate(url);}
    @Override protected void onPause(){forgetClose();updateForeground=false;updateHandler.removeCallbacks(deferredUpdateCheck);if(current!=null)traceNavigation("activity-pause",current);saveTabs();if(current!=null&&current.session!=null&&!WebsiteDownloads.owns(current.session))current.session.setActive(false);super.onPause();}
    @Override protected void onResume(){super.onResume();if(current!=null&&current.session!=null)current.session.setActive(true);if(current!=null)traceNavigation("activity-resume",current);updateForeground=true;scheduleUpdateCheck();renderUpdateNotice();}
    @Override public void onConfigurationChanged(android.content.res.Configuration configuration){
        super.onConfigurationChanged(configuration);
        if(appearance==null||current==null)return;
        boolean night=(configuration.uiMode&android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                ==android.content.res.Configuration.UI_MODE_NIGHT_YES;
        boolean paletteChanged="system".equals(appearance.theme)&&appearance.light==night;
        if(!paletteChanged){
            // Preserve the live editor and Gecko surface across window resizes.
            if("about:blank".equals(current.url)&&content.getChildAt(0) instanceof ScrollView){
                int offset=homeOffset();
                showHomeView();
                restoreHomeOffset(offset);
            }
            return;
        }
        // Never persist an unfinished address.
        boolean editing=address.hasFocus();
        String draft=editing?address.getText().toString():null;
        int start=address.getSelectionStart(),end=address.getSelectionEnd();
        applyAppearance();
        if(editing){
            address.setText(draft);
            address.requestFocus();
            if(start>=0&&end>=0)address.setSelection(start,end);
        }
    }
    // API 33+ uses the native OnBackInvokedDispatcher registered above.
    // This override is the required fallback only on Android 10–12.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed(){if(Build.VERSION.SDK_INT<33)backAction();}
    private void shutdownProfile(){
        if(shuttingDown||engine==null)return;shuttingDown=true;forgetClose();ready=false;saveTabs();prompts.dismissPending();
        engine.shutdownGracefully(()->{finishAndRemoveTask();android.os.Process.killProcess(android.os.Process.myPid());});
    }
    @Override public Object onRetainNonConfigurationInstance(){return shuttingDown?null:new RetainedTabs(this);}
    @Override protected void onDestroy(){
        homeFeedAbort.run();homeNetwork.shutdownNow();
        destroyed=true;
        if(installPrompt!=null)installPrompt.close();
        addonLookup.shutdownNow();
        if(activeShield!=null)activeShield.dismiss();if(appearancePanel!=null)appearancePanel.dismiss();
        try{unregisterReceiver(modeReceiver);}catch(Exception ignored){}
        if(engine!=null){engine.clearListener(engineListener);if(!isChangingConfigurations()&&!shuttingDown&&!WebsiteDownloads.active())shutdownProfile();}
        if(prompts!=null)prompts.dismissPending();detachSessions();
        for(Dialog dialog:new ArrayList<>(dialogs))dialog.dismiss();dialogs.clear();
        updateHandler.removeCallbacks(deferredUpdateCheck);updateJobs.shutdownNow();
        jobs.shutdown();super.onDestroy();
    }
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request==PICK_IMPORT){importResult(result,data);return;}if(request==52){if(getPackageManager().canRequestPackageInstalls())installUpdate();}else prompts.onActivityResult(request,result,data);}
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){super.onRequestPermissionsResult(request,permissions,results);if(request!=91)prompts.onRequestPermissionsResult(request,results);}
}
