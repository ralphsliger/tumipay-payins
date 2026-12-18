package com.tumipay.api.payin;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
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

public final class PayInApiMapper {
  private PayInApiMapper() {}

  public static Envelope<Order> creation(PayInSnapshot snapshot) {
    return success(order(snapshot));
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

  public static Notification notification(
      UUID notificationId, PayInSnapshot snapshot, PayInTransition transition) {
    return new Notification(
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

  public static Envelope<Detail> detail(PayInDetails details) {
    return success(
        new Detail(
            order(details.order()),
            transferPage(details.transfers()),
            historyPage(details.stateHistory())));
  }

  public static Envelope<Page<History>> history(HistoryPage page) {
    return success(historyPage(page));
  }

  public static Envelope<Page<Transfer>> transfers(TransferPage page) {
    return success(transferPage(page));
  }

  private static Order order(PayInSnapshot snapshot) {
    PayInTerms terms = snapshot.terms();
    AssetDeployment deployment = terms.asset().deployment();
    return new Order(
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

  private static Page<History> historyPage(HistoryPage page) {
    return new Page<>(
        page.items().stream().map(PayInApiMapper::historyItem).toList(),
        page.nextCursor().map(PayInCursorCodec::encode).orElse(null));
  }

  private static History historyItem(PayInTransition transition) {
    return new History(
        transition.sequence(), transition.previous().map(Enum::name).orElse(null),
        transition.state().name(), transition.holdReasons().stream().map(Enum::name).toList(),
        transition.changedAt().toString(), transition.financialEffect().name());
  }

  private static Page<Transfer> transferPage(TransferPage page) {
    return new Page<>(
        page.items().stream().map(PayInApiMapper::transferItem).toList(),
        page.nextCursor().map(PayInCursorCodec::encode).orElse(null));
  }

  private static Transfer transferItem(TransferPage.Item item) {
    OnChainTransfer transfer = item.transfer();
    TransferFacts facts = transfer.facts();
    return new Transfer(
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

  private static <T> Envelope<T> success(T payload) {
    return new Envelope<>("000", "Successful operation", payload);
  }

  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record Envelope<T>(String responseCode, String responseMessage, T payload) {}

  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record Order(
      UUID payInId,
      UUID merchantId,
      String clientOrderId,
      String state,
      List<String> reasons,
      String depositAddress,
      String networkCode,
      String assetCode,
      String expectedAmount,
      int decimals,
      int requiredConfirmations,
      String createdAt,
      String expiresAt,
      String paymentInstructions) {}

  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record Page<T>(List<T> items, String nextCursor) {}

  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record Detail(Order order, Page<Transfer> transfers, Page<History> stateHistory) {}

  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record History(
      long sequence,
      String previousState,
      String state,
      List<String> reasons,
      String changedAt,
      String financialEffect) {}

  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record Transfer(
      UUID transferId,
      String networkCode,
      String txHash,
      int logIndex,
      String assetCode,
      String amount,
      int decimals,
      String fromAddress,
      String toAddress,
      String blockNumber,
      int confirmations,
      boolean reorged,
      String occurredAt,
      String recordedAt) {}

  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record Notification(
      UUID notificationId,
      UUID payInId,
      long sequence,
      String state,
      List<String> reasons,
      String occurredAt,
      String assetCode,
      String expectedAmount,
      int decimals,
      String financialEffect) {}
}
