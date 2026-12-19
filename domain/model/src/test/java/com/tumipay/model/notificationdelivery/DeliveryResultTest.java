package com.tumipay.model.notificationdelivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.exception.DomainRuleViolation;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class DeliveryResultTest {

  @ParameterizedTest
  @CsvSource({
    "200, DELIVERED, ",
    "299, DELIVERED, ",
    "301, FAILED, REDIRECT",
    "308, FAILED, REDIRECT",
    "400, FAILED, HTTP_STATUS",
    "401, FAILED, HTTP_STATUS",
    "404, FAILED, HTTP_STATUS",
    "408, RETRY, HTTP_STATUS",
    "425, RETRY, HTTP_STATUS",
    "429, RETRY, HTTP_STATUS",
    "500, RETRY, HTTP_STATUS",
    "503, RETRY, HTTP_STATUS"
  })
  void classifiesMerchantResponses(int status, DeliveryOutcome outcome, FailureCategory category) {
    DeliveryResult result = DeliveryResult.ofStatus(status);

    assertThat(result.outcome()).isEqualTo(outcome);
    assertThat(result.httpStatus()).hasValue(status);
    assertThat(result.failure()).isEqualTo(Optional.ofNullable(category));
  }

  @Test
  void transportFailureRetriesAndRejectionsFailWithoutStatus() {
    assertThat(DeliveryResult.transportFailure().outcome()).isEqualTo(DeliveryOutcome.RETRY);
    assertThat(DeliveryResult.rejected(FailureCategory.DESTINATION_REJECTED).httpStatus())
        .isEmpty();
  }

  @Test
  void deliveredResultCannotCarryAFailure() {
    assertThatThrownBy(
            () ->
                new DeliveryResult(
                    DeliveryOutcome.DELIVERED,
                    OptionalInt.of(200),
                    Optional.of(FailureCategory.TRANSPORT)))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void deliveryKeepsAnImmutableCopyOfThePayload() {
    NotificationDelivery delivery = RetryPolicyTest.delivery(1);
    byte[] exposed = delivery.payload();
    exposed[0] = 'X';

    assertThat(new String(delivery.payload(), StandardCharsets.UTF_8))
        .isEqualTo("{\"sequence\":5}");
  }
}
