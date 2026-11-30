package pl.lokos.core.rtp;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.GeneralSecurityException;
import java.util.*;
import java.util.HexFormat;

/**
 * Signed token for one concrete issued RTP pad. The durable server secret
 * must NEVER be written into ItemStack metadata, SQL or user-visible config.
 */
public final class RtpPadPermit {
    private RtpPadPermit() {}
    public record Token(UUID id, UUID issuedTo, RtpPadRepository.Mode mode) {
        public Token {
            Objects.requireNonNull(id);
            Objects.requireNonNull(issuedTo);
            Objects.requireNonNull(mode);
        }
    }
    private static void requireKey(byte[] secret) {
        if(secret == null || secret.length != 32)
            throw new IllegalArgumentException("Expected 32-byte HMAC secret");
    }
    private static String body(Token token) {
        return "rtp:v1:" + token.id() + ":" + token.issuedTo() + ":" + token.mode().name();
    }
    private static byte[] mac(byte[] key,String text) {
        try {
            Mac hmac=Mac.getInstance("HmacSHA256");
            hmac.init(new SecretKeySpec(key,"HmacSHA256"));
            return hmac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch(GeneralSecurityException impossible) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", impossible);
        }
    }
    public static String issue(byte[] secret,Token token) {
        requireKey(secret);
        Objects.requireNonNull(token);
        String body=body(token);
        return body+":"+HexFormat.of().formatHex(mac(secret,body));
    }
    public static Optional<Token> verify(byte[] secret,String supplied) {
        requireKey(secret);
        if(supplied==null || supplied.length()>256)return Optional.empty();
        String[] parts=supplied.split(":",-1);
        if(parts.length!=6 || !"rtp".equals(parts[0]) || !"v1".equals(parts[1])
                || !parts[5].matches("[0-9a-f]{64}"))return Optional.empty();
        try{
            Token token=new Token(UUID.fromString(parts[2]),UUID.fromString(parts[3]),
                    RtpPadRepository.Mode.valueOf(parts[4]));
            String canonical=body(token);
            if(!supplied.equals(canonical+":"+parts[5]))return Optional.empty();
            return MessageDigest.isEqual(mac(secret,canonical),HexFormat.of().parseHex(parts[5]))
                    ?Optional.of(token):Optional.empty();
        }catch(IllegalArgumentException bad){return Optional.empty();}
    }
}
