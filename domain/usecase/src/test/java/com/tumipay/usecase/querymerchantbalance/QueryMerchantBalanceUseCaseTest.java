package com.tumipay.usecase.querymerchantbalance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.tumipay.model.asset.gateways.AssetRegistry;
import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.ledger.BalanceByPrecision;
import com.tumipay.model.ledger.LedgerInvariantViolation;
import com.tumipay.model.ledger.MerchantBalance;
import com.tumipay.model.ledger.gateways.JournalQuery;
import com.tumipay.model.merchant.gateways.MerchantDirectory;
import java.math.BigInteger;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class QueryMerchantBalanceUseCaseTest {

  private static final UUID MERCHANT = UUID.fromString("11111111-1111-4111-8111-111111111111");

  @Mock private MerchantDirectory merchants;
  @Mock private AssetRegistry assets;
  @Mock private JournalQuery journal;
  private QueryMerchantBalanceUseCase useCase;

  @BeforeEach
  void setup() {
    useCase = new QueryMerchantBalanceUseCase(merchants, assets, journal);
  }

  @Test
  void rescalesEveryDenominationExactlyToTheMaximumRegisteredPrecision() {
    when(merchants.exists(MERCHANT)).thenReturn(true);
    when(assets.maximumDecimals("USDC")).thenReturn(OptionalInt.of(18));
    when(journal.findLiabilityNets(MERCHANT, "USDC"))
        .thenReturn(
            List.of(
                new BalanceByPrecision(MERCHANT, "USDC", 6, new BigInteger("1500000")),
                new BalanceByPrecision(MERCHANT, "USDC", 18, BigInteger.ONE)));

    MerchantBalance balance = useCase.balance(MERCHANT, "USDC");

    assertThat(balance.decimals()).isEqualTo(18);
    assertThat(balance.units()).isEqualTo(new BigInteger("1500000000000000001"));
  }

  @Test
  void merchantWithoutPostingsHasZeroAtTheRegisteredPrecision() {
    when(merchants.exists(MERCHANT)).thenReturn(true);
    when(assets.maximumDecimals("USDT")).thenReturn(OptionalInt.of(6));
    when(journal.findLiabilityNets(MERCHANT, "USDT")).thenReturn(List.of());

    MerchantBalance balance = useCase.balance(MERCHANT, "USDT");

    assertThat(balance.units()).isZero();
    assertThat(balance.decimals()).isEqualTo(6);
  }

  @Test
  void unknownMerchantIsRejectedBeforeReadingTheLedger() {
    when(merchants.exists(MERCHANT)).thenReturn(false);

    assertThatThrownBy(() -> useCase.balance(MERCHANT, "USDC"))
        .isInstanceOfSatisfying(
            ApplicationProblem.class,
            problem ->
                assertThat(problem.kind()).isEqualTo(ApplicationProblem.Kind.MERCHANT_NOT_FOUND));
    verifyNoInteractions(assets, journal);
  }

  @Test
  void unregisteredAssetIsNotFound() {
    when(merchants.exists(MERCHANT)).thenReturn(true);
    when(assets.maximumDecimals("DAI")).thenReturn(OptionalInt.empty());

    assertThatThrownBy(() -> useCase.balance(MERCHANT, "DAI"))
        .isInstanceOfSatisfying(
            ApplicationProblem.class,
            problem ->
                assertThat(problem.kind()).isEqualTo(ApplicationProblem.Kind.ASSET_NOT_FOUND));
    verifyNoInteractions(journal);
  }

  @Test
  void duplicatePrecisionGroupsAreALedgerInvariantViolation() {
    when(merchants.exists(MERCHANT)).thenReturn(true);
    when(assets.maximumDecimals("USDC")).thenReturn(OptionalInt.of(6));
    when(journal.findLiabilityNets(MERCHANT, "USDC"))
        .thenReturn(
            List.of(
                new BalanceByPrecision(MERCHANT, "USDC", 6, BigInteger.ONE),
                new BalanceByPrecision(MERCHANT, "USDC", 6, BigInteger.TWO)));

    assertThatThrownBy(() -> useCase.balance(MERCHANT, "USDC"))
        .isInstanceOf(LedgerInvariantViolation.class);
  }
}
