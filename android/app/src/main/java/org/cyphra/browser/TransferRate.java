/* MPL-2.0. Ephemeral transfer timing; bytes and monotonic time only. */
package org.cyphra.browser;
final class TransferRate {
    static final long SAMPLE_MS=1000, STALL_MS=5000;
    private long sampleAt=-1, sampleBytes, observedBytes, lastDataAt;
    private double rate;
    static final class Snapshot {
        final long bytesPerSecond, secondsLeft;
        final boolean stalled;
        Snapshot(long bytesPerSecond,long secondsLeft,boolean stalled){
            this.bytesPerSecond=bytesPerSecond;this.secondsLeft=secondsLeft;this.stalled=stalled;
        }
    }
    synchronized Snapshot observe(long now,long copied,long total){
        if(now<0||copied<0)return new Snapshot(0,-1,false);
        if(sampleAt<0){sampleAt=lastDataAt=now;sampleBytes=observedBytes=copied;}
        // UI and transfer callbacks can arrive out of clock order. Never rewind.
        if(now<sampleAt||copied<observedBytes)return estimate(now,total);
        if(copied>observedBytes){
            if(now-lastDataAt>=STALL_MS){rate=0;sampleAt=now;sampleBytes=copied;}
            lastDataAt=now;observedBytes=copied;
        }
        long elapsed=now-sampleAt;
        if(elapsed>=SAMPLE_MS){
            double instant=(copied-sampleBytes)*1000.0/elapsed;
            rate=instant<=0?0:rate<=0?instant:rate*.65+instant*.35;
            sampleAt=now;sampleBytes=copied;
        }
        return estimate(now,total);
    }
    private Snapshot estimate(long now,long total){
        boolean stalled=now>=lastDataAt&&now-lastDataAt>=STALL_MS;
        long speed=stalled?0:(long)Math.max(0,rate);
        long seconds=-1;
        if(speed>0&&total>observedBytes){
            double eta=Math.ceil((total-observedBytes)/(double)speed);
            if(eta<=24*60*60)seconds=(long)eta;
        }
        return new Snapshot(speed,seconds,stalled);
    }
    static String remaining(long seconds){
        if(seconds<0)return "";
        if(seconds<60)return seconds+" s";
        if(seconds<3600)return ((seconds+59)/60)+" min";
        return ((seconds+3599)/3600)+" h";
    }
}
