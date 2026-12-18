/* This Source Code Form is subject to the Mozilla Public License, v. 2.0. */
package org.cyphra.browser;
import org.junit.Test;
import static org.junit.Assert.*;
public class HomeBlockCounterTest {
    private static final String A="0123456789abcdef0123456789abcdef", B="11111111111111111111111111111111";
    @Test public void actualCountsUseDocumentHighWaterMarks() {
        HomeBlockCounter a=new HomeBlockCounter();
        assertEquals(0,a.accept(A,0));
        assertEquals(2,a.accept(A,2));
        assertEquals(0,a.accept(A,2));
        assertEquals(0,a.accept(A,1));
        assertEquals(1,a.accept(B,1));
        assertEquals(1,a.accept(A,3));
        assertEquals(0,a.accept(B,1));
        assertEquals(0,a.accept("not-a-document",7));
        assertEquals(0,a.accept(A,-2));
    }
}
