/* MPL-2.0. Deterministic clock tests without Android, network or filesystem. */
package org.cyphra.browser;
public final class TransferRateTest {
    private static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    public static void main(String[] args){
        TransferRate r=new TransferRate();
        check(r.observe(0,0,10000).bytesPerSecond==0,"No invented speed");
        check(r.observe(500,500,10000).bytesPerSecond==0,"At least a second of sampling");
        TransferRate.Snapshot t=r.observe(1000,1000,10000);
        check(t.bytesPerSecond==1000&&t.secondsLeft==9,"Measured speed and ETA");
        check(r.observe(1000,1000,-1).secondsLeft==-1,"Unknown length has no ETA");
        check(r.observe(2000,2000,10000).bytesPerSecond==1000,"Stable rate");
        check(r.observe(1500,1500,10000).bytesPerSecond==1000,"Out of order sample ignored");
        check(r.observe(7000,2000,10000).stalled,"Five seconds without data");
        t=r.observe(8000,3000,10000);
        check(!t.stalled&&t.bytesPerSecond==0&&t.secondsLeft==-1,"Resuming resets stale rate");
        t=r.observe(9000,4000,10000);
        check(t.bytesPerSecond==1000&&t.secondsLeft==6,"Resumed measurement");
        check(r.observe(9000,4000,4000).secondsLeft==-1,"No ETA at end");
        TransferRate huge=new TransferRate();huge.observe(0,0,Long.MAX_VALUE);
        check(huge.observe(1000,Long.MAX_VALUE-1,Long.MAX_VALUE).secondsLeft==1,"Large transfers do not overflow");
        check("1 s".equals(TransferRate.remaining(1))&&"2 min".equals(TransferRate.remaining(61))&&"2 h".equals(TransferRate.remaining(3601))&&"".equals(TransferRate.remaining(-1)),"ETA labels");
        System.out.println("PASS: 12 deterministic transfer timing and formatting assertions");
    }
}
