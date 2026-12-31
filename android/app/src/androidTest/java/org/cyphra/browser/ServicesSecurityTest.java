/* MPL-2.0. Runs platform crypto, mode storage and APK policy on an Android VM. */
package org.cyphra.browser;

import android.content.Context;
import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;

public final class ServicesSecurityTest extends Instrumentation {
    private Context target;
    private Bundle arguments;
    @Override public void onCreate(Bundle arguments) {
        this.arguments = arguments == null ? new Bundle() : new Bundle(arguments);
        super.onCreate(arguments); start();
    }
    @Override public void onStart() {
        JSONArray checks = new JSONArray();
        JSONObject proof = new JSONObject();
        try {
            // Explicitly run the isolated sync qualification without unrelated
            // GitHub-token fixtures (public builds intentionally have no PAT).
            if ("true".equals(arguments.getString("syncFixtures"))) {
                target=getTargetContext();
                proof.put("sync", SyncNativeChecks.run(target));
                Bundle result=new Bundle();
                result.putString("stream","\n"+proof.toString()+"\n");
                finish(Activity.RESULT_OK,result);return;
            }
            // Isolated UI fixtures bypass the service suite's target-profile cleanup.
            if("true".equals(arguments.getString("homeFixtures"))){
                HomeStudioTest studio=new HomeStudioTest(getContext());
                studio.homeChoicesSurviveStoreReopenAndRespectProfiles();
                studio.layoutRespondsToWindowAndLargeText();
                studio.appearanceResetClearsAllGradientSettingsWithoutTouchingOtherProfiles();
                studio.layoutDoesNotReactivateHiddenFeedsOrChangeWork();
                studio.sectionEditsPersistWithoutOptingIn();
                studio.orderKeepsOnlyKnownUniqueItems();
                studio.quickLinksValidateWebAddressAndOwnTitle();
                studio.providerHappyPathRendersObservationAndThreeDays();
                studio.providerErrorNeverFakesZeroTemperature();
                HomeWidgetDataTest widgets=new HomeWidgetDataTest();
                widgets.weatherIncludesActualForecast();
                widgets.feedIsTextOnlyAndIgnoresUnsafeLinks();
                widgets.validatesDestinationsAndRejectsExternalEntities();
                Bundle result=new Bundle();
                result.putString("stream","Home fixtures passed");
                finish(Activity.RESULT_OK,result);
                return;
            }
            nativeCheck("inert Netscape bookmark import", this::testNetscapeImport, checks);
            nativeCheck("AMO Android release boundaries",this::testAndroidReleases,checks);
            nativeCheck("user-reviewed local import", this::testLocalImport, checks);
            nativeCheck("mode-bound bookmarks, tabs and history", this::testModeBoundBookmarksTabsAndHistory, checks);
            nativeCheck("ordinary tab selection, native home and legacy session compatibility", this::testOrdinaryTabSelectionAndLegacySessionStorage, checks);
            nativeCheck(BuildConfig.HOME?"Home appearance reset preserves protected everyday profile data":"appearance reset preserves protected profile data and other mode", this::testAppearanceResetKeepsProfileData, checks);
            nativeCheck("Android permission results stay bound to their original website request", this::testAndroidPermissionCallbacksStayBound, checks);
            nativeCheck("pinned P-256 manifest, tamper and cross-edition refusal", this::testPinnedSignedManifestAndCrossEditionRefusal, checks);
            nativeCheck("repository API and GitHub asset CDN allowlists", this::testOnlyRepositoryApiAndGitHubAssetCdnAllowed, checks);
            nativeCheck("Android Keystore credentials encrypted and bound to mode", this::testCredentialsAreEncryptedAndBoundToMode, checks);
            nativeCheck("APK cache boundary, signed size, hash and package refusal", this::testSavedApkMustPassEveryInstallCheck, checks);
            nativeCheck("TLS 1.2/1.3 and forward-secret AEAD protocols only", this::testModernTlsProtocolsAndCiphers, checks);
            proof.put("passed", true); proof.put("edition", BuildConfig.EDITION);
            proof.put("packageName", getTargetContext().getPackageName()); proof.put("checks", checks);
            proof.put("sync", SyncNativeChecks.run(target));
            if ("true".equals(arguments.getString("publishedCurrentHome", "false"))) {
                proof.put("githubCurrentHome", testRealPublishedCurrentHome());
            }
            if ("true".equals(arguments.getString("updaterNetwork", "false"))) {
                proof.put("githubUpdate", testRealPublishedGitHubUpdate());
            }
            String fixturePath = arguments.getString("syncFixture", "");
            if (!fixturePath.isEmpty()) {
                File fixture = new File(fixturePath).getCanonicalFile();
                File cache = target.getCacheDir().getCanonicalFile();
                if (!fixture.getParentFile().equals(cache) || !fixture.isFile() || fixture.length() > 32768)
                    throw new IllegalStateException("The native sync fixture must be a bounded file in app-private cache.");
                JSONObject networkFixture;
                try (java.io.FileInputStream input = new java.io.FileInputStream(fixture)) {
                    ByteArrayOutputStream contents = new ByteArrayOutputStream(); byte[] buffer = new byte[4096]; int count;
                    while ((count = input.read(buffer)) != -1) contents.write(buffer, 0, count);
                    networkFixture = new JSONObject(contents.toString(StandardCharsets.UTF_8.name()));
                }
                try { proof.put("syncNetwork", SyncNativeChecks.network(target, networkFixture)); }
                finally { fixture.delete(); }
            }
            Bundle result = new Bundle(); result.putString("stream", "\n" + proof.toString() + "\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            Bundle result = new Bundle();
            result.putString("stream", "\nNative services test failed: " + error.getClass().getSimpleName() + ": " + error.getMessage() + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }
    private void nativeCheck(String name, RunnableChecked action, JSONArray checks) throws Exception {
        setUp();
        try { action.run(); checks.put(name); }
        finally { clearFiles(); }
    }
    private void setUp() throws Exception {
        target = getTargetContext();
        clearFiles();
    }
    private void clearFiles() {
        if (target == null) return;
        for (String mode : BuildConfig.HOME?new String[]{"personal"}:new String[]{"work", "personal"}) {
            BrowserStore store = new BrowserStore(target, mode, BuildConfig.EDITION);
            try { new UpdateClient(target, store, config()).forgetToken(); } catch (Exception ignored) {}
            target.getSharedPreferences("cyphra-data-" + mode, Context.MODE_PRIVATE).edit().clear().commit();
        }
    }
    private UpdateClient.Config config() {
        try {
            android.content.pm.PackageInfo installed=target.getPackageManager().getPackageInfo(target.getPackageName(),0);
            return new UpdateClient.Config(BuildConfig.EDITION, BuildConfig.REPOSITORY, BuildConfig.UPDATE_KEY_ID,
                BuildConfig.UPDATE_KEY_SPKI, BuildConfig.ASSET_PREFIX, installed.versionName, installed.getLongVersionCode(), target.getPackageName());
        } catch(android.content.pm.PackageManager.NameNotFoundException error) {throw new IllegalStateException(error);}
    }
    private String primaryMode(){return BuildConfig.HOME?"personal":"work";}
    private UpdateClient updater(String mode) { return new UpdateClient(target, new BrowserStore(target, mode, BuildConfig.EDITION), config()); }
    private String fixture(String edition) throws Exception {
        return fixtureFile("updater-valid-" + edition + ".json");
    }
    private String fixtureFile(String name) throws Exception {
        try (InputStream input = getContext().getAssets().open(name)) {
            ByteArrayOutputStream result = new ByteArrayOutputStream(); byte[] buffer = new byte[4096]; int count;
            while ((count = input.read(buffer)) != -1) result.write(buffer, 0, count);
            return result.toString(StandardCharsets.UTF_8.name());
        }
    }
    private Object invoke(Object instance, String method, Class<?>[] types, Object... arguments) throws Exception {
        Method target = instance.getClass().getDeclaredMethod(method, types); target.setAccessible(true);
        try { return target.invoke(instance, arguments); }
        catch (InvocationTargetException error) {
            if (error.getCause() instanceof Exception) throw (Exception) error.getCause();
            throw error;
        }
    }
    private void rejects(RunnableChecked action) throws Exception {
        try { action.run(); fail("Security policy accepted an invalid value."); }
        catch (IllegalStateException | IllegalArgumentException expected) {}
    }
    private void rejectsWithMessage(String message,RunnableChecked action) throws Exception {
        try { action.run(); fail("Security policy accepted an invalid value."); }
        catch (IllegalStateException expected) { assertEquals(message,expected.getMessage()); }
    }
    private interface RunnableChecked { void run() throws Exception; }
    static void fail(String message) { throw new AssertionError(message); }
    static void assertTrue(boolean value) { if (!value) fail("Expected true."); }
    static void assertFalse(boolean value) { if (value) fail("Expected false."); }
    static void assertEquals(Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual)) fail("Expected " + expected + ", got " + actual + ".");
    }

    private static LocalImport parseFixture(String text) throws Exception {
        return LocalImport.parse(new java.io.ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    }
    private static void invalidFixture(byte[] bytes) throws Exception {
        try {
            LocalImport.parse(new java.io.ByteArrayInputStream(bytes));
            fail("Invalid import accepted.");
        } catch(java.io.IOException|IllegalArgumentException|IllegalStateException expected) {}
    }
    private void testAndroidReleases() throws Exception {
        String base="https://addons.mozilla.org/firefox/downloads/file/123/";
        for(AddonCatalog entry:AddonCatalog.values()){
            JSONObject file=new JSONObject().put("url",base+"fixture-1.0.xpi").put("status","public");
            String hash="sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
            file.put("size",3).put("hash",hash);
            JSONObject version=new JSONObject().put("file",file).put("version","1.0")
                .put("compatibility",new JSONObject().put("android",new JSONObject().put("min","120.0")));
            JSONObject fixture=new JSONObject().put("guid",entry.id).put("type","extension").put("current_version",version);
            AddonCatalog.Release release=entry.parse(fixture);
            assertEquals(entry,release.entry);
            assertEquals("1.0",release.version);
            testAddonBytes(release);
            for(Object bad:new Object[]{0,-1,3.5,"3",AddonCatalog.MAX_XPI+1}){
                file.put("size",bad);
                rejectRelease(entry,fixture);
            }
            file.put("size",3);
            for(String bad:new String[]{"",hash.substring(1),"sha256:abc",hash+"0",hash.replace('a','z')}){
                file.put("hash",bad);
                rejectRelease(entry,fixture);
            }
            file.put("hash",hash);
            for(String bad:new String[]{"http://addons.mozilla.org/firefox/downloads/file/1/a.xpi",
                    "https://addons.mozilla.org@invalid.example/firefox/downloads/file/1/a.xpi",
                    base+"a.xpi?next=1",base+"a.xpi#fragment",base+"%2fother.xpi",base+"../a.xpi"}){
                file.put("url",bad);
                rejectRelease(entry,fixture);
            }
            file.put("url",release.url).put("status","disabled");
            rejectRelease(entry,fixture);
            file.put("status","public");
            fixture.put("guid","other@example.invalid");
            rejectRelease(entry,fixture);
            fixture.put("guid",entry.id);
            version.put("version","");
            rejectRelease(entry,fixture);
            version.put("version","1.0").put("compatibility",new JSONObject().put("firefox",new JSONObject()));
            rejectRelease(entry,fixture);
        }
    }

    private void testAddonBytes(AddonCatalog.Release release)throws Exception{
        File dir=java.nio.file.Files.createTempDirectory(target.getCacheDir().toPath(),"addon-test-").toFile();
        AddonCatalog.Transfer transfer=new AddonCatalog.Transfer();
        try{
            for(String bad:new String[]{"","ab","abcd","abd"}){
                try{
                    transfer.stage(release,dir,new java.io.ByteArrayInputStream(bad.getBytes(StandardCharsets.UTF_8)));
                    fail("Accepted truncated, oversized or altered XPI.");
                }catch(java.io.IOException expected){}
                assertEquals(0,dir.list().length);
            }
            byte[] data="abc".getBytes(StandardCharsets.UTF_8);
            transfer.stage(release,dir,new java.io.ByteArrayInputStream(data));
            File staged=new File(new java.net.URI(transfer.localUri()));
            assertEquals(dir.getCanonicalFile(),staged.getParentFile().getCanonicalFile());
            assertEquals(3L,staged.length());
            transfer.discard();
            assertTrue(!staged.exists());
            try{transfer.localUri();fail("Canceled handoff.");}catch(java.io.IOException expected){}
            AddonCatalog.Transfer interrupted=new AddonCatalog.Transfer();
            try{
                interrupted.stage(release,dir,new java.io.ByteArrayInputStream(data){
                    @Override public int read(byte[] b,int offset,int len){
                        interrupted.discard();
                        return super.read(b,offset,len);
                    }
                });
                fail("Canceled stream reached publication.");
            }catch(java.io.InterruptedIOException expected){}
            assertEquals(0,dir.list().length);
        }finally{transfer.discard();dir.delete();}
    }

    private static void rejectRelease(AddonCatalog entry,JSONObject fixture) throws Exception {
        try{entry.parse(fixture);fail("Invalid add-on release accepted.");}
        catch(IllegalArgumentException expected){}
    }

    private void testNetscapeImport() throws Exception {
        BrowserStore store=new BrowserStore(target,primaryMode(),BuildConfig.EDITION);
        String start="<!DOCTYPE NETSCAPE-Bookmark-file-1>\n<DL><p>\n";
        String end="\n</DL><p>";
        String one="<DT><A HREF=\"https://example.org/\" ADD_DATE=\"100\">One &amp; two</A>";
        String export=start+one+"\n<DT><H3>Folder</H3>\n<DL><p>\n"
            +"<dt><a href='https://EXAMPLE.org:443'>Duplicate</a>\n"
            +"<DT><A HREF=\"https://example.net/?a=1&amp;b=2\">Reader&#39;s guide</A>"+end+end;
        BrowserStore.ImportPreview preview=store.preview(parseFixture(export));
        assertEquals(2,preview.added);
        assertEquals(1,preview.skipped);
        assertEquals(0,store.bookmarks().length());
        preview.confirm();
        assertEquals("One & two",store.bookmarks().getJSONObject(0).getString("title"));
        assertEquals("Reader's guide",store.bookmarks().getJSONObject(1).getString("title"));
        assertEquals("https://example.net/?a=1&b=2",store.bookmarks().getJSONObject(1).getString("url"));
        assertEquals(0,store.preview(parseFixture(export)).added);
        for(String bad:new String[]{"<script>ignored()</script>",one.replace("One","<img src='x'>"),
                one.replace("ADD_DATE","onclick"),one.replace("ADD_DATE","HREF"),
                one.replace("https://example.org/","javascript&#58;void(0)"),
                one.replace("https://example.org/","file:///tmp/x"),one.replace("https://","https://user@"),
                one.replace("</A>",""),one.replace("One","&#0;"),"<!--","</DL>"})
            invalidFixture((start+one+"\n"+bad+end).getBytes(StandardCharsets.UTF_8));
        invalidFixture((start+one).getBytes(StandardCharsets.UTF_8));
        invalidFixture((start+one+end+"\n<script/>").getBytes(StandardCharsets.UTF_8));
        String rows=String.join("\n",java.util.Collections.nCopies(250,one));
        assertEquals(249,parseFixture(start+rows+end).duplicates());
        invalidFixture((start+rows+"\n"+one+end).getBytes(StandardCharsets.UTF_8));
        String padded=start+"<!--"+new String(new char[LocalImport.MAX_BYTES]).replace((char)0,'x')+"-->\n"+one+end;
        invalidFixture(padded.getBytes(StandardCharsets.UTF_8));
        assertEquals(2,store.bookmarks().length());
    }

    private void testLocalImport() throws Exception {
        BrowserStore store=new BrowserStore(target,primaryMode(),BuildConfig.EDITION);
        store.addBookmark("Original","https://example.org/");
        LocalImport links=parseFixture("[{\"url\":\"https://EXAMPLE.org:443\"},"
            +"{\"title\":\"First\",\"url\":\"https://example.net/page\"},"
            +"{\"url\":\"https://example.net/page\"}]");
        BrowserStore.ImportPreview preview=store.preview(links);
        assertEquals(1,preview.added);
        assertEquals(2,preview.skipped);
        assertEquals(1,store.bookmarks().length());
        store.addBookmark("Concurrent","https://example.org/other");
        rejects(preview::confirm);
        assertEquals(2,store.bookmarks().length());
        BrowserStore.ImportPreview reviewed=store.preview(links);
        reviewed.confirm();
        rejects(reviewed::confirm);
        assertEquals(3,store.bookmarks().length());
        assertEquals(0,store.preview(links).added);
        assertEquals("Original",store.bookmarks().getJSONObject(1).getString("title"));
        BrowserStore.ImportPreview appearance=store.preview(parseFixture(
            "{\"version\":1,\"preferences\":{\"theme\":\"light\",\"text-scale\":\"110\"}}"));
        assertEquals("",store.stringPref("appearance.theme",""));
        appearance.confirm();
        assertEquals("light",store.stringPref("appearance.theme",""));
        if(!BuildConfig.HOME)assertEquals("",new BrowserStore(target,"work".equals(primaryMode())?"personal":"work",
            BuildConfig.EDITION).stringPref("appearance.theme",""));
        for(String url:new String[]{"file:///x","data:,x","about:config","resource://example.org/x",
                "javascript:void(0)","intent://example.org","content://example.org/file","http://localhost/",
                "https://127.0.0.1/","http://[::1]/","https://user@example.org/","https://example.org:65536"})
            invalidFixture(("[{\"url\":\""+url+"\"}]").getBytes(StandardCharsets.UTF_8));
        for(String json:new String[]{"[]","<html/>","[{}]","[{\"url\":\"https://example.org\",\"url\":\"https://example.net\"}]",
                "{\"version\":2,\"preferences\":{\"theme\":\"light\"}}",
                "{\"version\":1,\"preferences\":{\"theme\":\"light\",\"theme\":\"black\"}}",
                "{\"version\":1,\"preferences\":{\"text-scale\":110}}",
                "{\"version\":1,\"preferences\":{\"widget-mail\":\"Gmail\"}}",
                "{\"version\":1,\"preferences\":{\"theme\":\"black\",\"dns\":\"system\"}}",
                "{\"version\":1,\"preferences\":{\"text-scale\":\"999\"}}"})
            invalidFixture(json.getBytes(StandardCharsets.UTF_8));
        invalidFixture(new byte[]{(byte)0xff});
        invalidFixture(new byte[LocalImport.MAX_BYTES+1]);
        assertEquals("light",store.stringPref("appearance.theme",""));
        assertEquals(3,store.bookmarks().length());
    }

    public void testModeBoundBookmarksTabsAndHistory() throws Exception {
        if(BuildConfig.HOME){
            BrowserStore personal=new BrowserStore(target,"personal",BuildConfig.EDITION);
            personal.addBookmark("Everyday","https://example.org/home");personal.recordVisit("Everyday","https://example.org/home");
            personal.saveTabs(new JSONArray().put("https://example.org/home").put("javascript:alert(1)"));
            assertEquals(1,personal.bookmarks().length());assertEquals(1,personal.history().length());assertEquals(1,personal.tabs().length());
            rejects(()->new BrowserStore(target,"work",BuildConfig.EDITION));
            assertEquals("personal",EditionPolicy.launchMode("home","work","work","work"));
            try{target.getPackageManager().getActivityInfo(new android.content.ComponentName(target.getPackageName(),WorkActivity.class.getName()),0);fail("Home exposes a Work activity.");}
            catch(android.content.pm.PackageManager.NameNotFoundException expected){}
            rejects(()->personal.addBookmark("Script","javascript:alert(1)"));return;
        }
        BrowserStore work = new BrowserStore(target, "work", BuildConfig.EDITION);
        BrowserStore personal = new BrowserStore(target, "personal", BuildConfig.EDITION);
        work.addBookmark("Internal", "https://example.org/work");
        personal.addBookmark("Personal", "https://example.org/personal");
        assertEquals(1, work.bookmarks().length()); assertEquals(1, personal.bookmarks().length());
        assertFalse(personal.hasBookmark("https://example.org/work"));
        work.recordVisit("Sensitive", "https://example.org/work");
        personal.recordVisit("Personal", "https://example.org/personal");
        assertEquals(0, work.history().length()); assertEquals(1, personal.history().length());
        work.setBooleanPref("save-history", true); work.recordVisit("Opted in", "https://example.org/work");
        assertEquals(1, work.history().length());
        work.saveTabs(new JSONArray().put("https://example.org/work").put("javascript:alert(1)").put("file:///tmp/a").put("about:blank"));
        assertEquals(2, work.tabs().length()); assertEquals(0, personal.tabs().length());
        work.removeBookmark("https://example.org/work"); assertEquals(0, work.bookmarks().length());
        personal.clearHistory(); assertEquals(0, personal.history().length());
        rejects(() -> new BrowserStore(target, "other", BuildConfig.EDITION));
        rejects(() -> work.addBookmark("Script", "javascript:alert(1)"));
    }

    public void testOrdinaryTabSelectionAndLegacySessionStorage() throws Exception {
        BrowserStore store = new BrowserStore(target, primaryMode(), BuildConfig.EDITION);
        // Existing releases stored either URL strings or title/URL objects,
        // without a selected-tab preference. They still open the first tab.
        target.getSharedPreferences("cyphra-data-"+primaryMode(), Context.MODE_PRIVATE).edit()
            .putString("tabs", new JSONArray().put("https://example.org/legacy")
                .put(new JSONObject().put("url", "about:blank").put("title", "New tab")).toString())
            .remove("tabs-selected").commit();
        assertEquals(2, store.tabs().length()); assertEquals(0, store.selectedTab());

        JSONArray input = new JSONArray()
            .put(new JSONObject().put("url", "https://example.org/first").put("title", "First"))
            .put("javascript:alert(1)")
            .put(new JSONObject().put("url", "https://example.org/private").put("private", true))
            .put(new JSONObject().put("url", "about:blank").put("title", "New tab"))
            .put("https://example.org/last");
        store.saveTabs(input, 3);
        BrowserStore reopened = new BrowserStore(target, primaryMode(), BuildConfig.EDITION);
        assertEquals(3, reopened.tabs().length()); assertEquals(1, reopened.selectedTab());
        assertEquals("about:blank", reopened.tabs().getJSONObject(reopened.selectedTab()).getString("url"));
        assertFalse(reopened.tabs().toString().contains("example.org/private"));
        if(!BuildConfig.HOME)assertEquals(0, new BrowserStore(target, "personal", BuildConfig.EDITION).tabs().length());

        store.saveTabs(input, 999); assertEquals(2, store.selectedTab());
        store.saveTabs(input, -1); assertEquals(0, store.selectedTab());
        store.saveTabs(new JSONArray(), 4); assertEquals(0, store.tabs().length()); assertEquals(0, store.selectedTab());
    }

    public void testAppearanceResetKeepsProfileData() throws Exception {
        if(BuildConfig.HOME){
            BrowserStore store=new BrowserStore(target,"personal",BuildConfig.EDITION);
            store.addBookmark("Keep me","https://example.org/retained");store.setBooleanPref("save-history",false);
            java.util.Map<String,?> before=new java.util.HashMap<>(target.getSharedPreferences("cyphra-data-personal",Context.MODE_PRIVATE).getAll());
            java.util.Map<String,?> engineBefore=new java.util.HashMap<>(target.getSharedPreferences("cyphra-engine-personal",Context.MODE_PRIVATE).getAll());
            store.setStringPref(Appearance.PREFIX+"theme","black");store.setStringPref(Appearance.PREFIX+"home-alignment","center");store.setBooleanPref(Appearance.PREFIX+"home-reading",true);
            assertFalse(new Appearance(target,store).reading);Appearance.reset(store);
            assertEquals(before,target.getSharedPreferences("cyphra-data-personal",Context.MODE_PRIVATE).getAll());
            assertEquals(engineBefore,target.getSharedPreferences("cyphra-engine-personal",Context.MODE_PRIVATE).getAll());
            Appearance defaults=new Appearance(target,store);assertEquals("system",defaults.theme);assertEquals("grid",defaults.homeLayout);assertEquals("100",defaults.scaleChoice);assertFalse(defaults.reading);return;
        }
        BrowserStore work=new BrowserStore(target,"work",BuildConfig.EDITION);
        BrowserStore personal=new BrowserStore(target,"personal",BuildConfig.EDITION);
        work.addBookmark("Retained bookmark","https://example.org/retained");
        work.saveTabs(new JSONArray().put("about:blank").put("https://example.org/retained"),1);
        work.setStringPref("sync-config-encrypted-v2","opaque-profile-bound-fixture");
        work.setBooleanPref("save-history",false);
        updater("work").configureToken("github_pat_fixturefixturefixturefixturefixturefixturefixturefixture");
        java.util.Map<String,?> before=new java.util.HashMap<>(target.getSharedPreferences("cyphra-data-work",Context.MODE_PRIVATE).getAll());
        java.util.Map<String,?> engineBefore=new java.util.HashMap<>(target.getSharedPreferences("cyphra-engine-work",Context.MODE_PRIVATE).getAll());
        personal.setStringPref(Appearance.PREFIX+"theme","light");
        work.setStringPref(Appearance.PREFIX+"theme","black");
        work.setStringPref(Appearance.PREFIX+"text-scale","125");
        assertFalse(new Appearance(target,work).light);
        assertTrue(new Appearance(target,personal).light);
        Appearance.reset(work);
        assertEquals(before,target.getSharedPreferences("cyphra-data-work",Context.MODE_PRIVATE).getAll());
        assertEquals(engineBefore,target.getSharedPreferences("cyphra-engine-work",Context.MODE_PRIVATE).getAll());
        assertEquals("light",new Appearance(target,personal).theme);
        assertEquals("graphite",new Appearance(target,work).theme);
        assertEquals("100",new Appearance(target,work).scaleChoice);
        assertTrue(updater("work").hasToken());
        work.setStringPref(Appearance.PREFIX+"theme","not-a-theme");
        work.setStringPref(Appearance.PREFIX+"text-scale","1000000");
        assertEquals("graphite",new Appearance(target,work).theme);
        assertEquals("100",new Appearance(target,work).scaleChoice);
    }

    public void testAndroidPermissionCallbacksStayBound() throws Exception {
        Throwable[] failure={null};
        runOnMainSync(()->{try{checkAndroidPermissionCallbacksStayBound();}catch(Throwable error){failure[0]=error;}});
        if(failure[0] instanceof Exception)throw (Exception)failure[0];
        if(failure[0]!=null)throw new AssertionError("Native permission callback check failed.",failure[0]);
    }
    private void checkAndroidPermissionCallbacksStayBound() throws Exception {
        String denied=null;
        for(String permission:new String[]{android.Manifest.permission.CAMERA,android.Manifest.permission.RECORD_AUDIO,
            android.Manifest.permission.ACCESS_FINE_LOCATION,android.Manifest.permission.ACCESS_COARSE_LOCATION})
            if(target.checkSelfPermission(permission)!=android.content.pm.PackageManager.PERMISSION_GRANTED){denied=permission;break;}
        if(denied==null)fail("Permission checks require one denied runtime permission in the disposable test profile.");
        WebPrompts prompts=new WebPrompts(new PermissionTestActivity(target),new Appearance(target,new BrowserStore(target,primaryMode(),BuildConfig.EDITION)),session->"https://example.org/");
        PermissionDecision original=new PermissionDecision(),overlap=new PermissionDecision();
        seedPermissionRequest(prompts,original,denied);
        prompts.onAndroidPermissionsRequest(null,new String[]{denied},overlap);
        assertEquals(1,overlap.rejections);assertEquals(0,overlap.grants);
        assertTrue(permissionField(prompts,"permissionCallback")==original);
        assertEquals(0,original.rejections);assertEquals(0,original.grants);

        prompts.dismissPending();
        assertEquals(1,original.rejections);assertTrue((Boolean)permissionField(prompts,"androidPermissionInFlight"));
        PermissionDecision nextPage=new PermissionDecision();
        prompts.onAndroidPermissionsRequest(null,new String[]{denied},nextPage);
        assertEquals(1,nextPage.rejections);assertEquals(0,nextPage.grants);
        prompts.onRequestPermissionsResult(72,new int[]{android.content.pm.PackageManager.PERMISSION_GRANTED});
        assertEquals(0,original.grants);assertEquals(0,nextPage.grants);
        assertFalse((Boolean)permissionField(prompts,"androidPermissionInFlight"));
        assertEquals(null,permissionField(prompts,"permissionCallback"));assertEquals(null,permissionField(prompts,"requestedAndroidPermissions"));

        PermissionDecision forgedResult=new PermissionDecision();
        seedPermissionRequest(prompts,forgedResult,denied);
        prompts.onRequestPermissionsResult(71,new int[]{android.content.pm.PackageManager.PERMISSION_GRANTED});
        assertTrue(permissionField(prompts,"permissionCallback")==forgedResult);
        prompts.onRequestPermissionsResult(72,new int[]{android.content.pm.PackageManager.PERMISSION_GRANTED});
        assertEquals(1,forgedResult.rejections);assertEquals(0,forgedResult.grants);
        assertFalse((Boolean)permissionField(prompts,"androidPermissionInFlight"));

        PermissionDecision emptyResult=new PermissionDecision();
        seedPermissionRequest(prompts,emptyResult,denied);
        prompts.onRequestPermissionsResult(72,new int[0]);
        assertEquals(1,emptyResult.rejections);assertEquals(0,emptyResult.grants);

        PermissionDecision beforeRecreation=new PermissionDecision();
        seedPermissionRequest(prompts,beforeRecreation,denied);
        WebPrompts.PendingAndroidRequests retained=prompts.pendingAndroidRequests();prompts.dismissPending();
        WebPrompts replacement=new WebPrompts(new PermissionTestActivity(target),new Appearance(target,new BrowserStore(target,primaryMode(),BuildConfig.EDITION)),session->"https://next.example/");
        replacement.inheritPendingAndroidRequests(retained);
        PermissionDecision afterRecreation=new PermissionDecision();
        replacement.onAndroidPermissionsRequest(null,new String[]{denied},afterRecreation);
        assertEquals(1,beforeRecreation.rejections);assertEquals(1,afterRecreation.rejections);
        assertEquals(null,permissionField(replacement,"permissionCallback"));
        replacement.onRequestPermissionsResult(72,new int[]{android.content.pm.PackageManager.PERMISSION_GRANTED});
        assertEquals(0,beforeRecreation.grants);assertEquals(0,afterRecreation.grants);
        assertFalse((Boolean)permissionField(replacement,"androidPermissionInFlight"));

        // A retained file picker result has no website callback to complete and
        // releases only its own request code before another picker may start.
        replacement.inheritPendingAndroidRequests(new WebPrompts.PendingAndroidRequests(false,true));
        replacement.onActivityResult(72,Activity.RESULT_OK,null);
        assertTrue(replacement.pendingAndroidRequests().file);
        replacement.onActivityResult(71,Activity.RESULT_CANCELED,null);
        assertFalse(replacement.pendingAndroidRequests().file);
    }
    private static final class PermissionTestActivity extends Activity {
        PermissionTestActivity(Context context){attachBaseContext(context);}
    }
    private static final class PermissionDecision implements org.mozilla.geckoview.GeckoSession.PermissionDelegate.Callback {
        int grants,rejections;
        @Override public void grant(){grants++;}
        @Override public void reject(){rejections++;}
    }
    private static Object permissionField(WebPrompts prompts,String name) throws Exception {
        java.lang.reflect.Field field=WebPrompts.class.getDeclaredField(name);field.setAccessible(true);return field.get(prompts);
    }
    private static void seedPermissionRequest(WebPrompts prompts,PermissionDecision decision,String permission) throws Exception {
        for(String name:new String[]{"permissionCallback","requestedAndroidPermissions","androidPermissionInFlight"}){
            java.lang.reflect.Field field=WebPrompts.class.getDeclaredField(name);field.setAccessible(true);
            field.set(prompts,"permissionCallback".equals(name)?decision:"requestedAndroidPermissions".equals(name)?new String[]{permission}:true);
        }
    }

    public void testPinnedSignedManifestAndCrossEditionRefusal() throws Exception {
        UpdateClient client = updater(primaryMode());
        JSONObject valid = (JSONObject) invoke(client, "verifyManifest", new Class<?>[]{String.class}, fixture(BuildConfig.EDITION));
        assertEquals(BuildConfig.EDITION, valid.getString("edition"));
        assertEquals("org.cyphra.browser." + BuildConfig.EDITION, valid.getString("packageName"));
        assertEquals("android-v0.1.0", valid.getString("tag"));
        for(String otherEdition:new String[]{"team","public","home"})if(!BuildConfig.EDITION.equals(otherEdition))
            rejects(() -> invoke(client, "verifyManifest", new Class<?>[]{String.class}, fixture(otherEdition)));
        rejects(()->new UpdateClient.Config(BuildConfig.EDITION,BuildConfig.REPOSITORY,BuildConfig.UPDATE_KEY_ID,BuildConfig.UPDATE_KEY_SPKI,
            BuildConfig.ASSET_PREFIX,BuildConfig.VERSION_NAME,BuildConfig.VERSION_CODE,"org.cyphra.browser."+BuildConfig.EDITION+".preview075"));
        rejects(()->new UpdateClient.Config(BuildConfig.EDITION,BuildConfig.REPOSITORY,BuildConfig.UPDATE_KEY_ID,BuildConfig.UPDATE_KEY_SPKI,
            "Another-Edition",BuildConfig.VERSION_NAME,BuildConfig.VERSION_CODE,target.getPackageName()));
        rejects(()->new UpdateClient.Config(BuildConfig.EDITION,BuildConfig.REPOSITORY,"another-release-key",BuildConfig.UPDATE_KEY_SPKI,
            BuildConfig.ASSET_PREFIX,BuildConfig.VERSION_NAME,BuildConfig.VERSION_CODE,target.getPackageName()));
        JSONObject envelope = new JSONObject(fixture(BuildConfig.EDITION));
        String signature = envelope.getString("signature");
        envelope.put("signature", (signature.charAt(0) == 'A' ? "B" : "A") + signature.substring(1));
        rejects(() -> invoke(client, "verifyManifest", new Class<?>[]{String.class}, envelope.toString()));
        JSONObject extra = new JSONObject(fixture(BuildConfig.EDITION)); extra.put("untrusted", true);
        rejects(() -> invoke(client, "verifyManifest", new Class<?>[]{String.class}, extra.toString()));
        rejects(() -> invoke(client, "verifyManifest", new Class<?>[]{String.class}, "{}"));
    }

    public void testOnlyRepositoryApiAndGitHubAssetCdnAllowed() throws Exception {
        UpdateClient client = updater("personal");
        String api = "https://api.github.com/repos/" + BuildConfig.REPOSITORY;
        assertEquals(true, invoke(client, "isApiRequest", new Class<?>[]{String.class}, api + "/releases?per_page=30&page=1"));
        assertEquals(true, invoke(client, "isApiRequest", new Class<?>[]{String.class}, api + "/releases/assets/123"));
        for (String invalid : new String[]{"http://api.github.com/repos/" + BuildConfig.REPOSITORY + "/releases/assets/123",
            "https://api.github.com/repos/attacker/browser/releases/assets/123", api + "/releases/latest",
            api + "/releases/assets/123?token=secret", api + "/releases?per_page=30&page=6", "https://api.github.com@evil.example/a"}) {
            assertEquals(false, invoke(client, "isApiRequest", new Class<?>[]{String.class}, invalid));
        }
        String allowed = "https://release-assets.githubusercontent.com/github-production-release-asset/123/abc?sig=fixture";
        assertEquals(true, invoke(client, "isAssetRedirect", new Class<?>[]{String.class}, allowed));
        for (String invalid : new String[]{allowed.replace("https:", "http:"), allowed.replace(".com/", ".com.evil.example/"),
            allowed.replace("https://", "https://secret@"), allowed + "#fragment", "https://raw.githubusercontent.com/owner/repo/file",
            "https://release-assets.githubusercontent.com:443/github-production-release-asset/123/abc"}) {
            assertEquals(false, invoke(client, "isAssetRedirect", new Class<?>[]{String.class}, invalid));
        }
    }

    public void testCredentialsAreEncryptedAndBoundToMode() throws Exception {
        if(BuildConfig.HOME){
            UpdateClient client=updater("personal");String fake="github_pat_fixturefixturefixturefixturefixturefixturefixturefixture";
            rejects(()->client.configureToken("ghp_classic_token_is_not_a_fine_grained_read_token"));client.configureToken(fake);
            String encrypted=new BrowserStore(target,"personal",BuildConfig.EDITION).stringPref("github-token-encrypted","");
            assertTrue(client.hasToken());assertFalse(encrypted.contains(fake));assertEquals("",invoke(client,"credential",new Class<?>[]{}));
            rejects(()->updater("work"));
            rejects(()->new UpdateClient(target,new BrowserStore(target,"personal","public"),config()));
            client.forgetToken();assertFalse(client.hasToken());return;
        }
        UpdateClient work = updater("work"), personal = updater("personal");
        String fake = "github_pat_fixturefixturefixturefixturefixturefixturefixturefixture";
        rejects(() -> work.configureToken("ghp_classic_token_is_not_a_fine_grained_read_token"));
        work.configureToken(fake);
        BrowserStore workStore = new BrowserStore(target, "work", BuildConfig.EDITION);
        String encrypted = workStore.stringPref("github-token-encrypted", "");
        assertTrue(work.hasToken()); assertFalse(personal.hasToken()); assertFalse(encrypted.contains(fake));
        assertEquals(fake, invoke(work, "credential", new Class<?>[]{}));
        BrowserStore personalStore = new BrowserStore(target, "personal", BuildConfig.EDITION);
        personalStore.setStringPref("github-token-encrypted", encrypted);
        if(BuildConfig.TEAM)rejects(() -> invoke(personal, "credential", new Class<?>[]{}));
        else assertEquals("",invoke(personal,"credential",new Class<?>[]{}));
        work.forgetToken(); assertFalse(work.hasToken());
    }

    public void testSavedApkMustPassEveryInstallCheck() throws Exception {
        // A fixed older test baseline lets the signed, deliberately non-APK
        // fixture reach each install boundary after newer Cyphra releases.
        // verifyPackage still reads the real installed package and certificate.
        UpdateClient.Config baseline=new UpdateClient.Config(BuildConfig.EDITION,BuildConfig.REPOSITORY,BuildConfig.UPDATE_KEY_ID,
            BuildConfig.UPDATE_KEY_SPKI,BuildConfig.ASSET_PREFIX,"0.0.0",1,target.getPackageName());
        UpdateClient client = new UpdateClient(target,new BrowserStore(target,primaryMode(),BuildConfig.EDITION),baseline);
        UpdateClient personal = BuildConfig.HOME?null:new UpdateClient(target,new BrowserStore(target,"personal",BuildConfig.EDITION),baseline);
        String envelope = fixtureFile("updater-invalid-apk-" + BuildConfig.EDITION + ".json");
        JSONObject manifest = (JSONObject) invoke(client, "verifyManifest", new Class<?>[]{String.class}, envelope);
        if(baseline.compatibilityChannel){
            String version=manifest.getString("version");long code=manifest.getLong("versionCode");
            manifest.put("tag","android-v"+version+"-build"+code).put("packageName",target.getPackageName());
            manifest.getJSONObject("assets").getJSONObject("android-universal")
                .put("name",(BuildConfig.TEAM?"Cyphra-Team":BuildConfig.ASSET_PREFIX)+"-"+version+"-"+code+".apk");
            envelope=null;
        }
        Constructor<UpdateClient.Offer> constructor = UpdateClient.Offer.class.getDeclaredConstructor(JSONObject.class, String.class, String.class, boolean.class);
        constructor.setAccessible(true);
        UpdateClient.Offer offer = constructor.newInstance(manifest, envelope,
            "https://api.github.com/repos/" + BuildConfig.REPOSITORY + "/releases/assets/123", true);
        File folder = new File(target.getCacheDir(), "updates-"+primaryMode());
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IllegalStateException("Test cache could not be created.");
        File file = new File(folder, offer.name);
        File other = new File(target.getCacheDir(), "outside-" + offer.name);
        String changed="The saved APK changed after verification. Download it again.";
        try {
            try (FileOutputStream output = new FileOutputStream(file)) { output.write('x'); }
            // Matching signed hash and size still cannot turn a non-APK into an
            // Android package, nor bypass installed package/signer policy.
            rejectsWithMessage("The APK package or version does not match this installation.",() -> client.verifyForInstall(file, offer));
            try (FileOutputStream output = new FileOutputStream(file)) { output.write('y'); }
            rejectsWithMessage(changed,() -> client.verifyForInstall(file, offer));
            try (FileOutputStream output = new FileOutputStream(file)) { output.write(new byte[]{'x','x'}); }
            rejectsWithMessage(changed,() -> client.verifyForInstall(file, offer));
            // Boundary cases use the original correct size/hash, so an invalid
            // payload cannot hide a missing cache path or mode boundary check.
            try (FileOutputStream output = new FileOutputStream(file)) { output.write('x'); }
            try (FileOutputStream output = new FileOutputStream(other)) { output.write('x'); }
            rejectsWithMessage(changed,() -> client.verifyForInstall(other, offer));
            if(personal!=null)rejectsWithMessage(changed,() -> personal.verifyForInstall(file, offer));
            else {
                File removedMode=new File(target.getCacheDir(),"updates-work");if(!removedMode.isDirectory()&&!removedMode.mkdirs())throw new IllegalStateException("Could not create removed-profile fixture.");
                File wrongProfile=new File(removedMode,offer.name);try{try(FileOutputStream output=new FileOutputStream(wrongProfile)){output.write('x');}rejectsWithMessage(changed,()->client.verifyForInstall(wrongProfile,offer));}finally{wrongProfile.delete();removedMode.delete();}
            }
        } finally { file.delete(); other.delete(); }
    }

    public void testModernTlsProtocolsAndCiphers() throws Exception {
        try (javax.net.ssl.SSLSocket socket = (javax.net.ssl.SSLSocket) UpdateClient.secureSocketFactory().createSocket()) {
            assertTrue(socket.getEnabledProtocols().length > 0);
            for (String protocol : socket.getEnabledProtocols()) assertTrue(protocol.equals("TLSv1.2") || protocol.equals("TLSv1.3"));
            assertTrue(socket.getEnabledCipherSuites().length > 0);
            for (String suite : socket.getEnabledCipherSuites()) {
                assertTrue(suite.startsWith("TLS_")); assertFalse(suite.startsWith("TLS_RSA_WITH_"));
                assertTrue(suite.contains("_GCM_") || suite.contains("_CHACHA20_"));
                assertTrue(suite.startsWith("TLS_AES_") || suite.startsWith("TLS_CHACHA20_")
                    || suite.startsWith("TLS_ECDHE_") || suite.startsWith("TLS_DHE_"));
            }
        }
    }

    /** First Home release: inspect its actual published current offer anonymously.
     * This deliberately does not claim an older Home upgrade or download/install.
     */
    private JSONObject testRealPublishedCurrentHome() throws Exception {
        if(!BuildConfig.HOME||!"home".equals(BuildConfig.EDITION))throw new IllegalStateException("The current Home publication check requires the Home edition.");
        String started=java.time.Instant.now().toString();
        UpdateClient client=updater("personal");
        assertFalse(client.requiresToken());assertFalse(client.hasToken());
        UpdateClient.Offer offer=client.check();
        android.content.pm.PackageInfo installed=target.getPackageManager().getPackageInfo(target.getPackageName(),0);
        assertFalse(offer.newer);assertEquals(installed.versionName,offer.version);assertEquals(installed.getLongVersionCode(),offer.versionCode);
        assertEquals(target.getPackageName(),offer.packageName);assertEquals(BuildConfig.REPOSITORY,client.repository());
        assertEquals(BuildConfig.ASSET_PREFIX+"-"+offer.version+"-android-universal.apk",offer.name);
        // check() authenticates the envelope and exact release tag before it
        // constructs an Offer. Also bind that signed asset to the installed APK.
        File apk=new File(target.getApplicationInfo().sourceDir);
        assertEquals(offer.size,apk.length());
        java.security.MessageDigest digest=java.security.MessageDigest.getInstance("SHA-256");
        try(java.io.FileInputStream input=new java.io.FileInputStream(apk)){
            byte[] buffer=new byte[65536];int count;while((count=input.read(buffer))!=-1)digest.update(buffer,0,count);
        }
        StringBuilder hex=new StringBuilder();for(byte value:digest.digest())hex.append(String.format(java.util.Locale.ROOT,"%02x",value&255));
        assertEquals(offer.sha256,hex.toString());
        return new JSONObject().put("passed",true).put("scope","home-current-published-check").put("edition",BuildConfig.EDITION)
            .put("repository",client.repository()).put("packageName",offer.packageName).put("currentVersion",installed.versionName).put("offerVersion",offer.version)
            .put("versionCode",offer.versionCode).put("asset",offer.name).put("sha256",offer.sha256).put("size",offer.size).put("newer",offer.newer)
            .put("anonymous",true).put("manifestSignatureVerified",true).put("installedAPKMatchesSignedManifest",true)
            .put("fullDownload",false).put("installerInvoked",false).put("oldHomeReleaseUsed",false)
            .put("startedAt",started).put("finishedAt",java.time.Instant.now().toString());
    }

    /** Optional full release download from an older signed disposable install. */
    private JSONObject testRealPublishedGitHubUpdate() throws Exception {
        UpdateClient client = updater("personal");
        if (client.requiresToken()) throw new IllegalStateException("The native private update network check requires a user-configured fine-grained token.");
        UpdateClient.Offer offer = client.check();
        if (!offer.newer) throw new IllegalStateException("Install the older signed fixture before the native update qualification.");
        File apk = client.download(offer);
        try {
            client.verifyForInstall(apk, offer);
            long offset = apk.length() - 1;
            int original;
            try (RandomAccessFile file = new RandomAccessFile(apk, "rw")) {
                file.seek(offset); original = file.readUnsignedByte();
                file.seek(offset); file.write(original ^ 1); file.getFD().sync();
            }
            try { rejects(() -> client.verifyForInstall(apk, offer)); }
            finally {
                try (RandomAccessFile file = new RandomAccessFile(apk, "rw")) {
                    file.seek(offset); file.write(original); file.getFD().sync();
                }
            }
            client.verifyForInstall(apk, offer);
            JSONObject result = new JSONObject();
            result.put("passed", true); result.put("repository", BuildConfig.REPOSITORY);
            result.put("version", offer.version); result.put("packageName", offer.packageName);
            result.put("size", offer.size); result.put("sha256", offer.sha256);
            result.put("anonymous", true); result.put("fullDownload", true);
            result.put("manifestSignatureVerified", true); result.put("apkSignerMatchesInstalled", true);
            result.put("tamperRefused", true); result.put("installerInvoked", false);
            return result;
        } finally { apk.delete(); }
    }
}
