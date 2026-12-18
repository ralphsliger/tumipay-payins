package com.tumipay.model.custodyevent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.fixture.AssetDeploymentFixture;
import com.tumipay.model.fixture.OnChainTransferFixture;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.model.transfer.TransferFacts;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class CustodyEventTest {

  @Test
  void describesTheDeploymentOfItsAssetAndProducesMatchingFacts() {
    CustodyEvent event = event(Optional.of("USDC"), Optional.empty(), "ETHEREUM");

    TransferFacts facts = event.factsFor(AssetDeploymentFixture.ethereumUsdc());

    assertThat(facts.matches(OnChainTransferFixture.facts())).isTrue();
  }

  @Test
  void rejectsFactsForADeploymentOnAnotherNetwork() {
    CustodyEvent event = event(Optional.of("USDC"), Optional.empty(), "ETHEREUM");

    assertThat(event.isDescribedBy(AssetDeploymentFixture.polygonUsdc())).isFalse();
    assertThatThrownBy(() -> event.factsFor(AssetDeploymentFixture.polygonUsdc()))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void tokenContractMustMatchTheDeploymentToken() {
    CustodyEvent wrongToken =
        event(
            Optional.empty(),
            Optional.of(ChainAddress.evm("ETHEREUM", "0x" + "9".repeat(40))),
            "ETHEREUM");

    assertThat(wrongToken.isDescribedBy(AssetDeploymentFixture.ethereumUsdc())).isFalse();
  }

  @Test
  void requiresAnAssetCodeOrTokenContract() {
    assertThatThrownBy(() -> event(Optional.empty(), Optional.empty(), "ETHEREUM"))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void rejectsTransferOccurringAfterItsObservation() {
    assertThatThrownBy(
            () ->
                new CustodyEvent(
                    "synthetic-event",
                    CustodyEventType.TRANSFER_DETECTED,
                    OnChainTransferFixture.identity(),
                    ChainAddress.evm("ETHEREUM", "0x" + "1".repeat(40)),
                    OnChainTransferFixture.destination(),
                    Optional.of("USDC"),
                    Optional.empty(),
                    MinorUnits.parse("100000000"),
                    100,
                    1,
                    OnChainTransferFixture.EVENT_AT.plusSeconds(1),
                    OnChainTransferFixture.EVENT_AT))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void rejectsAddressesOfAnotherNetworkAndUnboundedIdentifiers() {
    assertThatThrownBy(() -> event(Optional.of("USDC"), Optional.empty(), "POLYGON"))
        .isInstanceOf(DomainRuleViolation.class);
    assertThatThrownBy(
            () ->
                new CustodyEvent(
                    "x".repeat(129),
                    CustodyEventType.TRANSFER_DETECTED,
                    OnChainTransferFixture.identity(),
                    ChainAddress.evm("ETHEREUM", "0x" + "1".repeat(40)),
                    OnChainTransferFixture.destination(),
                    Optional.of("USDC"),
                    Optional.empty(),
                    MinorUnits.parse("100000000"),
                    100,
                    1,
                    OnChainTransferFixture.OCCURRED_AT,
                    OnChainTransferFixture.EVENT_AT))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void canonicalizesObservationTimesToMicroseconds() {
    CustodyEvent event = event(Optional.of("USDC"), Optional.empty(), "ETHEREUM");

    assertThat(event.eventAt()).isEqualTo(Instant.parse("2026-12-18T12:02:00.000001Z"));
    assertThat(event.isReorganization()).isFalse();
  }

  private static CustodyEvent event(
      Optional<String> asset, Optional<ChainAddress> token, String sourceNetwork) {
    return new CustodyEvent(
        "synthetic-event",
        CustodyEventType.TRANSFER_DETECTED,
        OnChainTransferFixture.identity(),
        ChainAddress.evm(sourceNetwork, "0x" + "1".repeat(40)),
        OnChainTransferFixture.destination(),
        asset,
        token,
        MinorUnits.parse("100000000"),
        100,
        1,
        OnChainTransferFixture.OCCURRED_AT,
        OnChainTransferFixture.EVENT_AT.plusNanos(1_999));
  }
}
