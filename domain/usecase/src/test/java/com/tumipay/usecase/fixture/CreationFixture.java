package com.tumipay.usecase.fixture;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.asset.ConfirmationPolicy;
import com.tumipay.model.asset.SupportedAsset;
import com.tumipay.model.creation.CreationDetails;
import com.tumipay.model.creation.PayerDetails;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.payin.PayIn;
import com.tumipay.model.payin.PayInTerms;
import java.net.URI;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

public final class CreationFixture {

  public static final UUID MERCHANT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
  public static final UUID PAY_IN_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
  public static final Instant CREATED_AT = Instant.parse("2026-12-18T12:00:00Z");

  private CreationFixture() {}

  public static SupportedAsset asset() {
    return new SupportedAsset(
        new AssetDeployment(
            UUID.fromString("00000000-0000-4000-8000-000000000001"),
            "USDC",
            "ETHEREUM",
            "0x" + "1".repeat(40),
            1,
            6,
            new MinorUnits(MinorUnits.MAX_VALUE)),
        new ConfirmationPolicy("ETHEREUM", 12));
  }

  public static CreationDetails details() {
    return details(OptionalInt.empty(), Map.of("reference", "synthetic"));
  }

  public static CreationDetails details(OptionalInt expiration, Map<String, String> metadata) {
    return new CreationDetails(
        MERCHANT_ID,
        "synthetic-order",
        MinorUnits.parse("100000000"),
        "USDC",
        "ETHEREUM",
        "CO",
        URI.create("https://merchant.example.com/tumipay/events"),
        new PayerDetails(
            "SYNTHETIC", "TEST-001", "Synthetic Payer", "payer@example.com", Optional.empty()),
        "",
        expiration,
        metadata);
  }

  public static PayIn created() {
    return PayIn.create(
            PAY_IN_ID,
            new PayInTerms(
                MERCHANT_ID,
                details().clientOrderId(),
                asset(),
                details().expectedAmount(),
                CREATED_AT,
                CREATED_AT.plusSeconds(1800)))
        .payIn();
  }
}
