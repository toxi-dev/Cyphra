package org.cyphra.browser;
import org.junit.Test;
import static org.junit.Assert.*;
public class CleanLinkTest {
 @Test public void exactURLPolicy(){
 assertEquals("https://example.org/a?utm_source=x&x=1%2B2&FBCLID=y#part",new CleanLink.Result("cleaned","https://example.org/a?x=1%2B2#part",2),CleanLink.inspect("https://example.org/a?utm_source=x&x=1%2B2&FBCLID=y#part"));
 assertEquals("https://example.org/a?x=&%75tm_medium=a&x=%20&x=+",new CleanLink.Result("cleaned","https://example.org/a?x=&x=%20&x=+",1),CleanLink.inspect("https://example.org/a?x=&%75tm_medium=a&x=%20&x=+"));
 assertEquals("https://example.org/a?utm_source=x#part?gclid=1",new CleanLink.Result("cleaned","https://example.org/a#part?gclid=1",1),CleanLink.inspect("https://example.org/a?utm_source=x#part?gclid=1"));
 assertEquals("https://example.org/?q=utm_source%3Dx&ref=home",new CleanLink.Result("unchanged","https://example.org/?q=utm_source%3Dx&ref=home",0),CleanLink.inspect("https://example.org/?q=utm_source%3Dx&ref=home"));
 assertEquals("https://example.org/?utm_source=x&X-Amz-Signature=abcd",new CleanLink.Result("sensitive",null,0),CleanLink.inspect("https://example.org/?utm_source=x&X-Amz-Signature=abcd"));
 assertEquals("https://example.org/?utm_source=x&access%5ftoken=abcd",new CleanLink.Result("sensitive",null,0),CleanLink.inspect("https://example.org/?utm_source=x&access%5ftoken=abcd"));
 assertEquals("https://example.org/?utm_source=x;id=4",new CleanLink.Result("unsupported",null,0),CleanLink.inspect("https://example.org/?utm_source=x;id=4"));
 assertEquals("https://u@example.org/?gclid=x",new CleanLink.Result("unsupported",null,0),CleanLink.inspect("https://u@example.org/?gclid=x"));
 assertEquals("https://example.org/?%UTM_source=a",new CleanLink.Result("unsupported",null,0),CleanLink.inspect("https://example.org/?%UTM_source=a"));
 assertEquals("https://example.org/#path?fbclid=x",new CleanLink.Result("unchanged","https://example.org/#path?fbclid=x",0),CleanLink.inspect("https://example.org/#path?fbclid=x"));
 assertEquals("file:///etc/passwd",new CleanLink.Result("unsupported",null,0),CleanLink.inspect("file:///etc/passwd"));
 assertEquals("https://example.org/?utm_source=a&&foo=bar&",new CleanLink.Result("cleaned","https://example.org/?&foo=bar&",1),CleanLink.inspect("https://example.org/?utm_source=a&&foo=bar&"));
 assertEquals("http://127.0.0.1:8080/a?gclid=x&item=12",new CleanLink.Result("cleaned","http://127.0.0.1:8080/a?item=12",1),CleanLink.inspect("http://127.0.0.1:8080/a?gclid=x&item=12"));
 assertEquals("https://xn--caf-dma.example/?utm_id=x",new CleanLink.Result("cleaned","https://xn--caf-dma.example/",1),CleanLink.inspect("https://xn--caf-dma.example/?utm_id=x"));
 assertEquals("https://[::1]:8080/a?gclid=x",new CleanLink.Result("cleaned","https://[::1]:8080/a",1),CleanLink.inspect("https://[::1]:8080/a?gclid=x"));
 assertEquals("https://example.org/?session=secret",new CleanLink.Result("sensitive",null,0),CleanLink.inspect("https://example.org/?session=secret"));
 assertEquals("https://example.org/?utm_source=abc&unknown_campaign=x",new CleanLink.Result("cleaned","https://example.org/?unknown_campaign=x",1),CleanLink.inspect("https://example.org/?utm_source=abc&unknown_campaign=x"));
 }
}
