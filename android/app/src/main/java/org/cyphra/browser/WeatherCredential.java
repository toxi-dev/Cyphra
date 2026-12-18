/* This Source Code Form is subject to the Mozilla Public License, v. 2.0. */
package org.cyphra.browser;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.security.KeyStore;
import java.nio.charset.StandardCharsets;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import android.util.Base64;

final class WeatherCredential {
    static final String TOKEN="home.weather.encrypted";
    static boolean configured(BrowserStore store){return !store.stringPref(TOKEN,"").isEmpty();}
    static boolean valid(String text){return text.matches("[A-Za-z0-9]{12,96}");}
    private static SecretKey secret(BrowserStore store,boolean create)throws Exception {
        String alias="cyphra-weather-widget-v1-"+store.mode();
        KeyStore keys=KeyStore.getInstance("AndroidKeyStore");keys.load(null);
        java.security.Key k=keys.getKey(alias,null);
        if(k instanceof SecretKey)return (SecretKey)k;
        if(!create)throw new IllegalStateException("Weather credential unavailable");
        KeyGenerator g=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return g.generateKey();
    }
    static void save(BrowserStore store,String input)throws Exception {
        if(input.isEmpty()){store.setStringPref(TOKEN,"");return;}
        if(!valid(input))throw new IllegalArgumentException("Invalid weather key format");
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,secret(store,true));
        byte[] iv=c.getIV(), result=c.doFinal(input.getBytes(StandardCharsets.UTF_8));
        store.setStringPref(TOKEN,Base64.encodeToString(iv,Base64.NO_WRAP)+"."+Base64.encodeToString(result,Base64.NO_WRAP));
    }
    static String load(BrowserStore store)throws Exception {
        String[] parts=store.stringPref(TOKEN,"").split("\\.");
        if(parts.length!=2)throw new IllegalStateException("Weather credential unavailable");
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE,secret(store,false),new GCMParameterSpec(128,Base64.decode(parts[0],Base64.NO_WRAP)));
        String key=new String(c.doFinal(Base64.decode(parts[1],Base64.NO_WRAP)),StandardCharsets.UTF_8);
        if(!valid(key))throw new IllegalStateException("Weather credential unavailable");
        return key;
    }
}
