package org.cyphra.browser;
import java.text.Normalizer;
import java.util.Locale;
final class LocalListSearch {
    private LocalListSearch() {}
    static String normalized(String text) {
        if(text==null)return "";
        String low=Normalizer.normalize(text,Normalizer.Form.NFKD).toLowerCase(Locale.ROOT);
        StringBuilder out=new StringBuilder(low.length());
        for(int i=0;i<low.length();i++){
            char ch=low.charAt(i);
            int kind=Character.getType(ch);
            if(kind==Character.NON_SPACING_MARK||kind==Character.COMBINING_SPACING_MARK||kind==Character.ENCLOSING_MARK)continue;
            out.append(Character.isWhitespace(ch)||Character.isSpaceChar(ch)?' ':ch);
        }
        return out.toString().trim();
    }
    static boolean matches(String query,String title,String host) {
        String q=normalized(query);
        if(q.isEmpty())return true;
        return matchesWords(q.split(" +"),normalized(title),normalized(host));
    }
    static boolean matchesWords(String[] words,String t,String h) {
        for(String word:words){
            if(!t.contains(word)&&!h.contains(word))return false;
        }
        return true;
    }
}
