package com.tumipay.usecase.createpayin;

import static org.assertj.core.api.Assertions.assertThat;

import com.tumipay.model.creation.CreationDetails;
import com.tumipay.usecase.fixture.CreationFixture;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

class CreationFingerprintTest {

  @Test
  void omittedAndExplicitOriginalExpirationAreEquivalentEvenAfterDefaultChanges() {
    String original = CreationFingerprint.calculate(CreationFixture.details(), 30);
    CreationDetails explicitOriginal =
        CreationFixture.details(OptionalInt.of(30), Map.of("reference", "synthetic"));
    CreationDetails explicitChanged =
        CreationFixture.details(OptionalInt.of(60), Map.of("reference", "synthetic"));

    assertThat(CreationFingerprint.calculate(explicitOriginal, 60)).isEqualTo(original);
    assertThat(CreationFingerprint.calculate(explicitChanged, 30)).isNotEqualTo(original);
  }

  @Test
  void metadataOrderIsIrrelevantButKeysValuesAndFieldBoundariesAreNot() {
    Map<String, String> forward = new LinkedHashMap<>();
    forward.put("first", "ab");
    forward.put("second", "c");
    Map<String, String> reverse = new LinkedHashMap<>();
    reverse.put("second", "c");
    reverse.put("first", "ab");
    String original =
        CreationFingerprint.calculate(CreationFixture.details(OptionalInt.empty(), forward), 30);

    assertThat(
            CreationFingerprint.calculate(
                CreationFixture.details(OptionalInt.empty(), reverse), 30))
        .isEqualTo(original);
    assertThat(
            CreationFingerprint.calculate(
                CreationFixture.details(OptionalInt.empty(), Map.of("first", "a", "second", "bc")),
                30))
        .isNotEqualTo(original);
  }

  @Test
  void distinctUtf16ValuesCannotCollideThroughLossyUtf8Replacement() {
    String malformed =
        CreationFingerprint.calculate(
            CreationFixture.details(OptionalInt.empty(), Map.of("value", "\uD800")), 30);
    String replacement =
        CreationFingerprint.calculate(
            CreationFixture.details(OptionalInt.empty(), Map.of("value", "?")), 30);

    assertThat(malformed).isNotEqualTo(replacement);
  }
}
