/* MPL-2.0. Short-lived result for a confirmed, non-private website download. */
package org.cyphra.browser;

/** Retains neither the response nor a link to the page. Never written to disk. */
final class DownloadReceipt {
    static final long KEEP_MS=30L*60L*1000L;
    enum Outcome {
        COMPLETE("Saved to Downloads/Cyphra."),
        CANCELED("Download canceled."),
        FAILED("Download failed. Return to the website and try again.");
        final String message;
        Outcome(String message){this.message=message;}
    }
    final String filename;
    final Outcome outcome;
    private final long finishedAt;

    private DownloadReceipt(String filename,Outcome outcome,long finishedAt){
        this.filename=filename;
        this.outcome=outcome;
        this.finishedAt=finishedAt;
    }

    static DownloadReceipt finish(String filename,boolean success,boolean canceled,long finishedAt){
        if(finishedAt<0)throw new IllegalArgumentException("Expected monotonic clock.");
        return new DownloadReceipt(filename,success?Outcome.COMPLETE:canceled?Outcome.CANCELED:Outcome.FAILED,finishedAt);
    }

    boolean visible(boolean privateTab,long now){
        return !privateTab&&now>=finishedAt&&now-finishedAt<KEEP_MS;
    }
}
