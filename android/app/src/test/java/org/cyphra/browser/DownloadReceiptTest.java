/* MPL-2.0. Website downloads must not expose private or stale status. */
package org.cyphra.browser;

import org.junit.Test;
import static org.junit.Assert.*;

public final class DownloadReceiptTest {
    @Test public void outcomesAreDistinct(){
        assertEquals(DownloadReceipt.Outcome.COMPLETE,DownloadReceipt.finish("done.txt",true,false,10).outcome);
        assertEquals(DownloadReceipt.Outcome.CANCELED,DownloadReceipt.finish("canceled.txt",false,true,10).outcome);
        assertEquals(DownloadReceipt.Outcome.FAILED,DownloadReceipt.finish("failed.txt",false,false,10).outcome);
    }
    @Test public void ordinaryResultExpiresAndNeverAppearsInPrivateBrowsing(){
        DownloadReceipt receipt=DownloadReceipt.finish("sample.txt",true,false,3800);
        assertEquals("sample.txt",receipt.filename);
        assertFalse(receipt.visible(false,3799));
        assertTrue(receipt.visible(false,3800));
        assertTrue(receipt.visible(false,3800+DownloadReceipt.KEEP_MS-1));
        assertFalse(receipt.visible(false,3800+DownloadReceipt.KEEP_MS));
        assertFalse(receipt.visible(true,3800));
        assertFalse(receipt.visible(true,3800+DownloadReceipt.KEEP_MS-1));
    }
}
