/* MPL-2.0. Android package namespace and release-channel rules. */
package org.cyphra.browser;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
final class AndroidReleaseChannel {
    static final String VERSION = "(0|[1-9][0-9]{0,3})\\.(0|[1-9][0-9]{0,3})\\.(0|[1-9][0-9]{0,3})";
    private static final Pattern TAG = Pattern.compile("android-v(" + VERSION + ")-build([1-9][0-9]{0,9})");
    static final long MAX_CODE=2100000000L;
    static String packageName(String edition, boolean compatibility) {
        if (!"home".equals(edition) && !"public".equals(edition) && !"team".equals(edition)) throw new IllegalArgumentException("Invalid Android edition.");
        return "org.cyphra.browser." + edition + (compatibility ? ".preview074" : "");
    }
    static boolean compatibleInstalled(String edition,String installed) {
        return packageName(edition,true).equals(installed);
    }
    static final class Release {
        final String version;
        final long code;
        Release(String version,long code){this.version=version;this.code=code;}
        String fileName(String prefix){return prefix+"-"+version+"-"+code+".apk";}
    }
    static Release parse(String tag,boolean draft,boolean prerelease) {
        if (tag==null || draft || !prerelease) return null;
        Matcher m=TAG.matcher(tag);
        if (!m.matches()) return null;
        long code=Long.parseLong(m.group(5));
        return code<=MAX_CODE ? new Release(m.group(1),code) : null;
    }
    static int compare(String a,String b) {
        if (!Pattern.matches(VERSION,a) || !Pattern.matches(VERSION,b)) throw new IllegalArgumentException("Invalid Android release version.");
        String[] x=a.split("\\."),y=b.split("\\.");
        for(int i=0;i<3;i++){int c=Integer.compare(Integer.parseInt(x[i]),Integer.parseInt(y[i]));if(c!=0)return c;}
        return 0;
    }
    static boolean newer(Release offer,String installedVersion,long installedCode){
        return offer!=null && compare(offer.version,installedVersion)>0 && offer.code>installedCode;
    }
    private AndroidReleaseChannel(){}
}
