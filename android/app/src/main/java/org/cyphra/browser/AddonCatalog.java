// MPL-2.0
package org.cyphra.browser;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.security.MessageDigest;
import java.net.URI;
import java.net.URLEncoder;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;
import org.mozilla.geckoview.WebExtension;

/** No browsing context or user-supplied URLs enter the catalog. */
enum AddonCatalog {
    DARK("Dark Reader","addon@darkreader.org",
        "Darkens bright pages. Can read and change data on all websites."),
    CLEAN("ClearURLs","{74145f27-f039-47ce-a470-a662b129930a}",
        "Removes tracking parameters. Can access all sites and browsing activity, download files and read or change download history."),
    VIDEO("SponsorBlock","sponsorBlocker@ajay.app",
        "Skips sponsored segments on YouTube. Accesses YouTube pages and contacts the third-party SponsorBlock service to look up videos.");

    final String name,id,detail;
    AddonCatalog(String name,String id,String detail){
        this.name=name;this.id=id;this.detail=detail;
    }
    static boolean trusted(URI uri){
        return "https".equals(uri.getScheme())&&"addons.mozilla.org".equals(uri.getRawAuthority())
            &&uri.getRawQuery()==null&&uri.getRawFragment()==null
            &&uri.getRawPath().matches("/firefox/downloads/file/[0-9]+/[A-Za-z0-9_.+-]+[.]xpi");
    }
    static final class Release {
        final AddonCatalog entry;
        final String version,url;
        final long size;
        final String hash;
        private Release(AddonCatalog entry,String version,String url,long size,String hash){
            this.size=size;this.hash=hash;
            this.entry=entry;this.version=version;this.url=url;
        }
        boolean matches(WebExtension item){
            return item!=null&&entry.id.equals(item.id)&&item.metaData!=null
                &&version.equals(item.metaData.version)
                &&item.metaData.signedState>0
                &&(item.metaData.signedState==WebExtension.SignedStateFlags.SIGNED
                ||item.metaData.signedState==WebExtension.SignedStateFlags.PRIVILEGED);
        }
    }
    Release parse(JSONObject addon)throws Exception{
        JSONObject current=addon.getJSONObject("current_version");
        JSONObject file=current.getJSONObject("file");
        String url=file.getString("url"),version=current.getString("version");
        if(!id.equals(addon.getString("guid"))||!"extension".equals(addon.getString("type"))
            ||current.getJSONObject("compatibility").optJSONObject("android")==null
            ||!"public".equals(file.getString("status"))||!trusted(new URI(url))
            ||!version.matches("[0-9][A-Za-z0-9.+_-]{0,79}"))throw new IllegalArgumentException();
        Object count=file.get("size");
        if(!(count instanceof Integer||count instanceof Long))throw new IllegalArgumentException();
        long size=((Number)count).longValue();
        String hash=file.getString("hash");
        if(size<=0||size>MAX_XPI||!hash.matches("sha256:[0-9a-f]{64}"))throw new IllegalArgumentException();
        return new Release(this,version,url,size,hash);
    }
    static final long MAX_XPI=32L*1024*1024;

    // One deadline covers both responses. Cancellation also crosses the UI/worker boundary.
    static final class Transfer {
        private final long deadline=System.nanoTime()+60_000_000_000L;
        private volatile boolean stopped;
        private File partial,verified;

        boolean active(){
            return !stopped&&!Thread.currentThread().isInterrupted()&&System.nanoTime()-deadline<0;
        }
        void check()throws InterruptedIOException{
            if(!active())throw new InterruptedIOException();
        }
        synchronized void discard(){
            stopped=true;
            if(partial!=null)partial.delete();
            if(verified!=null){
                verified.delete();
                verified=null;
            }
        }
        private synchronized void publish(File file)throws IOException{
            check();
            if(verified!=null)throw new IOException();
            partial=null;
            verified=file;
        }
        void download(Release release,File cache)throws Exception{
            check();
            URI uri=new URI(release.url);
            if(!trusted(uri)||cache==null)throw new IOException();
            HttpsURLConnection http=connection(uri);
            http.setRequestProperty("Accept-Encoding","identity");
            try{
                if(http.getResponseCode()!=200)throw new IOException();
                long length=http.getContentLengthLong();
                if(length!=-1&&length!=release.size)throw new IOException();
                check();
                try(InputStream input=http.getInputStream()){
                    stage(release,cache,input);
                }
            }finally{http.disconnect();}
        }
        void stage(Release release,File cache,InputStream input)throws Exception{
            check();
            if(cache==null)throw new IOException();
            File file=File.createTempFile("cyphra-addon-",".xpi",cache);
            boolean retained=false;
            try{
                try(OutputStream output=new FileOutputStream(file)){
                    // Open before registering so cancellation cannot unlink then recreate it.
                    synchronized(this){
                        check();
                        partial=file;
                    }
                    verify(input,output,release);
                }
                publish(file);
                retained=true;
            }finally{
                if(!retained){
                    synchronized(this){partial=null;}
                    file.delete();
                }
            }
        }
        synchronized String localUri()throws IOException{
            check();
            if(verified==null||!verified.isFile())throw new IOException();
            return verified.toURI().toASCIIString();
        }
        void verify(InputStream input,OutputStream output,Release release)throws Exception{
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            byte[] buffer=new byte[32768];
            long remaining=release.size;
            while(remaining>0){
                check();
                int n=input.read(buffer,0,(int)Math.min(remaining,buffer.length));
                check();
                if(n<=0)throw new IOException();
                output.write(buffer,0,n);
                digest.update(buffer,0,n);
                remaining-=n;
            }
            check();
            if(input.read()!=-1)throw new IOException();
            check();
            byte[] expected=new byte[32];
            for(int i=0;i<expected.length;i++)
                expected[i]=(byte)Integer.parseInt(release.hash.substring(7+2*i,9+2*i),16);
            if(!MessageDigest.isEqual(expected,digest.digest()))throw new IOException();
        }
    }

    private static HttpsURLConnection connection(URI uri)throws Exception{
        HttpsURLConnection http=(HttpsURLConnection)uri.toURL().openConnection();
        http.setInstanceFollowRedirects(false);
        http.setUseCaches(false);
        http.setConnectTimeout(8000);http.setReadTimeout(10000);
        return http;
    }
    Release lookup(Transfer transfer)throws Exception{
        transfer.check();
        URI api=new URI("https://addons.mozilla.org/api/v5/addons/addon/"+URLEncoder.encode(id,"UTF-8")+"/");
        HttpsURLConnection http=connection(api);
        http.setRequestProperty("Accept","application/json");
        try{
            if(http.getResponseCode()!=200)throw new IllegalStateException();
            try(InputStream input=http.getInputStream()){
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                byte[] buffer=new byte[8192];
                while(true){
                    transfer.check();
                    int n=input.read(buffer);
                    if(n==-1)break;
                    if(bytes.size()+n>524288)throw new IllegalArgumentException();
                    bytes.write(buffer,0,n);
                }
                transfer.check();
                return parse(new JSONObject(bytes.toString("UTF-8")));
            }
        }finally{http.disconnect();}
    }
}
