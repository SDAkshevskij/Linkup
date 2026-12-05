package io.linkup.app.security;

import android.database.sqlite.SQLiteDatabase;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.goterl.lazysodium.SodiumAndroid;
import java.io.File;
import java.util.Collections;
import java.util.Properties;
import java.util.UUID;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class SecureRecordsTest {
    @Test public void opensTheLinuxVectorAndCommitsOnlyOnceAcrossReopen() throws Exception {
        var instrumentation=InstrumentationRegistry.getInstrumentation();
        Properties vector=new Properties();
        try (var input=instrumentation.getContext().getAssets().open("secure_wire_v1.properties")) {
            vector.load(input);
        }
        byte[] wire=bytes(vector,"wire");
        var header=SecureWire.splitUntrusted(wire).header();
        byte[] key=bytes(vector,"master");
        byte[] publicKey=bytes(vector,"signing_public");
        var peers=Collections.singletonMap(header.sender(),publicKey);
        var trust=new SecureRecords.ReceiveEpoch(header.account(),header.epoch(),key,peers);
        SecureRecords records=new SecureRecords();
        assertArrayEquals(bytes(vector,"plaintext"),records.open(wire,trust).plaintext());
        byte[] bad=wire.clone();
        bad[bad.length-1]^=1;
        assertThrows(IllegalArgumentException.class,()->records.open(bad,trust));
        assertThrows(IllegalArgumentException.class,()->records.open(wire,
                new SecureRecords.ReceiveEpoch(header.account(),header.epoch(),key,Collections.emptyMap())));
        assertThrows(IllegalArgumentException.class,()->records.open(wire,
                new SecureRecords.ReceiveEpoch(header.account(),header.epoch(),new byte[32],peers)));

        byte[] signingKey=new byte[64];
        assertEquals(0,new SodiumAndroid().crypto_sign_seed_keypair(new byte[32],signingKey,bytes(vector,"signing_seed")));
        byte[] written=records.seal(header.account(),UUID.randomUUID(),header.sender(),header.epoch(),key,signingKey,new byte[0]);
        assertArrayEquals(new byte[0],records.open(written,trust).plaintext());

        File path=File.createTempFile("authenticated-record", ".db", instrumentation.getTargetContext().getCacheDir());
        try {
            try (SQLiteDatabase database=SQLiteDatabase.openOrCreateDatabase(path,null)) {
                assertTrue(records.stage(database,wire,trust));
            }
            try (SQLiteDatabase database=SQLiteDatabase.openOrCreateDatabase(path,null)) {
                assertFalse(records.stage(database,wire,trust));
                byte[] conflict=records.seal(header.account(),header.record(),header.sender(),header.epoch(),key,signingKey,new byte[]{1});
                assertThrows(IllegalArgumentException.class,()->records.stage(database,conflict,trust));
            }
        } finally {
            SQLiteDatabase.deleteDatabase(path);
        }
    }

    private static byte[] bytes(Properties vector,String field) {
        String text=vector.getProperty(field);
        byte[] value=new byte[text.length()/2];
        for (int i=0;i<value.length;i++) value[i]=(byte)Integer.parseInt(text.substring(2*i,2*i+2),16);
        return value;
    }
}
