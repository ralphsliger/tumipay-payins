package com.tumipay.usecase.createpayin;

import com.tumipay.model.creation.CreationDetails;
import com.tumipay.model.creation.PayerDetails;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;

public final class CreationFingerprint {

  public static final int VERSION = 1;

  private CreationFingerprint() {}

  public static String calculate(CreationDetails details, int originalExpirationMinutes) {
    MessageDigest digest = sha256();
    add(digest, Integer.toString(VERSION));
    add(digest, details.merchantId().toString());
    add(digest, details.clientOrderId());
    add(digest, details.expectedAmount().asString());
    add(digest, details.assetCode());
    add(digest, details.networkCode());
    add(digest, details.countryCode());
    add(digest, details.webhookUrl().toString());
    addPayer(digest, details.payer());
    add(digest, details.description());
    add(digest, Integer.toString(details.expirationMinutes().orElse(originalExpirationMinutes)));
    add(digest, Integer.toString(details.metadata().size()));
    for (Map.Entry<String, String> entry : new TreeMap<>(details.metadata()).entrySet()) {
      add(digest, entry.getKey());
      add(digest, entry.getValue());
    }
    return HexFormat.of().formatHex(digest.digest());
  }

  private static void addPayer(MessageDigest digest, PayerDetails payer) {
    add(digest, payer.documentType());
    add(digest, payer.documentNumber());
    add(digest, payer.fullName());
    add(digest, payer.email());
    add(digest, payer.declaredWallet().orElse(""));
  }

  private static void add(MessageDigest digest, String value) {
    digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(value.length()).array());
    for (int index = 0; index < value.length(); index++) {
      char character = value.charAt(index);
      digest.update((byte) (character >>> Byte.SIZE));
      digest.update((byte) character);
    }
  }

  private static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("Required digest is unavailable", exception);
    }
  }
}
