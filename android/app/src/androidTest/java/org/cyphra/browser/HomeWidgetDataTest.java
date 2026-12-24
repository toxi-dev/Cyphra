/* This Source Code Form is subject to the Mozilla Public License, v. 2.0. */
package org.cyphra.browser;
import java.io.IOException;
import java.net.InetAddress;
import org.json.JSONObject;
import static org.cyphra.browser.ServicesSecurityTest.*;

public class HomeWidgetDataTest {
    void weatherIncludesActualForecast() throws Exception {
        JSONObject w=HomeWidgetData.weatherCard("{\"current\":{\"temperature_2m\":18.3,\"weather_code\":2},\"daily\":{\"time\":[\"2026-12-17\",\"2026-12-18\"],\"temperature_2m_max\":[20,17],\"temperature_2m_min\":[14,12],\"weather_code\":[2,61]}}","Valletta","Malta");
        assertEquals("Valletta, Malta",w.getString("place"));
        assertEquals(18,w.getInt("temperature"));
        assertEquals(20,w.getJSONArray("days").getJSONObject(0).getInt("high"));
        assertEquals("Rain",w.getJSONArray("days").getJSONObject(1).getString("condition"));
    }
    void feedIsTextOnlyAndIgnoresUnsafeLinks() throws Exception {
        JSONObject out=HomeWidgetData.rss("<rss version=\"2.0\"><channel><item><title><![CDATA[<em>Local headline</em>]]></title><link>https://freemalta.com/news/a</link><pubDate>Thu, 17 Dec 2026 10:00:00 GMT</pubDate></item><item><title>bad</title><link>javascript:void(0)</link></item><item><title>local</title><link>https://127.0.0.1/admin</link></item></channel></rss>");
        assertEquals(1,out.getJSONArray("items").length());
        JSONObject row=out.getJSONArray("items").getJSONObject(0);
        assertEquals("Local headline",row.getString("title"));
        assertEquals("2026-12-17",row.getString("date"));
        JSONObject atom=HomeWidgetData.rss("<feed xmlns=\"http://www.w3.org/2005/Atom\"><entry><title>Next</title><link rel=\"alternate\" href=\"https://freemalta.com/next\"/><updated>2026-12-18T12:00:00Z</updated></entry></feed>");
        assertEquals("2026-12-18",atom.getJSONArray("items").getJSONObject(0).getString("date"));
    }
    void validatesDestinationsAndRejectsExternalEntities() throws Exception {
        assertEquals(null,HomeWidgetData.feedUri("https://freemalta.com/feed?token=redacted"));
        assertEquals("",HomeWidgetData.provider("https://api.open-meteo.com"));
        assertFalse(HomeWidgetData.publicAddress(InetAddress.getByName("127.0.0.1")));
        assertFalse(HomeWidgetData.publicAddress(InetAddress.getByName("100.64.1.1")));
        assertFalse(HomeWidgetData.publicAddress(InetAddress.getByName("fc00::1")));
        assertTrue(HomeWidgetData.publicAddress(InetAddress.getByName("1.1.1.1")));
        try {HomeWidgetData.rss("<!DOCTYPE rss SYSTEM \"http://example.org/a\"><rss/>"); fail("accepted DTD");}
        catch(IOException expected){}
    }
}
