package com.tumipay.model.fixture;

import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.model.transfer.OnChainTransfer;
import com.tumipay.model.transfer.TransferFacts;
import com.tumipay.model.transfer.TransferIdentity;
import java.time.Instant;

public final class OnChainTransferFixture {

  public static final Instant OCCURRED_AT = Instant.parse("2026-12-18T12:01:00Z");
  public static final Instant EVENT_AT = OCCURRED_AT.plusSeconds(60);

  private OnChainTransferFixture() {}

  public static TransferIdentity identity() {
    return TransferIdentity.evm("ETHEREUM", "0x" + "a".repeat(64), 0);
  }

  public static ChainAddress destination() {
    return ChainAddress.evm("ETHEREUM", "0x" + "2".repeat(40));
  }

  public static TransferFacts facts() {
    return new TransferFacts(
        identity(),
        AssetDeploymentFixture.ethereumUsdc(),
        ChainAddress.evm("ETHEREUM", "0x" + "1".repeat(40)),
        destination(),
        MinorUnits.parse("100000000"),
        100,
        OCCURRED_AT);
  }

  public static OnChainTransfer transfer(int confirmations) {
    return OnChainTransfer.detected(facts(), confirmations, EVENT_AT);
  }

  public static TransferFacts withAmount(TransferFacts facts, String amount) {
    return new TransferFacts(
        facts.identity(),
        facts.deployment(),
        facts.source(),
        facts.destination(),
        MinorUnits.parse(amount),
        facts.blockNumber(),
        facts.occurredAt());
  }

  public static TransferFacts withIdentity(TransferFacts facts, TransferIdentity identity) {
    return new TransferFacts(
        identity,
        facts.deployment(),
        facts.source(),
        facts.destination(),
        facts.amount(),
        facts.blockNumber(),
        facts.occurredAt());
  }
}
