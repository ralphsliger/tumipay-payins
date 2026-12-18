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
    MerchantBalance balance =
        MerchantBalance.aggregate(JournalEntryFixture.MERCHANT_ID, "USDC", 6, List.of());

    assertThat(balance.units()).isZero();
    assertThat(balance.decimals()).isEqualTo(6);
  }

  @Test
  void differingNetworkDenominationsAreRescaledExactlyWithoutConversion() {
    BalanceByPrecision sixDecimals = net(6, "100000000");
    BalanceByPrecision eighteenDecimals = net(18, "2000000000000000000");
    MerchantBalance balance =
        MerchantBalance.aggregate(
            JournalEntryFixture.MERCHANT_ID, "USDC", 18, List.of(sixDecimals, eighteenDecimals));

    assertThat(balance.units()).isEqualTo(new BigInteger("102000000000000000000"));
    assertThat(balance.decimals()).isEqualTo(18);
    assertThat(balance.merchantId()).isEqualTo(JournalEntryFixture.MERCHANT_ID);
    assertThat(balance.assetCode()).isEqualTo("USDC");
  }

  @Test
  void configuredPrecisionAboveEveryPostingPreservesSmallestUnitsExactly() {
    MerchantBalance balance =
        MerchantBalance.aggregate(
            JournalEntryFixture.MERCHANT_ID, "USDC", 77, List.of(net(0, "1"), net(6, "1")));

    BigInteger wholeUnit = BigInteger.TEN.pow(77);
    BigInteger millionthUnit = BigInteger.TEN.pow(71);
    assertThat(balance.decimals()).isEqualTo(77);
    assertThat(balance.units()).isEqualTo(wholeUnit.add(millionthUnit));
  }

  @Test
  void precisionGroupOrderDoesNotChangeTheExactBalance() {
    BalanceByPrecision sixDecimals = net(6, "123456789");
    BalanceByPrecision eighteenDecimals = net(18, "1");
    MerchantBalance forward =
        MerchantBalance.aggregate(
            JournalEntryFixture.MERCHANT_ID, "USDC", 6, List.of(sixDecimals, eighteenDecimals));
    MerchantBalance reversed =
        MerchantBalance.aggregate(
            JournalEntryFixture.MERCHANT_ID, "USDC", 6, List.of(eighteenDecimals, sixDecimals));

    assertThat(forward).isEqualTo(reversed);
    assertThat(forward.units()).isEqualTo(new BigInteger("123456789000000000001"));
  }

  @Test
  void historicalHigherPrecisionIsNeverRoundedDown() {
    MerchantBalance balance =
        MerchantBalance.aggregate(
            JournalEntryFixture.MERCHANT_ID, "USDC", 6, List.of(net(18, "1")));

    assertThat(balance.decimals()).isEqualTo(18);
    assertThat(balance.units()).isEqualTo(BigInteger.ONE);
  }

  @Test
  void aggregateBalanceIsNotLimitedToOneTransferUint256() {
    BigInteger largerThanTransfer = MinorUnits.MAX_VALUE.multiply(BigInteger.TWO);
    MerchantBalance balance =
        MerchantBalance.aggregate(
            JournalEntryFixture.MERCHANT_ID,
            "USDC",
            6,
            List.of(
                new BalanceByPrecision(
                    JournalEntryFixture.MERCHANT_ID, "USDC", 6, largerThanTransfer)));

    assertThat(balance.units()).isEqualTo(largerThanTransfer);
    assertThat(balance.units()).isGreaterThan(MinorUnits.MAX_VALUE);
  }

  @Test
  void originalAndInverseLiabilityPostingsNetToZero() {
    JournalEntry original = JournalEntryFixture.settlement();
    JournalEntry reversal =
        original.reverse(JournalEntryFixture.REVERSAL_ID, original.recordedAt());
    BigInteger net =
        List.of(original, reversal).stream()
            .flatMap(entry -> entry.postings().stream())
            .filter(posting -> posting.account().type() == AccountType.MERCHANT_LIABILITY)
            .map(
                posting ->
                    posting.side() == PostingSide.CREDIT
                        ? posting.amount().value()
                        : posting.amount().value().negate())
            .reduce(BigInteger.ZERO, BigInteger::add);
    MerchantBalance balance =
        MerchantBalance.aggregate(
            JournalEntryFixture.MERCHANT_ID,
            "USDC",
            6,
            List.of(new BalanceByPrecision(JournalEntryFixture.MERCHANT_ID, "USDC", 6, net)));

    assertThat(balance.units()).isZero();
    assertThat(original.postings()).isEqualTo(JournalEntryFixture.postings());
  }

  @Test
  void allSeventyEightPrecisionGroupsRemainExactAndBounded() {
    List<BalanceByPrecision> groups =
        IntStream.rangeClosed(0, 77).mapToObj(decimals -> net(decimals, "1")).toList();
    MerchantBalance balance =
        MerchantBalance.aggregate(JournalEntryFixture.MERCHANT_ID, "USDC", 6, groups);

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
    BalanceByPrecision foreignMerchant =
        new BalanceByPrecision(
            UUID.fromString("77777777-7777-4777-8777-777777777777"), "USDC", 6, BigInteger.ONE);
    BalanceByPrecision foreignAsset =
        new BalanceByPrecision(JournalEntryFixture.MERCHANT_ID, "USDT", 6, BigInteger.ONE);
    for (BalanceByPrecision foreign : List.of(foreignMerchant, foreignAsset)) {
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
                new BalanceByPrecision(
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
                new BalanceByPrecision(
                    JournalEntryFixture.MERCHANT_ID, "USDC", 6, BigInteger.ONE.negate()))
        .isInstanceOf(LedgerInvariantViolation.class);
    assertThatThrownBy(
            () ->
                new MerchantBalance(
                    JournalEntryFixture.MERCHANT_ID, "USDC", 6, BigInteger.ONE.negate()))
        .isInstanceOf(LedgerInvariantViolation.class);
  }

  private static BalanceByPrecision net(int decimals, String units) {
    return new BalanceByPrecision(
        JournalEntryFixture.MERCHANT_ID, "USDC", decimals, new BigInteger(units));
  }
}
