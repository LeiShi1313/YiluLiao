package dev.roadvoice.yiluliao;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Personal installation only. No app-wide credential or configurable recipient. */
final class ApiAccess {
    private static final String STORE="AndroidKeyStore", ALIAS="yiluliao.personal.v1";
    private static final String CIPHER="AES/GCM/NoPadding";
    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("api_private", Context.MODE_PRIVATE);
    }
    static boolean configured(Context c) { return prefs(c).contains("encrypted"); }

    static boolean valid(String s) {
        return s != null && s.length() >= 16 && s.length() <= 8192 &&
                s.startsWith("sk-") && !s.startsWith("sk-admin-") &&
                s.matches("[!-~]+");
    }
    private static KeyStore store() throws Exception {
        KeyStore ks=KeyStore.getInstance(STORE);
        ks.load(null);
        return ks;
    }
    private static SecretKey key(boolean create) throws Exception {
        SecretKey key=(SecretKey)store().getKey(ALIAS,null);
        if (key != null || !create) return key;
        KeyGenerator g=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,STORE);
        g.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return g.generateKey();
    }
    static synchronized void save(Context c, String token) throws Exception {
        if (!valid(token)) throw new IllegalArgumentException();
        Cipher cipher=Cipher.getInstance(CIPHER);
        cipher.init(Cipher.ENCRYPT_MODE,key(true));
        byte[] plain=token.getBytes(StandardCharsets.UTF_8);
        try {
            String data=Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP)+"."+
                    Base64.encodeToString(cipher.doFinal(plain),Base64.NO_WRAP);
            if (!prefs(c).edit().putString("encrypted",data).commit()) throw new IOException();
        } finally { Arrays.fill(plain,(byte)0); }
    }
    static synchronized String bearer(Context c) throws Exception {
        String data=prefs(c).getString("encrypted","");
        int sep=data.indexOf('.');
        if (sep<1) throw new IOException();
        byte[] iv=Base64.decode(data.substring(0,sep),Base64.NO_WRAP);
        Cipher cipher=Cipher.getInstance(CIPHER);
        cipher.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(128,iv));
        byte[] plain=cipher.doFinal(Base64.decode(data.substring(sep+1),Base64.NO_WRAP));
        try { return new String(plain,StandardCharsets.UTF_8); }
        finally { Arrays.fill(plain,(byte)0); }
    }
    static synchronized void remove(Context c) throws Exception {
        store().deleteEntry(ALIAS);
        if (!prefs(c).edit().clear().commit()) throw new IOException();
    }
}
