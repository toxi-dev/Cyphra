/* This Source Code Form is subject to the Mozilla Public License, v. 2.0. */
package org.cyphra.browser;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.text.format.Formatter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Owns the exact Gecko response, without repeating a request or exporting its cookies. */
public abstract class WebsiteDownloads extends Service {
    public static final class Personal extends WebsiteDownloads { @Override boolean work() { return false; } }
    public static final class Work extends WebsiteDownloads { @Override boolean work() { return true; } }
    private static final String CHANNEL = "cyphra-website-downloads";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Job active; // one confirmed stream per profile process
    private static DownloadReceipt recent; // never persisted or populated by private tabs
    private Job running;
    abstract boolean work();

    static final class Job {
        final DownloadPolicy.Metadata metadata;
        final InputStream source;
        final Object renderer;
        final boolean privateTab;
        final long total;
        final Runnable finished;
        final TransferRate rate=new TransferRate();
        volatile long copied;
        volatile boolean canceled;
        volatile boolean stopped;
        volatile boolean success;
        volatile boolean failure;
        Job(DownloadPolicy.Metadata metadata, InputStream source, Object renderer, boolean privateTab, long total, Runnable finished) {
            this.metadata=metadata;this.source=source;this.renderer=renderer;this.privateTab=privateTab;this.total=total;this.finished=finished;
            rate.observe(SystemClock.elapsedRealtime(),0,total);
        }
        void cancel() {
            synchronized(this) {
                if(stopped||canceled||success)return;
                canceled=true;
            }
            // Gecko streams may wait for a network read; never close one on the UI thread.
            new Thread(()->close(source),"cyphra-download-cancel").start();
        }
    }

    static Job start(Context context, boolean work, DownloadPolicy.Metadata metadata, InputStream source,
                     Object renderer, boolean privateTab, long total, Runnable finished) {
        if(active!=null)return null;
        Job job=new Job(metadata,source,renderer,privateTab,total,finished);
        active=job;
        try {
            context.startForegroundService(new Intent(context,work?Work.class:Personal.class));
            if(!privateTab)recent=null;
            return job;
        } catch(RuntimeException denied) {
            active=null;
            return null;
        }
    }
    static Job visible(boolean privateTab) { return active!=null&&active.privateTab==privateTab?active:null; }
    static DownloadReceipt recent(boolean privateTab) {
        return recent!=null&&recent.visible(privateTab,SystemClock.elapsedRealtime())?recent:null;
    }
    static boolean active() { return active!=null; }
    static boolean owns(Object renderer) { return active!=null&&active.renderer==renderer; }
    static void close(InputStream stream) { try{stream.close();}catch(IOException ignored){} }
    static void discard(InputStream stream,Runnable after) {
        new Thread(()->{
            close(stream);
            if(after!=null)MAIN.post(after);
        },"cyphra-download-discard").start();
    }

