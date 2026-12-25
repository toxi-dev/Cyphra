/* MPL-2.0. User-initiated URL cleaning; no networking or navigation changes. */
package org.cyphra.browser;
import java.net.URI;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
final class CleanLink {
    private static final Set<String> NAMES=java.util.Collections.unmodifiableSet(new java.util.HashSet<>(java.util.Arrays.asList("utm_source","utm_medium","utm_campaign","utm_term","utm_content","utm_id","utm_source_platform","utm_creative_format","utm_marketing_tactic","gclid","dclid","gbraid","wbraid","fbclid","msclkid","ttclid","twclid","li_fat_id","mc_cid","mc_eid","igshid","yclid","srsltid","_hsenc","_hsmi")));
    private static final Pattern GUARD=Pattern.compile("^(?:sig(?:nature)?|token|access[_-]?token|id[_-]?token|auth(?:orization)?|key|api[_-]?key|secret|password|expires?|policy|hash|hmac|nonce|code|session(?:id)?|state|oauth.*|x-amz-.*|x-goog-.*|samlrequest|samlresponse|relaystate|credential|signed(?:url)?|security-token)$",Pattern.CASE_INSENSITIVE);
    private static final Pattern VALID=Pattern.compile("^[A-Za-z0-9._~:/?#\\[\\]@!$&'()*+,;=%-]+$");
    private static final Pattern PERCENT=Pattern.compile("%(?![0-9a-fA-F]{2})");
    static final class Result {
        private final String status,url;
        private final int removed;
        Result(String status,String url,int removed){this.status=status;this.url=url;this.removed=removed;}
        String status(){return status;}
        String url(){return url;}
        int removed(){return removed;}
        @Override public boolean equals(Object other){
            if(!(other instanceof Result))return false;
            Result r=(Result)other;
            return status.equals(r.status)&&java.util.Objects.equals(url,r.url)&&removed==r.removed;
        }
        @Override public int hashCode(){return java.util.Objects.hash(status,url,removed);}
    }
    static Result inspect(String raw) {
        Result unsupported=new Result("unsupported",null,0);
        if(raw==null||raw.length()>16384||!VALID.matcher(raw).matches()||PERCENT.matcher(raw).find())return unsupported;
        try{
            URI u=new URI(raw);
            if(u.getScheme()==null||!(u.getScheme().equalsIgnoreCase("http")||u.getScheme().equalsIgnoreCase("https"))||u.getHost()==null||u.getRawAuthority()==null||u.getRawAuthority().contains("@")||u.getPort()>65535)return unsupported;
        }catch(Exception e){return unsupported;}
        int hash=raw.indexOf('#'),end=hash<0?raw.length():hash,q=raw.indexOf('?');
        Result same=new Result("unchanged",raw,0);
        if(q<0||q>=end)return same;
        String[] parts=raw.substring(q+1,end).split("&",-1);
        for(String p:parts)if(p.contains(";"))return unsupported;
        ArrayList<String> kept=new ArrayList<>();
        int removed=0;
        for(String p:parts){
            String key=p.split("=",2)[0];
            StringBuilder ascii=new StringBuilder(key.length());
            for(int i=0;i<key.length();i++){
                char c=key.charAt(i);
                if(c=='%'){ascii.append((char)Integer.parseInt(key.substring(i+1,i+3),16));i+=2;}
                else ascii.append(c);
            }
            key=ascii.toString().toLowerCase(Locale.ROOT);
            if(GUARD.matcher(key).matches())return new Result("sensitive",null,0);
            if(NAMES.contains(key))removed++;else kept.add(p);
        }
        if(removed==0)return same;
        return new Result("cleaned",raw.substring(0,q)+(kept.isEmpty()?"":"?"+String.join("&",kept))+raw.substring(end),removed);
    }
}
