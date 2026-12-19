package com.tumipay.usecase.createpayin;

import com.tumipay.model.asset.SupportedAsset;
import com.tumipay.model.asset.gateways.AssetRegistry;
import com.tumipay.model.creation.CreationDetails;
import com.tumipay.model.creation.CreationOutcome;
import com.tumipay.model.creation.CreationRecord;
import com.tumipay.model.creation.NewPayIn;
import com.tumipay.model.creation.gateways.CreationStore;
import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.merchant.gateways.MerchantDirectory;
import com.tumipay.model.merchant.gateways.WebhookDestinations;
import com.tumipay.model.payin.PayIn;
import com.tumipay.model.payin.PayInTerms;
import com.tumipay.model.time.TimestampPrecision;
import com.tumipay.usecase.allocatedepositaddress.AllocateDepositAddressUseCase;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

public final class CreatePayInUseCase {

  private final CreationStore store;
  private final AssetRegistry assets;
  private final MerchantDirectory merchants;
  private final WebhookDestinations destinations;
  private final AllocateDepositAddressUseCase allocateDepositAddressUseCase;
  private final Clock clock;
  private final Supplier<UUID> identifiers;
  private final int defaultExpirationMinutes;

  public CreatePayInUseCase(
      CreationStore store,
      AssetRegistry assets,
      MerchantDirectory merchants,
      WebhookDestinations destinations,
      AllocateDepositAddressUseCase allocateDepositAddressUseCase,
      Clock clock,
      Supplier<UUID> identifiers,
      int defaultExpirationMinutes) {
    if (defaultExpirationMinutes < 1 || defaultExpirationMinutes > 1440) {
      throw new IllegalArgumentException("Default expiration must be between 1 and 1440 minutes");
    }
    this.store = store;
    this.assets = assets;
    this.merchants = merchants;
    this.destinations = destinations;
    this.allocateDepositAddressUseCase = allocateDepositAddressUseCase;
    this.clock = clock;
    this.identifiers = identifiers;
    this.defaultExpirationMinutes = defaultExpirationMinutes;
  }

  public CreationOutcome execute(CreationDetails details, String idempotencyKey) {
    if (idempotencyKey == null || !idempotencyKey.matches("[A-Za-z0-9._:-]{1,128}")) {
      throw ApplicationProblem.invalid("Idempotency-Key");
    }
    Optional<CreationRecord> existing = store.find(details.merchantId(), idempotencyKey);
    CreationRecord creation = existing.orElseGet(() -> reserve(details, idempotencyKey));
    requireEquivalent(creation, details);
    if (creation.status() != CreationRecord.Status.PENDING) {
      return CreationOutcome.completed(creation);
    }
    return allocateDepositAddressUseCase.execute(creation.payInId());
  }

  private CreationRecord reserve(CreationDetails details, String idempotencyKey) {
    if (!merchants.exists(details.merchantId())) {
      throw new ApplicationProblem(ApplicationProblem.Kind.MERCHANT_NOT_FOUND);
    }
    SupportedAsset asset =
        assets
            .findEnabled(details.assetCode(), details.networkCode())
            .orElseThrow(
                () -> new ApplicationProblem(ApplicationProblem.Kind.UNSUPPORTED_ASSET_NETWORK));
    destinations.requireAllowed(details.webhookUrl());
    Instant createdAt = TimestampPrecision.canonical(clock.instant());
    int expirationMinutes = details.expirationMinutes().orElse(defaultExpirationMinutes);
    PayInTerms terms =
        new PayInTerms(
            details.merchantId(),
            details.clientOrderId(),
            asset,
            details.expectedAmount(),
            createdAt,
            createdAt.plusSeconds(expirationMinutes * 60L));
    return store.reserve(
        new NewPayIn(
            details,
            idempotencyKey,
            CreationFingerprint.calculate(details, expirationMinutes),
            CreationFingerprint.VERSION,
            expirationMinutes,
            PayIn.create(identifiers.get(), terms)));
  }

  private static void requireEquivalent(CreationRecord creation, CreationDetails details) {
    if (creation.normalizationVersion() != CreationFingerprint.VERSION) {
      throw new IllegalStateException("Stored normalization version is unsupported");
    }
    if (!creation
        .fingerprint()
        .equals(CreationFingerprint.calculate(details, creation.expirationMinutes()))) {
      throw new ApplicationProblem(ApplicationProblem.Kind.IDEMPOTENCY_CONFLICT);
    }
  }
}