    @Override public android.os.IBinder onBind(Intent intent) { return null; }
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        if(running!=null)return START_NOT_STICKY;
        Job job=active;
        if(job==null){stopSelf(startId);return START_NOT_STICKY;}
        NotificationManager notices=getSystemService(NotificationManager.class);
        NotificationChannel channel=new NotificationChannel(CHANNEL,"Website downloads",NotificationManager.IMPORTANCE_LOW);
        channel.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
        notices.createNotificationChannel(channel);
        int noticeId=work()?15202:15201;
        try {
            startForeground(noticeId,notice(job),ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } catch(RuntimeException denied) {
            job.failure=true;
            complete(job);
            stopSelf(startId);
            new Thread(()->close(job.source),"cyphra-download-refused").start();
            return START_NOT_STICKY;
        }
        running=job;
        new Thread(()->copy(job,notices,noticeId,startId),"cyphra-website-download").start();
        return START_NOT_STICKY;
    }
    private Notification notice(Job job) {
        // Never put profile names, URLs, filenames or private browsing data on the system shade.
        String status=job.privateTab?"Download in progress":sizes(this,job);
        boolean unknown=job.privateTab||job.total<=0;
        return new Notification.Builder(this,CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Cyphra download").setContentText(status)
            .setVisibility(Notification.VISIBILITY_SECRET).setOnlyAlertOnce(true).setOngoing(true)
            .setProgress(100,job.privateTab?0:DownloadPolicy.percent(job.copied,job.total),unknown).build();
    }
    static String sizes(Context context,Job job) {
        String copied=Formatter.formatShortFileSize(context,job.copied);
        return job.total<0?copied+" downloaded":copied+" of "+Formatter.formatShortFileSize(context,job.total);
    }
    static String transferDetail(Context context,Job job) {
        TransferRate.Snapshot timing=job.rate.observe(SystemClock.elapsedRealtime(),job.copied,job.total);
        if(timing.stalled)return " · Waiting for data";
        if(timing.bytesPerSecond<=0)return "";
        String speed=Formatter.formatShortFileSize(context,timing.bytesPerSecond)+"/s";
        String eta=TransferRate.remaining(timing.secondsLeft);
        return " · "+speed+(eta.isEmpty()?"":" · About "+eta+" left");
    }
    private void copy(Job job,NotificationManager notices,int noticeId,int startId) {
        ContentResolver resolver=getContentResolver();
        Uri pending=null;
        PowerManager.WakeLock transferLock=null;
        try(InputStream in=job.source){
            if(job.canceled)return;
            // Keep the CPU available while the display is off, only for this
            // confirmed transfer. Android still controls the foreground-service timeout.
            try {
                transferLock=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                    getPackageName()+":website-download");
                transferLock.acquire(6L*60*60*1000);
            } catch(RuntimeException ignored) {}
            ContentValues values=new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME,job.metadata.filename);
            values.put(MediaStore.Downloads.MIME_TYPE,job.metadata.mimeType);
            values.put(MediaStore.Downloads.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/Cyphra");
            values.put(MediaStore.Downloads.IS_PENDING,1);
            pending=resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
            if(pending==null)throw new IOException("Could not create download.");
            try(OutputStream out=resolver.openOutputStream(pending)){
                if(out==null)throw new IOException("Could not write download.");
                byte[] buffer=new byte[32768];long last=0;
                while(!job.canceled){
                    int bytes=in.read(buffer);if(bytes==-1)break;
                    long next=job.copied+bytes;
                    if(next<job.copied||(job.total>=0&&next>job.total))throw new IOException("Incorrect download length.");
                    out.write(buffer,0,bytes);job.copied=next;
                    long now=SystemClock.elapsedRealtime();
                    if(now-last>=850&&!job.canceled){
                        last=now;
                        job.rate.observe(now,job.copied,job.total);
                        try{notices.notify(noticeId,notice(job));}catch(RuntimeException ignored){}
                    }
                }
            }
            synchronized(job){
                if(job.canceled)return;
                if(job.total>=0&&job.copied!=job.total)throw new IOException("The download ended early.");
                ContentValues finished=new ContentValues();finished.put(MediaStore.Downloads.IS_PENDING,0);
                if(resolver.update(pending,finished,null,null)!=1)throw new IOException("Could not finish download.");
                job.success=true;
            }
        } catch(IOException|RuntimeException failure){
            if(!job.success&&!job.canceled)job.failure=true;
        } finally {
            if(transferLock!=null&&transferLock.isHeld())transferLock.release();
            if(pending!=null&&!job.success)try{resolver.delete(pending,null,null);}catch(RuntimeException ignored){}
            MAIN.post(()->{
                complete(job);
                if(running==job){running=null;stopForeground(STOP_FOREGROUND_REMOVE);stopSelf(startId);}
            });
        }
    }
    private static void complete(Job job) {
        job.stopped=true;
        if(active==job){
            active=null;
            if(!job.privateTab)recent=DownloadReceipt.finish(job.metadata.filename,job.success,job.canceled,SystemClock.elapsedRealtime());
        }
        job.finished.run();
    }
    @Override public void onTimeout(int startId,int type){
        if(running!=null)running.cancel();
        stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
    }
    @Override public void onDestroy(){
        if(running!=null)running.cancel();
        super.onDestroy();
    }
}
