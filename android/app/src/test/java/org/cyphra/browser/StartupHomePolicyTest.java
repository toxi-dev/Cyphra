/* This Source Code Form is subject to the Mozilla Public License, v. 2.0. */
package org.cyphra.browser;
import static org.junit.Assert.*;
import org.junit.Test;

public final class StartupHomePolicyTest {
    @Test public void reusesOnlyTheOrdinaryColdPlaceholder() {
        for(int mask=0;mask<32;mask++) {
            assertEquals("case "+mask, mask==15, StartupHomePolicy.reuse(
                (mask&1)!=0,(mask&2)!=0,(mask&4)!=0,(mask&8)!=0,(mask&16)!=0));
        }
    }
}
