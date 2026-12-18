/* This Source Code Form is subject to the Mozilla Public License, v. 2.0. */
package org.cyphra.browser;

import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class HomeOrderTest {
    @Test public void partialSavedOrderKeepsProtectionPositionAndDropsDuplicates(){
        assertEquals(Arrays.asList("bookmarks","shields","shortcuts","weather","headlines"),
            HomeStudio.normalize("bookmarks,obsolete,shields,bookmarks"));
        assertEquals(Arrays.asList("shortcuts","bookmarks","shields","weather","headlines"),
            HomeStudio.normalize(""));
    }
}
