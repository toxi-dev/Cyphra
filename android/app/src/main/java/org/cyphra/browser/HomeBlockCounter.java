/* This Source Code Form is subject to the Mozilla Public License, v. 2.0. */
package org.cyphra.browser;
import java.util.LinkedHashMap;

/** Per-session high-water marks; no URL or history is persisted. */
final class HomeBlockCounter {
    private final LinkedHashMap<String,Integer> documents=new LinkedHashMap<>();
    int accept(String document,int total){
        if(document==null||!document.matches("[a-f0-9]{32}")||total<0||total>1000000)return 0;
        Integer last=documents.get(document);
        // A live page can re-bind after a restore. Keep recent high-water marks.
        if(last==null&&documents.size()>=1024)documents.remove(documents.keySet().iterator().next());
        int previous=last==null?0:last;
        if(total<=previous)return 0;
        documents.put(document,total);
        return total-previous;
    }
}
