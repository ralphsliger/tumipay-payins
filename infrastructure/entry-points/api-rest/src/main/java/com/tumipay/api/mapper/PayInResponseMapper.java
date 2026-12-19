package com.tumipay.api.mapper;

import com.tumipay.api.response.ApiErrors;
import com.tumipay.api.response.Envelope;
import com.tumipay.api.response.PageResponse;
import com.tumipay.api.response.PayInDetailResponse;
import com.tumipay.api.response.PayInNotification;
import com.tumipay.api.response.PayInResponse;
import com.tumipay.api.response.StateHistoryResponse;
import com.tumipay.api.response.TransferResponse;
import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.payin.PayInSnapshot;
import com.tumipay.model.payin.PayInState;
import com.tumipay.model.payin.PayInTerms;
import com.tumipay.model.payin.PayInTransition;
import com.tumipay.model.payin.query.HistoryPage;
import com.tumipay.model.payin.query.PayInDetails;
import com.tumipay.model.payin.query.TransferPage;
import com.tumipay.model.transfer.OnChainTransfer;
import com.tumipay.model.transfer.TransferFacts;
import java.util.List;
import java.util.UUID;

public final class PayInResponseMapper {
  private PayInResponseMapper() {}

  public static Envelope<PayInResponse> creation(PayInSnapshot snapshot) {
    return Envelope.success(order(snapshot));
  }

  public static Envelope<?> permanentFailure(UUID payInId) {
    return ApiErrors.envelope(
        "110",
        "Custody allocation failed",
        "CUSTODY_PERMANENT_FAILURE",
        payInId.toString(),
        payInId,
        List.of());
  }

  public static PayInNotification notification(
      UUID notificationId, PayInSnapshot snapshot, PayInTransition transition) {
    return new PayInNotification(
        notificationId,
        snapshot.id(),
        transition.sequence(),
        transition.state().name(),
        transition.holdReasons().stream().map(Enum::name).toList(),
        transition.changedAt().toString(),
        snapshot.terms().asset().deployment().assetCode(),
        snapshot.terms().expectedAmount().asString(),
        snapshot.terms().asset().deployment().decimals(),
        transition.financialEffect().name());
  }

  public static Envelope<PayInDetailResponse> detail(PayInDetails details) {
    return Envelope.success(
        new PayInDetailResponse(
            order(details.order()),
            transferPage(details.transfers()),
            historyPage(details.stateHistory())));
  }

  public static Envelope<PageResponse<StateHistoryResponse>> history(HistoryPage page) {
    return Envelope.success(historyPage(page));
  }

  public static Envelope<PageResponse<TransferResponse>> transfers(TransferPage page) {
    return Envelope.success(transferPage(page));
  }

  private static PayInResponse order(PayInSnapshot snapshot) {
    PayInTerms terms = snapshot.terms();
    AssetDeployment deployment = terms.asset().deployment();
    return new PayInResponse(
        snapshot.id(),
        terms.merchantId(),
        terms.clientOrderId(),
        snapshot.state().name(),
        snapshot.holdReasons().stream().map(Enum::name).toList(),
        snapshot.depositAddress().map(address -> address.address().value()).orElse(null),
        deployment.networkCode(),
        deployment.assetCode(),
        terms.expectedAmount().asString(),
        deployment.decimals(),
        terms.asset().confirmationPolicy().requiredConfirmations(),
        terms.createdAt().toString(),
        terms.expiresAt().toString(),
        instructions(snapshot.state()));
  }

  private static String instructions(PayInState state) {
    return switch (state) {
      case AWAITING_PAYMENT ->
          "Simulation only. Use synthetic test assets only. Never send real funds.";
      case CREATED ->
          "Simulation only. Address allocation pending. Do not pay. Never send real funds.";
      default -> "Simulation only. Do not pay this order. Never send real funds.";
    };
  }

  private static PageResponse<StateHistoryResponse> historyPage(HistoryPage page) {
    return new PageResponse<>(
        page.items().stream().map(PayInResponseMapper::historyItem).toList(),
        page.nextCursor().map(PayInCursorCodec::encode).orElse(null));
  }

  private static StateHistoryResponse historyItem(PayInTransition transition) {
    return new StateHistoryResponse(
        transition.sequence(), transition.previous().map(Enum::name).orElse(null),
        transition.state().name(), transition.holdReasons().stream().map(Enum::name).toList(),
        transition.changedAt().toString(), transition.financialEffect().name());
  }

  private static PageResponse<TransferResponse> transferPage(TransferPage page) {
    return new PageResponse<>(
        page.items().stream().map(PayInResponseMapper::transferItem).toList(),
        page.nextCursor().map(PayInCursorCodec::encode).orElse(null));
  }

  private static TransferResponse transferItem(TransferPage.Item item) {
    OnChainTransfer transfer = item.transfer();
    TransferFacts facts = transfer.facts();
    return new TransferResponse(
        item.transferId(),
        facts.identity().networkCode(),
        facts.identity().transactionHash(),
        facts.identity().logIndex(),
        facts.deployment().assetCode(),
        facts.amount().asString(),
        facts.deployment().decimals(),
        facts.source().value(),
        facts.destination().value(),
        Long.toString(facts.blockNumber()),
        transfer.confirmations(),
        transfer.isReorganized(),
        facts.occurredAt().toString(),
        item.recordedAt().toString());
  }
}
