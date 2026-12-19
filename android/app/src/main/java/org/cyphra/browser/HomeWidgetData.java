/* This Source Code Form is subject to the Mozilla Public License, v. 2.0. */
package org.cyphra.browser;

import android.util.Xml;
import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.URI;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.Socket;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import javax.net.ssl.SSLSocketFactory;
import java.net.URLEncoder;
import javax.net.ssl.HttpsURLConnection;

/** Opt-in public data only. No cookies, location service, HTML, redirects or credentials. */
final class HomeWidgetData {
    static final long WEATHER_FRESH=60*60*1000L, NEWS_FRESH=30*60*1000L, STALE_LIMIT=24*60*60*1000L;
    static final String PROVIDER="widget-weather-provider", FEED="widget-feed";
    static long cacheAge(long now,long fetched){
        return fetched<=0||fetched>now?Long.MAX_VALUE:now-fetched;
    }
    static boolean hasSavedSnapshot(long age){return age>=0&&age<STALE_LIMIT;}
    static boolean needsFetch(long age,long fresh,boolean manual){return age>=(manual?120000L:fresh);}
    private static final java.util.concurrent.ScheduledThreadPoolExecutor WATCHDOG=
        new java.util.concurrent.ScheduledThreadPoolExecutor(1,r->{Thread t=new Thread(r,"Cyphra widget timeout");t.setDaemon(true);return t;});
    private static final java.util.concurrent.ExecutorService LOOKUP=
        new java.util.concurrent.ThreadPoolExecutor(2,2,0L,java.util.concurrent.TimeUnit.MILLISECONDS,
            new java.util.concurrent.ArrayBlockingQueue<>(4),r->{Thread t=new Thread(r,"Cyphra widget DNS");t.setDaemon(true);return t;});
    static {WATCHDOG.setRemoveOnCancelPolicy(true);}
    static final class Request implements AutoCloseable {
        private final long expires;
        private final java.util.concurrent.ScheduledFuture<?> timer;
        private final java.util.concurrent.atomic.AtomicBoolean cancelled=new java.util.concurrent.atomic.AtomicBoolean();
        private final java.util.concurrent.atomic.AtomicReference<Socket> socket=new java.util.concurrent.atomic.AtomicReference<>();
        private final java.util.concurrent.atomic.AtomicReference<HttpsURLConnection> active=new java.util.concurrent.atomic.AtomicReference<>();
        private final java.util.concurrent.atomic.AtomicReference<java.util.concurrent.Future<?>> dns=new java.util.concurrent.atomic.AtomicReference<>();
        Request(){this(9500L);}
        Request(long limitMs){
            expires=System.nanoTime()+java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(limitMs);
            timer=WATCHDOG.schedule(this::abort,limitMs,java.util.concurrent.TimeUnit.MILLISECONDS);
        }
        int remaining() throws IOException{
            long ns=expires-System.nanoTime();
            if(cancelled.get()||ns<=0||Thread.currentThread().isInterrupted())throw new IOException("Widget request cancelled");
            return (int)Math.max(1L,java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(ns));
        }
        InetAddress[] resolve(String host)throws Exception {
            remaining();
            java.util.concurrent.Future<InetAddress[]> task=LOOKUP.submit(()->{remaining(); return InetAddress.getAllByName(host);});
            dns.set(task);
            try{return task.get(Math.min(remaining(),3000),java.util.concurrent.TimeUnit.MILLISECONDS);}
            finally{dns.compareAndSet(task,null);task.cancel(true);}
        }
        void attach(HttpsURLConnection c)throws IOException{
            active.set(c);
            try{remaining();}catch(IOException e){detach(c);c.disconnect();throw e;}
        }
        void track(Socket s)throws IOException{
            socket.set(s);
            try{remaining();}catch(IOException e){socket.compareAndSet(s,null);s.close();throw e;}
        }
        void detach(HttpsURLConnection c){active.compareAndSet(c,null);socket.set(null);}
        private void abort(){
            cancelled.set(true);
            java.util.concurrent.Future<?> pending=dns.getAndSet(null);if(pending!=null)pending.cancel(true);
            Socket s=socket.getAndSet(null);if(s!=null)try{s.close();}catch(IOException ignored){}
            HttpsURLConnection c=active.getAndSet(null);if(c!=null)c.disconnect();
        }
        void cancel(){
            cancelled.set(true);timer.cancel(false);
            // Closing a platform connection is deliberately never done on the UI thread.
            WATCHDOG.execute(this::abort);
        }
        @Override public void close(){timer.cancel(false);}
    }
    static URI https(String raw) {
        try {
            URI u=new URI(raw.trim());
            String h=u.getHost();
            if(!"https".equalsIgnoreCase(u.getScheme()) || h==null || !h.contains(".") ||
               !Character.isLetter(h.charAt(h.length()-1)) || h.toLowerCase(java.util.Locale.ROOT).endsWith(".local") ||
               u.getUserInfo()!=null || u.getRawFragment()!=null || (u.getPort()!=-1&&u.getPort()!=443) ||
               raw.length()>300) return null;
            return u;
        } catch(Exception e){return null;}
    }
    static URI feedUri(String raw){
        URI u=https(raw);return u!=null&&u.getRawQuery()==null?u:null;
    }
    static String provider(String raw) {
        URI u=https(raw);
        if(u==null||u.getRawQuery()!=null||!(u.getRawPath().isEmpty()||"/".equals(u.getRawPath())))return "";
        String h=u.getHost().toLowerCase(java.util.Locale.ROOT);
        // Hosted free service is not a product endpoint. Require a compliant proxy or self-host.
        if(h.equals("open-meteo.com")||h.endsWith(".open-meteo.com"))return "";
        return "https://"+h;
    }
    static String fetch(URI uri,String accept,Request request) throws Exception {
        request.remaining();
        if(uri==null)throw new IOException("Invalid endpoint");
        Set<InetAddress> approved=new HashSet<>(Arrays.asList(request.resolve(uri.getHost())));
        if(approved.isEmpty()||!approved.stream().allMatch(HomeWidgetData::publicAddress))throw new IOException("Non-public widget host");
        HttpsURLConnection c=(HttpsURLConnection)uri.toURL().openConnection(Proxy.NO_PROXY);
        c.setSSLSocketFactory(new PublicTls(c.getSSLSocketFactory(),approved,request));
        c.setRequestMethod("GET"); c.setUseCaches(false); c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(Math.min(request.remaining(),4000)); c.setReadTimeout(Math.min(request.remaining(),4000));
        c.setRequestProperty("Accept",accept);
        c.setRequestProperty("Cookie","");
        c.setRequestProperty("User-Agent","Cyphra Browser Home");
        try {
            request.attach(c);request.remaining();
            if(c.getResponseCode()!=200)throw new IOException("Provider unavailable");
            request.remaining();
            if(c.getContentLengthLong()>384000)throw new IOException("Too large");
            try(InputStream is=c.getInputStream(); ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                byte[] buffer=new byte[4096]; int read;
                while((read=is.read(buffer))!=-1) {
                    request.remaining();
                    if(bytes.size()+read>384000)throw new IOException("Too large");
                    bytes.write(buffer,0,read);
                }
                request.remaining();return bytes.toString("UTF-8");
            }
        } finally {request.detach(c);c.disconnect();}
    }
    static boolean publicAddress(InetAddress inet){
        if(inet.isAnyLocalAddress()||inet.isLoopbackAddress()||inet.isLinkLocalAddress()||inet.isSiteLocalAddress()||inet.isMulticastAddress())return false;
        byte[] raw=inet.getAddress();int a=Byte.toUnsignedInt(raw[0]),b=Byte.toUnsignedInt(raw[1]);
        if(raw.length==4){
            int c=Byte.toUnsignedInt(raw[2]);
            return !(a==0||a>=224||a==100&&b>=64&&b<=127||a==192&&(b==0||b==168||b==88&&c==99)||
                a==198&&(b==18||b==19||b==51&&c==100)||a==203&&b==0&&c==113);
        }
        // Public global unicast only; exclude documentation and common tunneling/synthetic prefixes.
        return (a&0xe0)==0x20 && !(a==0x20&&(b==2||b==1&&((raw[2]==0&&raw[3]==0)||(raw[2]==0x0d&&raw[3]==(byte)0xb8))));
    }
    private static final class PublicTls extends SSLSocketFactory {
        private final SSLSocketFactory base;private final Set<InetAddress> approved;private final Request request;
        PublicTls(SSLSocketFactory base,Set<InetAddress> approved,Request request){this.base=base;this.approved=approved;this.request=request;}
        private Socket check(Socket s) throws IOException {
            if(s==null||!approved.contains(s.getInetAddress())||!publicAddress(s.getInetAddress())){
                if(s!=null)s.close();throw new IOException("Unapproved widget destination");
            }
            request.track(s);return s;
        }
        private InetAddress chosen() {return approved.iterator().next();}
        @Override public String[] getDefaultCipherSuites(){return base.getDefaultCipherSuites();}
        @Override public String[] getSupportedCipherSuites(){return base.getSupportedCipherSuites();}
        @Override public Socket createSocket(Socket s,String host,int port,boolean close) throws IOException {
            check(s);return check(base.createSocket(s,host,port,close));
        }
        @Override public Socket createSocket(String host,int port) throws IOException {
            return check(base.createSocket(chosen(),port));
        }
        @Override public Socket createSocket(String host,int port,InetAddress local,int localPort) throws IOException {
            return check(base.createSocket(chosen(),port,local,localPort));
        }
        @Override public Socket createSocket(InetAddress address,int port) throws IOException {
            if(!approved.contains(address))throw new IOException("Unapproved widget destination");
            return check(base.createSocket(address,port));
        }
        @Override public Socket createSocket(InetAddress address,int port,InetAddress local,int localPort) throws IOException {
            if(!approved.contains(address))throw new IOException("Unapproved widget destination");
            return check(base.createSocket(address,port,local,localPort));
        }
    }
    static String q(String s) throws Exception {return URLEncoder.encode(s,"UTF-8");}
    static JSONObject weatherApi(String key,String city,Request request) throws Exception {
        if(!WeatherCredential.valid(key)||!AppearancePanel.validCity(city))throw new IOException("Weather not configured");
        URI uri=new URI("https://api.weatherapi.com/v1/forecast.json?key="+q(key)+"&q="+q(city)+"&days=3&aqi=no&alerts=no");
        return managedForecast(fetch(uri,"application/json",request));
    }
    static JSONObject managedForecast(String raw)throws Exception{
        JSONObject doc=new JSONObject(raw), loc=doc.getJSONObject("location"), now=doc.getJSONObject("current");
        JSONArray forecasts=doc.getJSONObject("forecast").getJSONArray("forecastday"), days=new JSONArray();
        for(int i=0;i<Math.min(3,forecasts.length());i++){
            JSONObject row=forecasts.getJSONObject(i),day=row.getJSONObject("day");String date=row.getString("date");
            if(!date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))throw new IOException("Invalid forecast");
            days.put(new JSONObject().put("date",date).put("high",temperature(day.getDouble("maxtemp_c")))
                .put("low",temperature(day.getDouble("mintemp_c"))).put("condition",plain(day.getJSONObject("condition").getString("text"),48)));
        }
        long observed=now.getLong("last_updated_epoch")*1000L;
        if(days.length()==0||observed<=0)throw new IOException("Invalid forecast");
        return new JSONObject().put("place",plain(loc.getString("name"),68)+", "+plain(loc.getString("country"),54))
            .put("temperature",temperature(now.getDouble("temp_c"))).put("condition",plain(now.getJSONObject("condition").getString("text"),48))
            .put("observedAt",observed).put("days",days);
    }
    static JSONObject weather(String base,String city,Request request) throws Exception {
        String root=provider(base);
        if(root.isEmpty()||!AppearancePanel.validCity(city))throw new IOException("Weather not configured");
        JSONObject place=null;
        String requested=city.split(",",2)[0].trim();
        String specified=city.contains(",")?city.split(",",2)[1].trim():"";
        JSONArray places=new JSONObject(fetch(https(root+"/v1/search?name="+q(requested)+"&count=10&language=en"),"application/json",request)).getJSONArray("results");
        for(int i=0;i<places.length();i++){
            JSONObject row=places.getJSONObject(i);
            boolean exact=requested.equalsIgnoreCase(row.optString("name"));
            boolean region=specified.isEmpty()||specified.equalsIgnoreCase(row.optString("country"))||specified.equalsIgnoreCase(row.optString("country_code"))||specified.equalsIgnoreCase(row.optString("admin1"));
            if(exact&&region) {
                if(place!=null)throw new IOException("Choose a more specific city");
                place=row;
            }
        }
        if(place==null)throw new IOException("City not found");
        double lat=place.getDouble("latitude"), lon=place.getDouble("longitude");
        if(!Double.isFinite(lat)||!Double.isFinite(lon)||Math.abs(lat)>90||Math.abs(lon)>180)throw new IOException("Invalid coordinates");
        String url=String.format(java.util.Locale.ROOT,"%s/v1/forecast?latitude=%.3f&longitude=%.3f&current=temperature_2m,weather_code&daily=temperature_2m_max,temperature_2m_min,weather_code&timezone=auto&forecast_days=3",root,lat,lon);
        return weatherCard(fetch(https(url),"application/json",request),plain(place.optString("name"),72),plain(place.optString("country"),54));
    }
    static JSONObject weatherCard(String raw,String city,String country) throws Exception {
        JSONObject doc=new JSONObject(raw), cur=doc.getJSONObject("current"), daily=doc.getJSONObject("daily");
        JSONObject out=new JSONObject().put("place",country.isEmpty()?city:city+", "+country)
                .put("temperature",temperature(cur.getDouble("temperature_2m")))
                .put("condition",condition(cur.getInt("weather_code")));
        JSONArray days=new JSONArray();
        JSONArray dates=daily.getJSONArray("time"), highs=daily.getJSONArray("temperature_2m_max");
        JSONArray lows=daily.getJSONArray("temperature_2m_min"), codes=daily.getJSONArray("weather_code");
        for(int i=0;i<Math.min(3,dates.length());i++){
            String date=dates.getString(i);
            if(!date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))throw new IOException("Invalid forecast date");
            days.put(new JSONObject().put("date",date).put("high",temperature(highs.getDouble(i))).put("low",temperature(lows.getDouble(i))).put("condition",condition(codes.getInt(i))));
        }
        if(days.length()==0)throw new IOException("No forecast");
        return out.put("days",days);
    }
    static int temperature(double d) throws IOException {
        if(!Double.isFinite(d)||d < -100||d > 70) throw new IOException("Invalid temperature");
        return (int)Math.round(d);
    }
    static String condition(int code){
        if(code==0)return "Clear";
        if(code<=3&&code>0)return "Cloudy";
        if(code==45||code==48)return "Fog";
        if(code>=51&&code<=67||code>=80&&code<=82)return "Rain";
        if(code>=71&&code<=77||code==85||code==86)return "Snow";
        if(code>=95&&code<=99)return "Thunderstorms";
        return "Conditions unavailable";
    }
    static JSONObject rss(String raw) throws Exception {
        if(raw.toUpperCase(java.util.Locale.ROOT).contains("<!DOCTYPE")||
           raw.toUpperCase(java.util.Locale.ROOT).contains("<!ENTITY")) throw new IOException("Unsafe XML");
        XmlPullParser xml=Xml.newPullParser();
        xml.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false);
        xml.setInput(new StringReader(raw));
        JSONArray result=new JSONArray(); String title="",link="",published="",textField="";
        int item=-1, field=-1; boolean isFeed=false; String root="";
        for(int event=xml.getEventType();event!=XmlPullParser.END_DOCUMENT;event=xml.next()){
            int depth=xml.getDepth();
            if(depth>32)throw new IOException("XML too deeply nested");
            if(event==XmlPullParser.START_TAG){
                String tag=xml.getName().toLowerCase(java.util.Locale.ROOT);
                if(depth==1){root=tag;isFeed=tag.equals("rss")||tag.equals("feed");}
                if(item<0&&(root.equals("rss")&&depth==3&&tag.equals("item")||root.equals("feed")&&depth==2&&tag.equals("entry"))){
                    item=depth; title="";link="";published="";
                } else if(item>0&&depth==item+1&&(tag.equals("title")||tag.equals("link")||tag.equals("pubdate")||tag.equals("published")||tag.equals("updated"))){
                    String href=xml.getAttributeValue(null,"href"), rel=xml.getAttributeValue(null,"rel");
                    if(tag.equals("link")&&href!=null&&(rel==null||"alternate".equals(rel))&&link.isEmpty())link=href;
                    else if(href==null){textField=tag;field=depth;}
                }
            } else if((event==XmlPullParser.TEXT||event==XmlPullParser.CDSECT)&&field>item&&item>0){
                String t=xml.getText();
                if(textField.equals("title")&&title.length()<400)title+=t;
                if(textField.equals("link")&&link.length()<300)link+=t;
                if((textField.equals("pubdate")||textField.equals("published")||textField.equals("updated"))&&published.length()<70)published+=t;
            } else if(event==XmlPullParser.END_TAG){
                if(depth==field){textField="";field=-1;}
                if(depth==item){
                    URI safe=https(link); String caption=plain(title,150);
                    if(safe!=null&&!caption.isEmpty())result.put(new JSONObject().put("title",caption).put("url",safe.toString()).put("source",safe.getHost()).put("date",newsDate(published)));
                    if(result.length()>=5)break;
                    item=-1;field=-1;textField="";
                }
            }
        }
        if(!isFeed)throw new IOException("RSS or Atom feed required");
        return new JSONObject().put("items",result);
    }
    static String newsDate(String value){
        String date=value.trim();
        try{return java.time.ZonedDateTime.parse(date,java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toLocalDate().toString();}
        catch(java.time.DateTimeException ignored){}
        try{return java.time.OffsetDateTime.parse(date).toLocalDate().toString();}
        catch(java.time.DateTimeException ignored){}
        return "";
    }
    static String plain(String v,int max){
        String s=v.replaceAll("<[^>]{0,255}>"," ").replaceAll("[\\p{Cc}\\p{Cf}]"," ").replaceAll("\\s+"," ").trim();
        if(s.length()<=max)return s;
        int end=Character.isHighSurrogate(s.charAt(max-1))?max-1:max;
        return s.substring(0,end)+"…";
    }
    private HomeWidgetData(){}
}
