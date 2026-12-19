package com.tumipay.persistence.payin;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.asset.ConfirmationPolicy;
import com.tumipay.model.asset.SupportedAsset;
import com.tumipay.model.creation.NewPayIn;
import com.tumipay.model.creation.PayerDetails;
import com.tumipay.model.ledger.LedgerInvariantViolation;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.payin.DepositAddress;
import com.tumipay.model.payin.HoldReason;
import com.tumipay.model.payin.PayInSnapshot;
import com.tumipay.model.payin.PayInState;
import com.tumipay.model.payin.PayInTerms;
import com.tumipay.model.payin.SettlementReference;
import com.tumipay.model.transfer.TransferIdentity;
import com.tumipay.persistence.payin.entity.PayInEntity;
import com.tumipay.persistence.payin.entity.PayerEntity;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public final class PayInEntityMapper {

  private PayInEntityMapper() {}

  public static PayInEntity newEntity(NewPayIn order) {
    PayInSnapshot snapshot = order.creation().payIn().snapshot();
    PayInTerms terms = snapshot.terms();
    return new PayInEntity(
        snapshot.id(),
        terms.merchantId(),
        terms.asset().deployment().id(),
        terms.asset().deployment().networkCode(),
        terms.clientOrderId(),
        terms.expectedAmount().value(),
        terms.asset().deployment().maximumAmount().value(),
        terms.asset().deployment().decimals(),
        terms.asset().confirmationPolicy().requiredConfirmations(),
        order.details().countryCode(),
        order.details().description(),
        order.details().webhookUrl().toString(),
        snapshot.state().name(),
        snapshot.sequence(),
        terms.createdAt(),
        terms.expiresAt(),
        snapshot.changedAt());
  }

  public static PayerEntity payer(UUID payInId, PayerDetails payer) {
    return new PayerEntity(
        payInId,
        payer.documentType(),
        payer.documentNumber(),
        payer.fullName(),
        payer.email(),
        payer.declaredWallet().orElse(null));
  }

  public static PayInSnapshot snapshot(
      PayInEntity entity, AssetDeployment registered, Optional<DepositAddress> address) {
    if (registered.decimals() != entity.decimals()
        || !registered.maximumAmount().value().equals(entity.maximumAmount())) {
      throw new LedgerInvariantViolation("Order deployment differs from its agreed denomination");
    }
    PayInTerms terms =
        new PayInTerms(
            entity.merchantId(),
            entity.clientOrderId(),
            new SupportedAsset(
                registered,
                new ConfirmationPolicy(registered.networkCode(), entity.requiredConfirmations())),
            new MinorUnits(entity.expectedAmount()),
            entity.createdAt(),
            entity.expiresAt());
    Optional<TransferIdentity> candidate = candidate(entity);
    return new PayInSnapshot(
        entity.id(),
        terms,
        PayInState.valueOf(entity.state()),
        holdReasons(entity.holdReasons()),
        address,
        candidate,
        entity
            .settlementEntryId()
            .map(
                entry ->
                    new SettlementReference(
                        entry, candidate.orElseThrow(), entity.reversalEntryId())),
        entity.historySequence(),
        entity.changedAt());
  }

  public static Instant instant(Object value) {
    return switch (value) {
      case Instant instant -> instant;
      case OffsetDateTime timestamp -> timestamp.toInstant();
      case Timestamp timestamp -> timestamp.toInstant();
      default -> throw new IllegalStateException("Unsupported persisted timestamp representation");
    };
  }

  public static String holdReasons(Set<HoldReason> reasons) {
    return reasons.stream().sorted().map(Enum::name).collect(Collectors.joining(","));
  }

  public static Set<HoldReason> holdReasons(String persisted) {
    if (persisted.isEmpty()) {
      return Set.of();
    }
    Set<HoldReason> reasons = EnumSet.noneOf(HoldReason.class);
    for (String reason : persisted.split(",")) {
      reasons.add(HoldReason.valueOf(reason));
    }
    return reasons;
  }

  private static Optional<TransferIdentity> candidate(PayInEntity entity) {
    return entity
        .candidateTransactionHash()
        .map(
            hash ->
                TransferIdentity.evm(
                    entity.networkCode(), hash, entity.candidateLogIndex().orElseThrow()));
  }
}
