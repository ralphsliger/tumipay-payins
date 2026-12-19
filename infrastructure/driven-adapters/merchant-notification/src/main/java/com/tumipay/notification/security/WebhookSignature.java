package com.tumipay.notification.security;

import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class WebhookSignature {

  public static final int MINIMUM_KEY_BYTES = 32;
  private static final String ALGORITHM = "HmacSHA256";

  private WebhookSignature() {}

  public static String sign(byte[] key, byte[] payload) {
    if (key.length < MINIMUM_KEY_BYTES) {
      throw new IllegalArgumentException("Signing keys must have at least 32 bytes");
    }
    try {
      Mac mac = Mac.getInstance(ALGORITHM);
      mac.init(new SecretKeySpec(key, ALGORITHM));
      return "sha256=" + HexFormat.of().formatHex(mac.doFinal(payload));
    } catch (GeneralSecurityException exception) {
      throw new IllegalStateException("HMAC-SHA256 is unavailable", exception);
    }
  }
}
