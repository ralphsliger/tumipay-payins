package com.tumipay.model.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.fixture.JournalEntryFixture;
import com.tumipay.model.money.MinorUnits;
import java.math.BigInteger;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class MerchantBalanceTest {

  @Test
  void zeroBalanceKeepsConfiguredAssetPrecision() {
    var balance = MerchantBalance.aggregate(JournalEntryFixture.MERCHANT_ID, "USDC", 6, List.of());

    assertThat(balance.units()).isZero();
    assertThat(balance.decimals()).isEqualTo(6);
  }

  @Test
  void differingNetworkDenominationsAreRescaledExactlyWithoutConversion() {
    var sixDecimals = net(6, "100000000");
    var eighteenDecimals = net(18, "2000000000000000000");
    var balance =
        MerchantBalance.aggregate(
            JournalEntryFixture.MERCHANT_ID, "USDC", 18, List.of(sixDecimals, eighteenDecimals));

    assertThat(balance.units()).isEqualTo(new BigInteger("102000000000000000000"));
    assertThat(balance.decimals()).isEqualTo(18);
    assertThat(balance.merchantId()).isEqualTo(JournalEntryFixture.MERCHANT_ID);
    assertThat(balance.assetCode()).isEqualTo("USDC");
  }

  @Test
  void historicalHigherPrecisionIsNeverRoundedDown() {
    var balance =
        MerchantBalance.aggregate(
            JournalEntryFixture.MERCHANT_ID, "USDC", 6, List.of(net(18, "1")));

    assertThat(balance.decimals()).isEqualTo(18);
    assertThat(balance.units()).isEqualTo(BigInteger.ONE);
  }

  @Test
  void aggregateBalanceIsNotLimitedToOneTransferUint256() {
    var largerThanTransfer = MinorUnits.MAX_VALUE.multiply(BigInteger.TWO);
    var balance =
        MerchantBalance.aggregate(
            JournalEntryFixture.MERCHANT_ID,
            "USDC",
            6,
            List.of(
                new DenominatedBalance(
                    JournalEntryFixture.MERCHANT_ID, "USDC", 6, largerThanTransfer)));

    assertThat(balance.units()).isEqualTo(largerThanTransfer);
    assertThat(balance.units()).isGreaterThan(MinorUnits.MAX_VALUE);
  }

  @Test
  void originalAndInverseLiabilityPostingsNetToZero() {
    var original = JournalEntryFixture.settlement();
    var reversal = original.reverse(JournalEntryFixture.REVERSAL_ID, original.recordedAt());
    var net =
        List.of(original, reversal).stream()
            .flatMap(entry -> entry.postings().stream())
            .filter(posting -> posting.account().type() == AccountType.MERCHANT_LIABILITY)
            .map(
                posting ->
                    posting.side() == PostingSide.CREDIT
                        ? posting.amount().value()
                        : posting.amount().value().negate())
            .reduce(BigInteger.ZERO, BigInteger::add);
    var balance =
        MerchantBalance.aggregate(
            JournalEntryFixture.MERCHANT_ID,
            "USDC",
            6,
            List.of(new DenominatedBalance(JournalEntryFixture.MERCHANT_ID, "USDC", 6, net)));

    assertThat(balance.units()).isZero();
    assertThat(original.postings()).isEqualTo(JournalEntryFixture.postings());
  }

  @Test
  void allSeventyEightPrecisionGroupsRemainExactAndBounded() {
    var groups = IntStream.rangeClosed(0, 77).mapToObj(decimals -> net(decimals, "1")).toList();
    var balance = MerchantBalance.aggregate(JournalEntryFixture.MERCHANT_ID, "USDC", 6, groups);

    assertThat(balance.decimals()).isEqualTo(77);
    assertThat(balance.units()).isEqualTo(new BigInteger("1".repeat(78)));
  }

  @Test
  void excessiveOrDuplicateProjectionGroupsAreRejected() {
    assertThatThrownBy(
            () ->
                MerchantBalance.aggregate(
                    JournalEntryFixture.MERCHANT_ID,
                    "USDC",
                    6,
                    Collections.nCopies(79, net(6, "1"))))
        .isInstanceOf(LedgerInvariantViolation.class);
    assertThatThrownBy(
            () ->
                MerchantBalance.aggregate(
                    JournalEntryFixture.MERCHANT_ID, "USDC", 6, List.of(net(6, "1"), net(6, "2"))))
        .isInstanceOf(LedgerInvariantViolation.class);
  }

  @Test
  void anotherMerchantOrAssetCannotEnterBalance() {
    var foreignMerchant =
        new DenominatedBalance(
            UUID.fromString("77777777-7777-4777-8777-777777777777"), "USDC", 6, BigInteger.ONE);
    var foreignAsset =
        new DenominatedBalance(JournalEntryFixture.MERCHANT_ID, "USDT", 6, BigInteger.ONE);
    for (var foreign : List.of(foreignMerchant, foreignAsset)) {
      assertThatThrownBy(
              () ->
                  MerchantBalance.aggregate(
                      JournalEntryFixture.MERCHANT_ID, "USDC", 6, List.of(foreign)))
          .isInstanceOf(LedgerInvariantViolation.class);
    }
  }

  @ParameterizedTest
  @CsvSource({"usdc,6", "USDC,-1", "USDC,78"})
  void malformedDenominationIsRejected(String asset, int decimals) {
    assertThatThrownBy(
            () ->
                new DenominatedBalance(
                    JournalEntryFixture.MERCHANT_ID, asset, decimals, BigInteger.ZERO))
        .isInstanceOf(LedgerInvariantViolation.class);
    assertThatThrownBy(
            () ->
                new MerchantBalance(
                    JournalEntryFixture.MERCHANT_ID, asset, decimals, BigInteger.ZERO))
        .isInstanceOf(LedgerInvariantViolation.class);
  }

  @ParameterizedTest
  @ValueSource(ints = {-1, 78})
  void invalidConfiguredPrecisionIsRejectedEvenWithoutPostings(int decimals) {
    assertThatThrownBy(
            () ->
                MerchantBalance.aggregate(
                    JournalEntryFixture.MERCHANT_ID, "USDC", decimals, List.of()))
        .isInstanceOf(LedgerInvariantViolation.class);
  }

  @Test
  void negativeLiabilityEvidenceIsRejectedRatherThanHiddenOrClamped() {
    assertThatThrownBy(
            () ->
                new DenominatedBalance(
                    JournalEntryFixture.MERCHANT_ID, "USDC", 6, BigInteger.ONE.negate()))
        .isInstanceOf(LedgerInvariantViolation.class);
    assertThatThrownBy(
            () ->
                new MerchantBalance(
                    JournalEntryFixture.MERCHANT_ID, "USDC", 6, BigInteger.ONE.negate()))
        .isInstanceOf(LedgerInvariantViolation.class);
  }

  private static DenominatedBalance net(int decimals, String units) {
    return new DenominatedBalance(
        JournalEntryFixture.MERCHANT_ID, "USDC", decimals, new BigInteger(units));
  }
}
