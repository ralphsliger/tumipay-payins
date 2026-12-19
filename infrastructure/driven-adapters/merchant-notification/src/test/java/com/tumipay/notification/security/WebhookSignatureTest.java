package com.tumipay.notification.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class WebhookSignatureTest {

  @Test
  void matchesTheRfc4231LargeKeyVector() {
    byte[] key = new byte[131];
    Arrays.fill(key, (byte) 0xaa);
    byte[] data =
        "Test Using Larger Than Block-Size Key - Hash Key First"
            .getBytes(StandardCharsets.US_ASCII);

    assertThat(WebhookSignature.sign(key, data))
        .isEqualTo("sha256=60e431591ee0b67f0d8a26aacbf5b77f8e0bc6213728c5140546040f0ee37f54");
  }

  @Test
  void rejectsKeysShorterThan32Bytes() {
    assertThatThrownBy(() -> WebhookSignature.sign(new byte[31], new byte[] {1}))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
