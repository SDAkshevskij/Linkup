package io.linkup.app.agent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;

final class ChatGptIdentity {
    record Identity(String subject, String email) {}

    static Identity verify(String token, JSONObject jwks, String clientId, String nonce, long now) throws Exception {
        if (token.length() > 32768) throw invalid();
        String[] parts = token.split("\\.", -1);
        if (parts.length != 3) throw invalid();
        JSONObject header = object(parts[0]);
        String kid = string(header,"kid");
        if (!"RS256".equals(string(header,"alg")) || header.has("crit") || header.has("jku")
                || header.has("jwk") || header.has("x5u") || header.has("b64")) throw invalid();
        JSONArray keys = jwks.getJSONArray("keys");
        JSONObject selected = null;
        for (int index=0; index<keys.length(); index++) {
            JSONObject key = keys.getJSONObject(index);
            if (!kid.equals(key.opt("kid"))) continue;
            if (selected != null) throw invalid();
            selected = key;
        }
        if (selected == null || !"RSA".equals(selected.opt("kty"))
                || !"RS256".equals(selected.optString("alg","RS256"))
                || !"sig".equals(selected.optString("use","sig"))) throw invalid();
        BigInteger modulus = new BigInteger(1,decode(string(selected,"n")));
        BigInteger exponent = new BigInteger(1,decode(string(selected,"e")));
        if (modulus.bitLength() < 2048 || modulus.bitLength() > 8192
                || exponent.compareTo(BigInteger.valueOf(3)) < 0 || !exponent.testBit(0)
                || exponent.bitLength() > 31) throw invalid();
        var key = KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(modulus,exponent));
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initVerify(key);
        signature.update((parts[0]+"."+parts[1]).getBytes(StandardCharsets.US_ASCII));
        if (!signature.verify(decode(parts[2]))) throw invalid();

        JSONObject claims = object(parts[1]);
        if (!ChatGptOAuth.ISSUER.equals(claims.opt("iss")) || !audience(claims,clientId)) throw invalid();
        long issued = date(claims,"iat"), expires = date(claims,"exp");
        if (issued > now+5 || expires <= now-5 || expires <= issued
                || (claims.has("nbf") && date(claims,"nbf") > now+5)) throw invalid();
        if (nonce != null && !MessageDigest.isEqual(nonce.getBytes(StandardCharsets.UTF_8),
                string(claims,"nonce").getBytes(StandardCharsets.UTF_8))) throw invalid();
        String email = claims.opt("email") instanceof String value && value.length() <= 254 ? value : "";
        return new Identity(string(claims,"sub"),email);
    }

    private static boolean audience(JSONObject claims, String client) throws Exception {
        Object value = claims.opt("aud");
        if (claims.has("azp") && !client.equals(claims.opt("azp"))) return false;
        if (client.equals(value)) return true;
        if (!(value instanceof JSONArray list) || list.length() == 0) return false;
        if (list.length() > 1 && !client.equals(claims.opt("azp"))) return false;
        boolean found = false;
        for (int i=0; i<list.length(); i++) {
            if (!(list.get(i) instanceof String)) return false;
            if (client.equals(list.get(i))) found = true;
        }
        return found;
    }

    static String string(JSONObject object, String field) {
        if (!(object.opt(field) instanceof String value) || value.trim().isEmpty()) throw invalid();
        return value;
    }

    private static long date(JSONObject object,String field) {
        Object value = object.opt(field);
        if (!(value instanceof Integer) && !(value instanceof Long)) throw invalid();
        return ((Number)value).longValue();
    }

    private static JSONObject object(String part) throws Exception {
        return new JSONObject(new String(decode(part),StandardCharsets.UTF_8));
    }

    private static byte[] decode(String value) {
        if (!value.matches("[0-9A-Za-z_-]+")) throw invalid();
        return Base64.getUrlDecoder().decode(value);
    }

    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid ChatGPT identity"); }
}
