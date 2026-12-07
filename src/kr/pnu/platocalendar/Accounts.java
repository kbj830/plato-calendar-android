package kr.pnu.platocalendar;

import android.content.*;
import android.security.keystore.*;
import android.util.Base64;
import org.json.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import java.security.KeyStore;

final class Accounts {
    private static final String KEY="plato-calendar-accounts-v2";
    private final SharedPreferences data;
    Accounts(Context c){data=c.getSharedPreferences("account_vault",0);}
    private SecretKey key() throws Exception {
        KeyStore store=KeyStore.getInstance("AndroidKeyStore"); store.load(null);
        if(store.containsAlias(KEY))return (SecretKey)store.getKey(KEY,null);
        KeyGenerator gen=KeyGenerator.getInstance("AES","AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(KEY,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return gen.generateKey();
    }
    boolean contains(String site){return data.contains(site);}
    JSONObject read(String site)throws Exception {
        String value=data.getString(site,null);
        if(value==null)return new JSONObject();
        String[] parts=value.split(":");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.decode(parts[0],0)));
        cipher.updateAAD(site.getBytes("UTF-8"));
        return new JSONObject(new String(cipher.doFinal(Base64.decode(parts[1],0)),"UTF-8"));
    }
    void save(String site,String id,String password)throws Exception {
        if(id.isEmpty()){data.edit().remove(site).apply();return;}
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key());cipher.updateAAD(site.getBytes("UTF-8"));
        byte[] bytes=new JSONObject().put("id",id).put("pw",password).toString().getBytes("UTF-8");
        String encrypted=Base64.encodeToString(cipher.getIV(),2)+":"+Base64.encodeToString(cipher.doFinal(bytes),2);
        data.edit().putString(site,encrypted).apply();
    }
}
