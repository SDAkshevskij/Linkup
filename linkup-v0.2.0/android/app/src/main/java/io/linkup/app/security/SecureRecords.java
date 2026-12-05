package io.linkup.app.security;

import android.database.sqlite.SQLiteDatabase;
import com.goterl.lazysodium.SodiumAndroid;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Native authenticated records. The caller supplies membership from a separately verified roster. */
public final class SecureRecords {
    private static final byte[] CONTEXT="LUrecord".getBytes(StandardCharsets.US_ASCII);
    private static final SodiumAndroid SODIUM=new SodiumAndroid();

    public static final class ReceiveEpoch {
        private final UUID account;
        private final long epoch;
        private final byte[] key;
        private final Map<UUID,byte[]> trusted;

        public ReceiveEpoch(UUID account,long epoch,byte[] key,Map<UUID,byte[]> trusted) {
            this.account=identifier(account);
            if (epoch<1) throw new IllegalArgumentException("invalid epoch");
            this.epoch=epoch;
            this.key=keyCopy(key,32);
            this.trusted=new HashMap<>();
            for (var peer:trusted.entrySet()) this.trusted.put(identifier(peer.getKey()),keyCopy(peer.getValue(),32));
        }
    }

    public static final class Opened {
        private final SecureWire.Header header;
        private final byte[] plaintext;

        private Opened(SecureWire.Header header,byte[] plaintext) {
            this.header=header;
            this.plaintext=plaintext;
        }

        public SecureWire.Header header() { return header; }
        public byte[] plaintext() { return plaintext.clone(); }
    }

    public byte[] seal(UUID account,UUID record,UUID sender,long epoch,byte[] epochKey,byte[] signingKey,byte[] plaintext) {
        if (plaintext==null || plaintext.length>SecureWire.MAX_PLAINTEXT) throw new IllegalArgumentException("invalid plaintext");
        byte[] nonce=new byte[24];
        SODIUM.randombytes_buf(nonce,nonce.length);
        var header=new SecureWire.Header(account,record,sender,epoch,nonce);
        byte[] aad=header.encode();
        byte[] ciphertext=new byte[plaintext.length+SecureWire.TAG_SIZE];
        long[] size=new long[1];
        byte[] secret=keyCopy(signingKey,64);
        byte[] key=null;
        try {
            key=derive(epochKey);
            check(SODIUM.crypto_aead_xchacha20poly1305_ietf_encrypt(ciphertext,size,plaintext,plaintext.length,
                    aad,aad.length,null,nonce,key)==0 && size[0]==ciphertext.length);
            byte[] data=SecureWire.signatureInput(header,ciphertext);
            byte[] signature=new byte[SecureWire.SIGNATURE_SIZE];
            check(SODIUM.crypto_sign_detached(signature,null,data,data.length,secret)==0);
            return SecureWire.assemble(header,ciphertext,signature);
        } finally {
            Arrays.fill(secret,(byte)0);
            if (key!=null) Arrays.fill(key,(byte)0);
        }
    }

    public Opened open(byte[] wire,ReceiveEpoch trusted) {
        var parts=SecureWire.splitUntrusted(wire);
        var header=parts.header();
        check(header.account().equals(trusted.account) && header.epoch()==trusted.epoch);
        byte[] publicKey=trusted.trusted.get(header.sender());
        check(publicKey!=null);
        byte[] ciphertext=parts.ciphertext();
        byte[] signatureInput=SecureWire.signatureInput(header,ciphertext);
        check(SODIUM.crypto_sign_verify_detached(parts.signature(),signatureInput,signatureInput.length,publicKey)==0);
        byte[] key=derive(trusted.key);
        byte[] plaintext=new byte[ciphertext.length-SecureWire.TAG_SIZE];
        byte[] aad=header.encode();
        long[] size=new long[1];
        boolean accepted=false;
        try {
            check(SODIUM.crypto_aead_xchacha20poly1305_ietf_decrypt(plaintext,size,null,ciphertext,ciphertext.length,
                    aad,aad.length,header.nonce(),key)==0 && size[0]==plaintext.length);
            accepted=true;
            return new Opened(header,plaintext);
        } finally {
            Arrays.fill(key,(byte)0);
            if (!accepted) Arrays.fill(plaintext,(byte)0);
        }
    }

