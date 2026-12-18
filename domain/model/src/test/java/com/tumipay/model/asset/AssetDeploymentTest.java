package com.tumipay.model.asset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.fixture.AssetDeploymentFixture;
import com.tumipay.model.money.MinorUnits;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AssetDeploymentTest {

  @ParameterizedTest
  @ValueSource(ints = {-1, 78})
  void shouldRejectUnsupportedPrecision(int decimals) {
    AssetDeployment base = AssetDeploymentFixture.ethereumUsdc();

    assertThatThrownBy(
            () ->
                new AssetDeployment(
                    base.id(),
                    base.assetCode(),
                    base.networkCode(),
                    base.tokenIdentifier(),
                    1,
                    decimals,
                    base.maximumAmount()))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void shouldKeepDenominationIndependentOfFutureAmountLimitChanges() {
    AssetDeployment original = AssetDeploymentFixture.ethereumUsdc();
    AssetDeployment changedLimit =
        new AssetDeployment(
            original.id(),
            original.assetCode(),
            original.networkCode(),
            original.tokenIdentifier(),
            1,
            6,
            MinorUnits.parse("100000000"));

    assertThat(original.sameDenominationAs(changedLimit)).isTrue();
    assertThat(original.sameDenominationAs(AssetDeploymentFixture.polygonUsdc())).isFalse();
    assertThatThrownBy(() -> changedLimit.requireAllowedAmount(MinorUnits.parse("100000001")))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void shouldRejectConfirmationPolicyFromAnotherNetwork() {
    assertThatThrownBy(
            () ->
                new SupportedAsset(
                    AssetDeploymentFixture.ethereumUsdc(), new ConfirmationPolicy("POLYGON", 128)))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void shouldRequireTheExactConfiguredConfirmationThreshold() {
    ConfirmationPolicy policy = new ConfirmationPolicy("ETHEREUM", 12);

    assertThat(policy.isSatisfiedBy(11)).isFalse();
    assertThat(policy.isSatisfiedBy(12)).isTrue();
    assertThat(policy.isSatisfiedBy(Integer.MAX_VALUE)).isTrue();
    assertThatThrownBy(() -> policy.isSatisfiedBy(-1)).isInstanceOf(DomainRuleViolation.class);
    assertThatThrownBy(() -> new ConfirmationPolicy("ETHEREUM", 0))
        .isInstanceOf(DomainRuleViolation.class);
  }
}
