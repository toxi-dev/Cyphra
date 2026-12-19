/* MPL-2.0. Strict, bounded interchange files. No URI resolution or network I/O. */
package org.cyphra.browser;

import android.util.JsonReader;
import android.util.JsonToken;
import java.io.*;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class LocalImport {
    static final int MAX_BYTES = 128 * 1024;
    private static final int MAX_LINKS = 250;
    private final Map<String,String> links = new LinkedHashMap<>();
    private final Map<String,String> settings = new LinkedHashMap<>();
    private int duplicates;
    private LocalImport() {}

    static LocalImport parse(InputStream input) throws IOException {
        byte[] bytes = new byte[MAX_BYTES + 1];
        int used = 0;
        while (used < bytes.length) {
            int n = input.read(bytes, used, bytes.length - used);
            if (n < 0) break;
            if (n == 0) throw new IOException();
            used += n;
        }
        if (used == 0 || used > MAX_BYTES) throw new IOException();
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes,0,used)).toString();
        LocalImport plan = new LocalImport();
        if (text.startsWith("\uFEFF")) text=text.substring(1);
        if (text.startsWith("<")) {
            plan.readNetscape(text);
            return plan;
        }
        try (JsonReader reader = new JsonReader(new StringReader(text))) {
            reader.setLenient(false);
            if (reader.peek() == JsonToken.BEGIN_ARRAY) plan.readLinks(reader);
            else plan.readSettings(reader);
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException();
        }
        return plan;
    }

    private static String string(JsonReader reader,int limit) throws IOException {
        if (reader.peek() != JsonToken.STRING) throw new IOException();
        return checked(reader.nextString(),limit);
    }

    private static String checked(String value,int limit) throws IOException {
        if (value.length()>limit || value.trim().isEmpty() ||
                value.matches("(?s).*[\\p{Cc}\\p{Cf}\\p{Cs}].*")) throw new IOException();
        return value;
    }

    // Only public-style DNS names. Never resolve a host to validate an import.
    static String key(String url) {
        if (!BrowserStore.isWebURL(url)) return null;
        URI uri = URI.create(url);
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (!host.matches("[a-z0-9.-]+[.][a-z][a-z0-9-]*") ||
                host.matches(".*[.](localhost|local|internal|lan|home|onion|arpa)") ||
                uri.getRawAuthority().endsWith(":")) return null;
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        int port = uri.getPort();
        boolean standard = port<0 || port==("https".equals(scheme)?443:80);
        return scheme+"://"+host+(standard?"":":"+port)
            +(uri.getRawPath().isEmpty()?"/":uri.getRawPath())
            +(uri.getRawQuery()==null?"":"?"+uri.getRawQuery())
            +(uri.getRawFragment()==null?"":"#"+uri.getRawFragment());
    }

    // One record per line, as emitted by Netscape-style browser exports.
    // These expressions recognize data only. No DOM, renderer or resource loader.
    private static final Pattern HEADER = Pattern.compile("(?i)<!DOCTYPE[ \\t]++NETSCAPE-Bookmark-file-1>");
    private static final Pattern OPEN = Pattern.compile("(?i)<DL>(?:<p>)?");
    private static final Pattern CLOSE = Pattern.compile("(?i)</DL>(?:<p>)?");
    private static final Pattern INFO = Pattern.compile("(?i)(?:<META[ \\t]++HTTP-EQUIV=\"Content-Type\"[ \\t]++CONTENT=\"text/html;[ \\t]*+charset=UTF-8\">|<(TITLE|H1)(?:[ \\t]++(?:ADD_DATE|LAST_MODIFIED|PERSONAL_TOOLBAR_FOLDER|ID|PLACES_ROOT|BOOKMARKS_MENU|UNFILED_BOOKMARKS|TOOLBAR_FOLDER)=\"[^<>\"]*+\"){0,12}+>[^<>]*+</\\1>)");
    private static final Pattern FOLDER = Pattern.compile("(?i)<DT>[ \\t]*+<H3(?:[ \\t]++(?:ADD_DATE|LAST_MODIFIED|PERSONAL_TOOLBAR_FOLDER|ID|PLACES_ROOT|BOOKMARKS_MENU|UNFILED_BOOKMARKS|TOOLBAR_FOLDER)=\"[^<>\"]*+\"){0,12}+>[^<>]*+</H3>");
    private static final Pattern LINK = Pattern.compile("(?i)(?:<DT>[ \\t]*+)?<A[ \\t]++HREF[ \\t]*+=[ \\t]*+([\"'])([^<>\"']++)\\1((?:[ \\t]++(?:ADD_DATE|LAST_MODIFIED|LAST_VISIT|ICON_URI|ICON|SHORTCUTURL|TAGS|LAST_CHARSET|POST_DATA)=\"[^<>\"]*+\"){0,16}+)[ \\t]*+>([^<>]*+)</A>");
    private static final Pattern ENTITY = Pattern.compile("&(amp|quot|apos|lt|gt|nbsp|#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6});");

    private static String decode(String raw) throws IOException {
        Matcher refs=ENTITY.matcher(raw);
        StringBuilder text=new StringBuilder();
        int start=0;
        while(refs.find()){
            text.append(raw,start,refs.start());
            String ref=refs.group(1);
            switch(ref){
                case "amp": text.append('&'); break;
                case "quot": text.append('"'); break;
                case "apos": text.append('\''); break;
                case "lt": text.append('<'); break;
                case "gt": text.append('>'); break;
                case "nbsp": text.append(' '); break;
                default:
                    boolean hex=ref.charAt(1)=='x'||ref.charAt(1)=='X';
                    int cp=Integer.parseInt(ref.substring(hex?2:1),hex?16:10);
                    if(!Character.isValidCodePoint(cp)||(cp>=0xd800&&cp<=0xdfff))throw new IOException();
                    text.appendCodePoint(cp);
            }
            start=refs.end();
        }
        return text.append(raw,start,raw.length()).toString();
    }

    private void readNetscape(String text) throws IOException {
        BufferedReader lines=new BufferedReader(new StringReader(text));
        String first=lines.readLine();
        if(first==null||!HEADER.matcher(first.trim()).matches())throw new IOException();
        int depth=0;
        boolean comment=false,closed=false;
        for(String line;(line=lines.readLine())!=null;){
            line=line.trim();
            if(line.isEmpty())continue;
            if(closed)throw new IOException();
            if(comment||line.startsWith("<!--")){
                if(!comment)line=line.substring(4);
                int end=line.indexOf("-->");
                if(end>=0&&end!=line.length()-3)throw new IOException();
                comment=end<0;
                continue;
            }
            if(OPEN.matcher(line).matches()){
                if(++depth>32)throw new IOException();
            }else if(CLOSE.matcher(line).matches()){
                if(--depth<0)throw new IOException();
                closed=depth==0;
            }else if(depth==0){
                if(!INFO.matcher(line).matches())throw new IOException();
            }else if(!FOLDER.matcher(line).matches()){
                Matcher link=LINK.matcher(line);
                if(!link.matches())throw new IOException();
                String title=decode(link.group(4));
                addLink(decode(link.group(2)),title.isEmpty()?null:title);
            }
        }
        if(comment||!closed||links.isEmpty())throw new IOException();
    }

    private void addLink(String url,String title) throws IOException {
        if(links.size()+duplicates>=MAX_LINKS||url==null)throw new IOException();
        String canonical=key(checked(url,2048));
        if(canonical==null)throw new IOException();
        String label=title==null?URI.create(canonical).getHost():checked(title,160);
        if(links.putIfAbsent(canonical,label)!=null)duplicates++;
    }

    private void readLinks(JsonReader reader) throws IOException {
        reader.beginArray();
        while (reader.hasNext()) {
            reader.beginObject();
            String url=null,title=null;
            while (reader.hasNext()) {
                String field=reader.nextName();
                if (field.equals("url") && url==null) url=string(reader,2048);
                else if (field.equals("title") && title==null) title=string(reader,160);
                else throw new IOException();
            }
            reader.endObject();
            addLink(url,title);
        }
        reader.endArray();
        if (links.isEmpty()) throw new IOException();
    }

    private void readSettings(JsonReader reader) throws IOException {
        reader.beginObject();
        boolean version=false,preferences=false;
        while (reader.hasNext()) {
            String name=reader.nextName();
            if ("version".equals(name) && !version) {
                if (reader.peek()!=JsonToken.NUMBER || !"1".equals(reader.nextString())) throw new IOException();
                version=true;
            } else if ("preferences".equals(name) && !preferences) {
                preferences=true;
                reader.beginObject();
                while (reader.hasNext()) {
                    String k=reader.nextName(),v=string(reader,16);
                    if (!allowed(k,v) || settings.put(k,v)!=null) throw new IOException();
                }
                reader.endObject();
            } else throw new IOException();
        }
        reader.endObject();
        if (!version || settings.isEmpty()) throw new IOException();
    }

    private static boolean allowed(String key,String value) {
        switch (key) {
            case "theme": return value.matches("system|graphite|black|light");
            case "accent": return value.matches("system|neutral|blue|teal|amber");
            case "density": return value.matches("compact|comfortable");
            case "text-scale": return value.matches("90|100|110|125");
            case "home-layout": return value.matches("grid|list");
            case "home-alignment": return value.matches("start|center");
            case "home-bookmark-count": return value.matches("4|8|12");
            default: return false;
        }
    }

    Map<String,String> links(){ return Collections.unmodifiableMap(links); }
    Map<String,String> settings(){ return Collections.unmodifiableMap(settings); }
    int duplicates(){ return duplicates; }
}
