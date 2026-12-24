/* This Source Code Form is subject to the Mozilla Public License, v. 2.0. */
package org.cyphra.browser;
import org.json.JSONObject;
import java.util.Arrays;
import static org.cyphra.browser.ServicesSecurityTest.*;

public class HomeStudioTest {
    private final android.content.Context context;
    HomeStudioTest(android.content.Context testPackage){
        context=new android.content.ContextWrapper(testPackage){
            @Override public android.content.Context getApplicationContext(){return this;}
        };
    }
    void homeChoicesSurviveStoreReopenAndRespectProfiles(){
        // Use the instrumentation package's files, never target profile data.
        BrowserStore personal=new BrowserStore(context,"personal","home");
        BrowserStore work=new BrowserStore(context,"work","team");
        String background=Appearance.PREFIX+HomeStyle.BACKGROUND.key;
        String links=Appearance.PREFIX+HomeStyle.LINKS.key;
        String[] keys={background,links,"home.studio.bookmarks",Appearance.PREFIX+"home-bookmarks"};
        personal.removePrefs(keys);
        work.removePrefs(keys);
        try{
            personal.setStringPref(links,"compact");
            personal.setStringPref(background,"dots");
            BrowserStore reopened=new BrowserStore(context,"personal","home");
            assertEquals(2,HomeStyle.LINKS.index(reopened));
            assertEquals(2,HomeStyle.BACKGROUND.index(reopened));
            assertEquals(0,HomeStyle.LINKS.index(work));
            assertEquals(0,HomeStyle.BACKGROUND.index(work));
            reopened.setStringPref(background,"unknown");
            assertEquals(0,HomeStyle.BACKGROUND.index(reopened));
            assertEquals(2,HomeStyle.LINKS.index(reopened));
            reopened.setBooleanPref("home.studio.bookmarks",false);
            assertFalse(HomeStudio.visible(reopened,"bookmarks"));
            reopened.setBooleanPref(Appearance.PREFIX+"home-bookmarks",true);
            assertTrue(HomeStudio.visible(reopened,"bookmarks"));
        }finally{
            personal.removePrefs(keys);
        }
    }
    void appearanceResetClearsAllGradientSettingsWithoutTouchingOtherProfiles(){
        BrowserStore personal=new BrowserStore(context,"personal","home");
        BrowserStore work=new BrowserStore(context,"work","team");
        String[] keys={HomeStyle.COLOR,HomeStyle.COLOR_END,HomeStyle.COLOR_MODE,HomeStyle.COLOR_DIRECTION,HomeStyle.COLOR_BLEND};
        try{
            for(String key:keys){personal.setStringPref(key,"fixture");work.setStringPref(key,"preserved");}
            Appearance.reset(personal);
            for(String key:keys){
                assertEquals("",personal.stringPref(key,""));
                assertEquals("preserved",work.stringPref(key,""));
            }
        }finally{personal.removePrefs(keys);work.removePrefs(keys);}
    }
    void layoutRespondsToWindowAndLargeText(){
        assertEquals(1,HomeStudio.columns(320,false,true));
        assertEquals(2,HomeStudio.columns(390,false,false));
        assertEquals(3,HomeStudio.columns(390,false,true));
        assertEquals(4,HomeStudio.columns(600,false,true));
        assertEquals(1,HomeStudio.columns(600,true,true));
    }
    void layoutDoesNotReactivateHiddenFeedsOrChangeWork(){
        BrowserStore personal=new BrowserStore(context,"personal","home");
        BrowserStore work=new BrowserStore(context,"work","team");
        String[] keys={"home.studio.preset","home.studio.order","home.studio.weather","home.studio.headlines",
            "home.studio.shortcuts","home.studio.bookmarks",Appearance.PREFIX+"widget-ads",
            Appearance.PREFIX+"home-bookmarks",Appearance.PREFIX+"home-links"};
        personal.removePrefs(keys);
        work.removePrefs(keys);
        try{
            HomeStudio.applyPreset(personal,"focused");
            assertFalse(HomeStudio.visible(personal,"shields"));
            assertEquals(2,HomeStyle.LINKS.index(personal));
            HomeStudio.applyPreset(personal,"dashboard");
            BrowserStore reopened=new BrowserStore(context,"personal","home");
            assertEquals("shields",HomeStudio.order(reopened).get(2));
            assertTrue(HomeStudio.visible(reopened,"shields"));
            assertFalse(HomeStudio.visible(reopened,"weather"));
            assertFalse(HomeStudio.visible(reopened,"headlines"));
            assertEquals(1,HomeStyle.LINKS.index(reopened));
            assertEquals("balanced",HomeStudio.preset(work));
            assertTrue(HomeStudio.visible(work,"weather"));
        }finally{personal.removePrefs(keys);}
    }
    void sectionEditsPersistWithoutOptingIn(){
        BrowserStore store=new BrowserStore(context,"personal","home");
        String[] keys={"home.studio.order","home.studio.weather","home.studio.bookmarks",
            Appearance.PREFIX+"home-bookmarks",HomeWidgetData.PROVIDER,HomeWidgetData.FEED};
        store.removePrefs(keys);
        try{
            HomeStudio.move(store,"shortcuts",-1);
            HomeStudio.move(store,"bookmarks",-1);
            HomeStudio.setVisible(store,"bookmarks",false);
            HomeStudio.setVisible(store,"weather",false);
            HomeStudio.setVisible(store,"weather",true);
            BrowserStore reopened=new BrowserStore(context,"personal","home");
            assertEquals("bookmarks",HomeStudio.order(reopened).get(0));
            assertFalse(HomeStudio.visible(reopened,"bookmarks"));
            assertFalse(reopened.booleanPref("home.studio.bookmarks",true));
            assertTrue(HomeStudio.visible(reopened,"weather"));
            assertEquals("",reopened.stringPref(HomeWidgetData.PROVIDER,""));
            assertEquals("",reopened.stringPref(HomeWidgetData.FEED,""));
        }finally{store.removePrefs(keys);}
    }
    void orderKeepsOnlyKnownUniqueItems(){
        assertEquals(Arrays.asList("weather","shortcuts","bookmarks","shields","headlines"),
            HomeStudio.normalize("weather,invalid,weather,shortcuts"));
    }
    void quickLinksValidateWebAddressAndOwnTitle(){
        assertEquals(null,HomeStudio.link("Bad","javascript:void(0)"));
        assertEquals(null,HomeStudio.link("Bad","https://user:password@example.org"));
        assertEquals("Fixture",HomeStudio.link("Fixture","https://example.org/news").title);
    }
    void providerHappyPathRendersObservationAndThreeDays() throws Exception{
        JSONObject d=HomeWidgetData.managedForecast("{\"location\":{\"name\":\"Fixture City\",\"country\":\"Fixture Country\"},\"current\":{\"temp_c\":17.6,\"last_updated_epoch\":1797512400,\"condition\":{\"text\":\"Cloudy\"}},\"forecast\":{\"forecastday\":[{\"date\":\"2026-12-17\",\"day\":{\"maxtemp_c\":20.1,\"mintemp_c\":13.2,\"condition\":{\"text\":\"Rain\"}}},{\"date\":\"2026-12-18\",\"day\":{\"maxtemp_c\":19.2,\"mintemp_c\":12.5,\"condition\":{\"text\":\"Sunny\"}}},{\"date\":\"2026-12-19\",\"day\":{\"maxtemp_c\":18.3,\"mintemp_c\":14.2,\"condition\":{\"text\":\"Cloudy\"}}}]}}");
        assertEquals("Fixture City, Fixture Country",d.getString("place"));
        assertEquals(18,d.getInt("temperature"));
        assertEquals(1797512400000L,d.getLong("observedAt"));
        assertEquals(3,d.getJSONArray("days").length());
        assertEquals(13,d.getJSONArray("days").getJSONObject(0).getInt("low"));
    }
    void providerErrorNeverFakesZeroTemperature() throws Exception{
        try{HomeWidgetData.managedForecast("{\"error\":{\"code\":1006,\"message\":\"No matching location\"}}");fail("accepted a provider error");}
        catch(org.json.JSONException expected){}
    }
}
