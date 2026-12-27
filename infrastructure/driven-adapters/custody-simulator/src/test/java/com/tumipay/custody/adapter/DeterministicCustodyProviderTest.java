package com.tumipay.custody.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import com.tumipay.custody.adapter.DeterministicCustodyProvider.Mode;
import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.payin.AddressAllocation;
import com.tumipay.model.payin.DepositAddress;
import com.tumipay.model.transfer.ChainAddress;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class DeterministicCustodyProviderTest {

  private static final UUID MERCHANT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
  private static final UUID PAY_IN_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
  private static final UUID OTHER_PAY_IN_ID =
      UUID.fromString("33333333-3333-4333-8333-333333333333");
  private static final UUID MIXED_PERMANENT_ID = new UUID(0, 1);
  private static final UUID MIXED_SUCCESS_ID = new UUID(0, 2);
  private static final UUID MIXED_TEMPORARY_ID = new UUID(0, 3);
  private static final AssetDeployment USDC_ETHEREUM =
      deployment(
          "00000000-0000-4000-8000-000000000001",
          "USDC",
          "ETHEREUM",
          "0x0000000000000000000000000000000000000001");
  private static final AssetDeployment USDT_ETHEREUM =
      deployment(
          "00000000-0000-4000-8000-000000000002",
          "USDT",
          "ETHEREUM",
          "0x0000000000000000000000000000000000000002");
  private static final AssetDeployment USDC_POLYGON =
      deployment(
          "00000000-0000-4000-8000-000000000003",
          "USDC",
          "POLYGON",
          "0x0000000000000000000000000000000000000003");
  private static final AssetDeployment USDT_POLYGON =
      deployment(
          "00000000-0000-4000-8000-000000000004",
          "USDT",
          "POLYGON",
          "0x0000000000000000000000000000000000000004");

  @ParameterizedTest
  @MethodSource("supportedDeployments")
  void allocatesStableCanonicalDestinationAcrossRepeatedAndReconstructedInstances(
      AssetDeployment deployment) {
    DeterministicCustodyProvider provider = new DeterministicCustodyProvider(Mode.SUCCESS);
    DeterministicCustodyProvider reconstructed = new DeterministicCustodyProvider(Mode.SUCCESS);

    AddressAllocation result = provider.allocateDepositAddress(PAY_IN_ID, MERCHANT_ID, deployment);

    assertThat(result).isInstanceOf(AddressAllocation.Allocated.class);
    AddressAllocation.Allocated allocated = (AddressAllocation.Allocated) result;
    assertThat(allocated.address().payInId()).isEqualTo(PAY_IN_ID);
    assertThat(allocated.address().providerCode()).isEqualTo("SIMULATED_CUSTODY");
    assertThat(allocated.address().address().networkCode()).isEqualTo(deployment.networkCode());
    assertThat(allocated.address().address().value()).matches("0x[0-9a-f]{40}");
    assertThat(provider.allocateDepositAddress(PAY_IN_ID, MERCHANT_ID, deployment))
        .isEqualTo(result);
    assertThat(reconstructed.allocateDepositAddress(PAY_IN_ID, MERCHANT_ID, deployment))
        .isEqualTo(result);
  }

  @ParameterizedTest
  @CsvSource({
    "ETHEREUM, 0xeb8273fc8a0f7f97c67c234a902c5659a13df7df",
    "POLYGON, 0xbc6787457fa13c85028cc7876f7956be4641e13c"
  })
  void preservesKnownAddressVectorsAcrossSupportedNetworks(String network, String expectedAddress) {
    AssetDeployment deployment = USDC_ETHEREUM;
    if (network.equals("POLYGON")) {
      deployment = USDC_POLYGON;
    }
    DeterministicCustodyProvider provider = new DeterministicCustodyProvider(Mode.SUCCESS);

    assertThat(provider.allocateDepositAddress(PAY_IN_ID, MERCHANT_ID, deployment))
        .isEqualTo(
            new AddressAllocation.Allocated(
                new DepositAddress(
                    PAY_IN_ID, "SIMULATED_CUSTODY", ChainAddress.evm(network, expectedAddress))));
  }

  @ParameterizedTest
  @MethodSource("supportedDeployments")
  void separatesDestinationsForDifferentPayInIdentities(AssetDeployment deployment) {
    DeterministicCustodyProvider provider = new DeterministicCustodyProvider(Mode.SUCCESS);
    AddressAllocation.Allocated first =
        (AddressAllocation.Allocated)
            provider.allocateDepositAddress(PAY_IN_ID, MERCHANT_ID, deployment);
    AddressAllocation.Allocated second =
        (AddressAllocation.Allocated)
            provider.allocateDepositAddress(OTHER_PAY_IN_ID, MERCHANT_ID, deployment);

    assertThat(second.address().address().value()).isNotEqualTo(first.address().address().value());
    assertThat(second.address().payInId()).isEqualTo(OTHER_PAY_IN_ID);
  }

  @Test
  void keepsAddressIdentityIndependentOfTokenDeployment() {
    DeterministicCustodyProvider provider = new DeterministicCustodyProvider(Mode.SUCCESS);

    assertThat(provider.allocateDepositAddress(PAY_IN_ID, MERCHANT_ID, USDC_ETHEREUM))
        .isEqualTo(provider.allocateDepositAddress(PAY_IN_ID, MERCHANT_ID, USDT_ETHEREUM));
    assertThat(provider.allocateDepositAddress(PAY_IN_ID, MERCHANT_ID, USDC_POLYGON))
        .isEqualTo(provider.allocateDepositAddress(PAY_IN_ID, MERCHANT_ID, USDT_POLYGON));
  }

  @Test
  void returnsExplicitFailureOutcomesWithoutChangingRecoveredDestination() {
    DeterministicCustodyProvider temporary =
        new DeterministicCustodyProvider(Mode.TEMPORARY_FAILURE);
    DeterministicCustodyProvider permanent =
        new DeterministicCustodyProvider(Mode.PERMANENT_FAILURE);
    DeterministicCustodyProvider success = new DeterministicCustodyProvider(Mode.SUCCESS);
    AddressAllocation original =
        success.allocateDepositAddress(PAY_IN_ID, MERCHANT_ID, USDC_ETHEREUM);

    assertThat(temporary.allocateDepositAddress(PAY_IN_ID, MERCHANT_ID, USDC_ETHEREUM))
        .isEqualTo(new AddressAllocation.RetryableFailure());
    assertThat(temporary.allocateDepositAddress(PAY_IN_ID, MERCHANT_ID, USDC_ETHEREUM))
        .isEqualTo(new AddressAllocation.RetryableFailure());
    assertThat(permanent.allocateDepositAddress(PAY_IN_ID, MERCHANT_ID, USDC_ETHEREUM))
        .isEqualTo(new AddressAllocation.PermanentFailure());
    assertThat(
            new DeterministicCustodyProvider(Mode.SUCCESS)
                .allocateDepositAddress(PAY_IN_ID, MERCHANT_ID, USDC_ETHEREUM))
        .isEqualTo(original);
  }

  @Test
  void mixedModeAllocatesTheSameDestinationAsSuccessMode() {
    DeterministicCustodyProvider mixed = new DeterministicCustodyProvider(Mode.MIXED);
    AddressAllocation expected = successfulAllocation(MIXED_SUCCESS_ID);

    assertThat(mixed.allocateDepositAddress(MIXED_SUCCESS_ID, MERCHANT_ID, USDC_ETHEREUM))
        .isEqualTo(expected);
    assertThat(mixed.allocateDepositAddress(MIXED_SUCCESS_ID, MERCHANT_ID, USDC_ETHEREUM))
        .isEqualTo(expected);
  }

  @Test
  void mixedModeRecoversATemporaryFailureOnTheNextRequest() {
    DeterministicCustodyProvider mixed = new DeterministicCustodyProvider(Mode.MIXED);

    assertThat(mixed.allocateDepositAddress(MIXED_TEMPORARY_ID, MERCHANT_ID, USDC_ETHEREUM))
        .isEqualTo(new AddressAllocation.RetryableFailure());
    assertThat(mixed.allocateDepositAddress(MIXED_TEMPORARY_ID, MERCHANT_ID, USDC_ETHEREUM))
        .isEqualTo(successfulAllocation(MIXED_TEMPORARY_ID));
  }

  @Test
  void mixedModeRepeatsAPermanentFailure() {
    DeterministicCustodyProvider mixed = new DeterministicCustodyProvider(Mode.MIXED);

    assertThat(mixed.allocateDepositAddress(MIXED_PERMANENT_ID, MERCHANT_ID, USDC_ETHEREUM))
        .isEqualTo(new AddressAllocation.PermanentFailure());
    assertThat(mixed.allocateDepositAddress(MIXED_PERMANENT_ID, MERCHANT_ID, USDC_ETHEREUM))
        .isEqualTo(new AddressAllocation.PermanentFailure());
  }

  @Test
  void mixedModeKeepsFailuresNearTheirDocumentedShare() {
    DeterministicCustodyProvider mixed = new DeterministicCustodyProvider(Mode.MIXED);
    int temporary = 0;
    int permanent = 0;
    for (int index = 1; index <= 1000; index++) {
      AddressAllocation result =
          mixed.allocateDepositAddress(new UUID(0, index), MERCHANT_ID, USDC_ETHEREUM);
      if (result instanceof AddressAllocation.RetryableFailure) {
        temporary++;
      }
      if (result instanceof AddressAllocation.PermanentFailure) {
        permanent++;
      }
    }

    assertThat(temporary).isBetween(70, 130);
    assertThat(permanent).isBetween(70, 130);
  }

  @ParameterizedTest
  @EnumSource(Mode.class)
  void rejectsMissingRequestContextInEveryMode(Mode mode) {
    DeterministicCustodyProvider provider = new DeterministicCustodyProvider(mode);

    assertThatNullPointerException()
        .isThrownBy(() -> provider.allocateDepositAddress(null, MERCHANT_ID, USDC_ETHEREUM));
    assertThatNullPointerException()
        .isThrownBy(() -> provider.allocateDepositAddress(PAY_IN_ID, null, USDC_ETHEREUM));
    assertThatNullPointerException()
        .isThrownBy(() -> provider.allocateDepositAddress(PAY_IN_ID, MERCHANT_ID, null));
  }

  @Test
  void rejectsMissingOperatorMode() {
    assertThatNullPointerException().isThrownBy(() -> new DeterministicCustodyProvider(null));
  }

  private static AddressAllocation successfulAllocation(UUID payInId) {
    return new DeterministicCustodyProvider(Mode.SUCCESS)
        .allocateDepositAddress(payInId, MERCHANT_ID, USDC_ETHEREUM);
  }

  private static List<AssetDeployment> supportedDeployments() {
    return List.of(USDC_ETHEREUM, USDT_ETHEREUM, USDC_POLYGON, USDT_POLYGON);
  }

  private static AssetDeployment deployment(
      String id, String assetCode, String networkCode, String tokenIdentifier) {
    return new AssetDeployment(
        UUID.fromString(id),
        assetCode,
        networkCode,
        tokenIdentifier,
        1,
        6,
        new MinorUnits(MinorUnits.MAX_VALUE));
  }
}
