package org.cyphra.browser;
import org.junit.Test;
import static org.junit.Assert.*;
public class LocalListSearchTest {
 @Test public void titleAndHostMatch(){assertTrue(LocalListSearch.matches("news example","NEWS today","example.org"));assertTrue(LocalListSearch.matches("cafe","Café pages",""));assertFalse(LocalListSearch.matches("missing","News","example.org"));}
 @Test public void whitespaceAndCase(){assertTrue(LocalListSearch.matches("  NEWS   example  ","News daily","Example.org"));assertTrue(LocalListSearch.matches(" ","",""));assertTrue(LocalListSearch.matches(null,null,null));}
 @Test public void noRegexOrUrlPathMatching(){assertFalse(LocalListSearch.matches(".*","News","example.org"));assertFalse(LocalListSearch.matches("secret-token","public title","example.org"));assertTrue(LocalListSearch.matches("EXAMPLE.ORG","title","example.org"));}
 @Test public void localeIndependent(){java.util.Locale old=java.util.Locale.getDefault();try{java.util.Locale.setDefault(new java.util.Locale("tr","TR"));assertTrue(LocalListSearch.matches("iris","IRIS",""));}finally{java.util.Locale.setDefault(old);}}
}
