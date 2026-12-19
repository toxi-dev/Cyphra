/* MPL-2.0 */
package org.cyphra.browser;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
public class HomeColorTest {
    @Test public void acceptsOnlyOpaqueRgbHex(){
        assertEquals("#A1BC03",HomeStyle.normalizeColor(" #a1bc03 "));
        assertEquals("#000000",HomeStyle.normalizeColor("000000"));
        assertEquals("",HomeStyle.normalizeColor("#AA001122"));
        assertEquals("",HomeStyle.normalizeColor("#123"));
        assertEquals("",HomeStyle.normalizeColor("url(https://example.test/)"));
    }
}
