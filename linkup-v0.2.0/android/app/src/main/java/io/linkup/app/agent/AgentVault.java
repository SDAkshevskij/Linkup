package io.linkup.app.agent;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;

import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class AgentVault {
    private static final String ALIAS = "io.linkup.app.chatgpt.v1";
    private static final byte[] AAD = ALIAS.getBytes(StandardCharsets.UTF_8);
    private final AtomicFile file;

    AgentVault(Context app) {
        this(new File(app.getNoBackupFilesDir(),"chatgpt-accounts-v1"));
    }

    AgentVault(File path) {
        file = new AtomicFile(path);
    }

    private SecretKey key(boolean allowCreate) throws Exception {
        KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        var existing = keys.getKey(ALIAS,null);
        if (existing instanceof SecretKey secret) return secret;
        if (!allowCreate || existing != null) throw new IllegalStateException("ChatGPT credential key unavailable");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return generator.generateKey();
    }

    JSONObject read() throws Exception {
        byte[] data;
        try { data = file.readFully(); }
        catch (FileNotFoundException missing) { return new JSONObject(); }
        if (data.length < 29 || data.length > 1024*1024 || data[0] != 1) {
            throw new IllegalStateException("Invalid protected credential record");
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key(false), new GCMParameterSpec(128,Arrays.copyOfRange(data,1,13)));
        cipher.updateAAD(AAD);
        return new JSONObject(new String(cipher.doFinal(data,13,data.length-13),StandardCharsets.UTF_8));
    }

    void write(JSONObject document) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key(true));
        cipher.updateAAD(AAD);
        byte[] sealed = cipher.doFinal(document.toString().getBytes(StandardCharsets.UTF_8));
        if (cipher.getIV().length != 12 || sealed.length > 1024*1024-13) {
            throw new IllegalStateException("Invalid protected credential size");
        }
        FileOutputStream out = file.startWrite();
        try {
            out.write(1);
            out.write(cipher.getIV());
            out.write(sealed);
            out.getFD().sync();
            file.finishWrite(out);
        } catch (Exception failure) {
            file.failWrite(out);
            throw failure;
        }
    }
}
