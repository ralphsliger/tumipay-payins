package com.tumipay.api.fixture;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.asset.ConfirmationPolicy;
import com.tumipay.model.asset.SupportedAsset;
import com.tumipay.model.creation.CreationDetails;
import com.tumipay.model.creation.CreationRecord;
import com.tumipay.model.creation.PayerDetails;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.payin.DepositAddress;
import com.tumipay.model.payin.PayIn;
import com.tumipay.model.payin.PayInChange;
import com.tumipay.model.payin.PayInTerms;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.model.transfer.OnChainTransfer;
import com.tumipay.model.transfer.TransferFacts;
import com.tumipay.model.transfer.TransferIdentity;
import com.tumipay.usecase.createpayin.CreationFingerprint;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

public final class PayInHttpFixture {
  public static final UUID MERCHANT = UUID.fromString("11111111-1111-4111-8111-111111111111");
  public static final UUID ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
  public static final UUID TRANSFER = UUID.fromString("44444444-4444-4444-8444-444444444444");
  public static final Instant NOW = Instant.parse("2026-12-18T12:00:00Z");
  public static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
  public static final String URL = "/api/v1/pay-ins";
  public static final String BODY =
      """
      {
        "merchant_id":"11111111-1111-4111-8111-111111111111",
        "client_order_id":"synthetic-order",
        "expected_amount":"100000000",
        "asset_code":"USDC",
        "network_code":"ETHEREUM",
        "country_code":"CO",
        "webhook_url":"https://merchant.example.com/events",
        "payer":{
          "document_type":"SYNTHETIC",
          "document_number":"TEST-001",
          "full_name":"Synthetic Payer",
          "email":"payer@example.com"
        }
      }
      """;

  private PayInHttpFixture() {}

  public static CreationDetails details() {
    return new CreationDetails(
        MERCHANT,
        "synthetic-order",
        MinorUnits.parse("100000000"),
        "USDC",
        "ETHEREUM",
        "CO",
        URI.create("https://merchant.example.com/events"),
        new PayerDetails(
            "SYNTHETIC", "TEST-001", "Synthetic Payer", "payer@example.com", Optional.empty()),
        "",
        OptionalInt.empty(),
        Map.of());
  }

  public static CreationRecord record(CreationRecord.Status status) {
    return new CreationRecord(ID, CreationFingerprint.calculate(details(), 30), 1, 30, status);
  }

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

  public static PayInChange created() {
    return PayIn.create(
        ID,
        new PayInTerms(
            MERCHANT,
            "synthetic-order",
            asset(),
            details().expectedAmount(),
            NOW,
            NOW.plusSeconds(1800)));
  }

  public static PayInChange allocated() {
    return created()
        .payIn()
        .attachAddress(
            new DepositAddress(
                ID, "SIMULATOR", ChainAddress.evm("ETHEREUM", "0x" + "2".repeat(40))),
            NOW.plusSeconds(1));
  }

  public static OnChainTransfer transfer() {
    return OnChainTransfer.detected(
        new TransferFacts(
            TransferIdentity.evm("ETHEREUM", "0x" + "a".repeat(64), 0),
            asset().deployment(),
            ChainAddress.evm("ETHEREUM", "0x" + "1".repeat(40)),
            ChainAddress.evm("ETHEREUM", "0x" + "2".repeat(40)),
            details().expectedAmount(),
            100,
            NOW.plusSeconds(60)),
        2,
        NOW.plusSeconds(61));
  }
}
