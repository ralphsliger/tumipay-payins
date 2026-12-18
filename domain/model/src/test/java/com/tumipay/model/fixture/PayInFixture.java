package com.tumipay.model.fixture;

import com.tumipay.model.payin.DepositAddress;
import com.tumipay.model.payin.PayIn;
import com.tumipay.model.payin.PayInTerms;
import com.tumipay.model.payin.PaymentSafety;
import com.tumipay.model.transfer.OnChainTransfer;
import com.tumipay.model.transfer.TransferChange;
import com.tumipay.model.transfer.TransferFacts;
import com.tumipay.model.transfer.TransferIdentity;
import java.time.Instant;

public final class PayInFixture {

  public static final Instant CREATED_AT = Instant.parse("2026-12-18T12:00:00Z");
  public static final Instant EXPIRES_AT = CREATED_AT.plusSeconds(1800);
  public static final Instant PROCESSED_AT = JournalEntryFixture.RECORDED_AT;

  private PayInFixture() {}

  public static PayInTerms terms() {
    return new PayInTerms(
        JournalEntryFixture.MERCHANT_ID,
        "synthetic-order-001",
        AssetDeploymentFixture.supportedEthereumUsdc(),
        OnChainTransferFixture.facts().amount(),
        CREATED_AT,
        EXPIRES_AT);
  }

  public static DepositAddress address() {
    return new DepositAddress(
        JournalEntryFixture.PAY_IN_ID, "SIMULATED_CUSTODY", OnChainTransferFixture.destination());
  }

  public static PayIn created() {
    return PayIn.create(JournalEntryFixture.PAY_IN_ID, terms()).payIn();
  }

  public static PayIn awaiting() {
    return created().attachAddress(address(), CREATED_AT.plusSeconds(1)).payIn();
  }

  public static PayIn confirmed() {
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);
    return awaiting().observe(transfer, safety(transfer), PROCESSED_AT).payIn();
  }

  public static PayIn settled() {
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);
    return confirmed()
        .recordSettlement(
            transfer, safety(transfer), JournalEntryFixture.settlement(), PROCESSED_AT)
        .payIn();
  }

  public static PaymentSafety safety(OnChainTransfer transfer) {
    return safety(transfer, PaymentSafety.Status.CLEAR);
  }

  public static PaymentSafety safety(OnChainTransfer transfer, PaymentSafety.Status status) {
    return new PaymentSafety(
        JournalEntryFixture.PAY_IN_ID,
        transfer.facts().identity(),
        AssetDeploymentFixture.ethereumUsdc().id(),
        status);
  }

  public static TransferChange reorganized(OnChainTransfer transfer) {
    return new TransferChange(
        transfer, transfer.reorganize(transfer.facts(), transfer.lastEventAt().plusSeconds(1)));
  }

  public static OnChainTransfer additionalTransfer() {
    TransferIdentity identity = TransferIdentity.evm("ETHEREUM", "0x" + "b".repeat(64), 1);
    return OnChainTransfer.detected(
        OnChainTransferFixture.withIdentity(OnChainTransferFixture.facts(), identity),
        12,
        OnChainTransferFixture.EVENT_AT);
  }

  public static OnChainTransfer occurredAt(Instant at) {
    TransferFacts original = OnChainTransferFixture.facts();
    TransferFacts facts =
        new TransferFacts(
            original.identity(),
            original.deployment(),
            original.source(),
            original.destination(),
            original.amount(),
            original.blockNumber(),
            at);
    return OnChainTransfer.detected(facts, 12, at.plusSeconds(60));
  }
}