    /** Atomically records authenticated input and replay state in an app-private database. */
    public boolean stage(SQLiteDatabase db,byte[] wire,ReceiveEpoch trusted) {
        if (wire==null || wire.length<SecureWire.MIN_WIRE_SIZE || wire.length>SecureWire.MAX_WIRE_SIZE) {
            throw new IllegalArgumentException("invalid envelope size");
        }
        byte[] snapshot=wire.clone();
        Opened opened=open(snapshot,trusted);
        if (db.inTransaction()) throw new IllegalStateException("secure inbox requires its own transaction");
        String account=opened.header.account().toString();
        String record=opened.header.record().toString();
        byte[] fingerprint=sha256(snapshot);
        db.beginTransaction();
        try {
            db.execSQL("CREATE TABLE IF NOT EXISTS secure_epochs (account TEXT PRIMARY KEY NOT NULL, epoch INTEGER NOT NULL)");
            db.execSQL("CREATE TABLE IF NOT EXISTS secure_inbox (account TEXT NOT NULL, record TEXT NOT NULL, epoch INTEGER NOT NULL, "
                    +"sender TEXT NOT NULL, fingerprint BLOB NOT NULL, plaintext BLOB NOT NULL, PRIMARY KEY (account, record))");
            try (var row=db.rawQuery("SELECT epoch FROM secure_epochs WHERE account=?",new String[]{account})) {
                check(!row.moveToFirst() || opened.header.epoch()>=row.getLong(0));
            }
            try (var row=db.rawQuery("SELECT fingerprint FROM secure_inbox WHERE account=? AND record=?",new String[]{account,record})) {
                if (row.moveToFirst()) {
                    check(MessageDigest.isEqual(row.getBlob(0),fingerprint));
                    db.setTransactionSuccessful();
                    return false;
                }
            }
            db.execSQL("INSERT INTO secure_inbox VALUES (?, ?, ?, ?, ?, ?)",new Object[]{account,record,opened.header.epoch(),
                    opened.header.sender().toString(),fingerprint,opened.plaintext});
            db.execSQL("INSERT OR REPLACE INTO secure_epochs VALUES (?, ?)",new Object[]{account,opened.header.epoch()});
            db.setTransactionSuccessful();
            return true;
        } finally {
            Arrays.fill(opened.plaintext,(byte)0);
            db.endTransaction();
        }
    }

    private byte[] derive(byte[] epochKey) {
        byte[] master=keyCopy(epochKey,32);
        byte[] output=new byte[32];
        try {
            check(SODIUM.crypto_kdf_derive_from_key(output,output.length,1,CONTEXT,master)==0);
            return output;
        } finally {
            Arrays.fill(master,(byte)0);
        }
    }

    private static byte[] keyCopy(byte[] key,int size) {
        if (key==null || key.length!=size) throw new IllegalArgumentException("invalid key size");
        return key.clone();
    }

    private static UUID identifier(UUID id) {
        if (id==null || (id.getMostSignificantBits()==0 && id.getLeastSignificantBits()==0)) {
            throw new IllegalArgumentException("invalid identifier");
        }
        return id;
    }

    private static void check(boolean accepted) {
        if (!accepted) throw new IllegalArgumentException("record authentication or replay check failed");
    }

    private static byte[] sha256(byte[] value) {
        try { return MessageDigest.getInstance("SHA-256").digest(value); }
        catch (NoSuchAlgorithmException unavailable) { throw new IllegalStateException(unavailable); }
    }
}
