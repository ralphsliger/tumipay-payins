package com.tumipay.api.security;

import com.tumipay.api.exception.InvalidCustodySignature;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class CustodySignatureVerifier {

  private static final String ALGORITHM = "HmacSHA256";
  private static final Pattern SIGNATURE = Pattern.compile("sha256=[0-9a-f]{64}");
  private static final int MINIMUM_SECRET_BYTES = 32;

  private final SecretKeySpec key;

  public CustodySignatureVerifier(byte[] secret) {
    if (secret == null || secret.length < MINIMUM_SECRET_BYTES) {
      throw new IllegalArgumentException("Custody webhook secret must contain at least 32 bytes");
    }
    this.key = new SecretKeySpec(secret, ALGORITHM);
  }

  public void verify(byte[] body, String signature) {
    if (signature == null || !SIGNATURE.matcher(signature).matches()) {
      throw new InvalidCustodySignature();
    }
    byte[] provided = HexFormat.of().parseHex(signature, "sha256=".length(), signature.length());
    if (!MessageDigest.isEqual(digest(body), provided)) {
      throw new InvalidCustodySignature();
    }
  }

  private byte[] digest(byte[] body) {
    try {
      Mac mac = Mac.getInstance(ALGORITHM);
      mac.init(key);
      return mac.doFinal(body);
    } catch (GeneralSecurityException exception) {
      throw new IllegalStateException("HmacSHA256 is required by the Java platform", exception);
    }
  }
}
