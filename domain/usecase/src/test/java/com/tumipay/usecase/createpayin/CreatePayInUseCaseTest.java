package com.tumipay.usecase.createpayin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.tumipay.model.asset.gateways.AssetRegistry;
import com.tumipay.model.creation.AllocationClaim;
import com.tumipay.model.creation.AllocationLease;
import com.tumipay.model.creation.CreationOutcome;
import com.tumipay.model.creation.CreationRecord;
import com.tumipay.model.creation.NewPayIn;
import com.tumipay.model.creation.gateways.CreationStore;
import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.merchant.gateways.MerchantDirectory;
import com.tumipay.model.merchant.gateways.WebhookDestinations;
import com.tumipay.model.payin.AddressAllocation;
import com.tumipay.model.payin.gateways.CustodyProvider;
import com.tumipay.usecase.allocatedepositaddress.AllocateDepositAddressUseCase;
import com.tumipay.usecase.fixture.CreationFixture;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CreatePayInUseCaseTest {

  @Mock private CreationStore store;
  @Mock private AssetRegistry assets;
  @Mock private MerchantDirectory merchants;
  @Mock private WebhookDestinations destinations;
  @Mock private CustodyProvider provider;
  @Captor private ArgumentCaptor<NewPayIn> orders;

  @Test
  void replayUsesOriginalContextBeforeConsultingCurrentRegistryOrDefaults() {
    CreationRecord original = record(CreationRecord.Status.ALLOCATED);
    when(store.find(CreationFixture.MERCHANT_ID, "key")).thenReturn(Optional.of(original));

    CreationOutcome outcome = useCase(60).execute(CreationFixture.details(), "key");

    assertThat(outcome.status()).isEqualTo(CreationOutcome.Status.ALLOCATED);
    assertThat(outcome.payInId()).isEqualTo(CreationFixture.PAY_IN_ID);
    verifyNoInteractions(assets, merchants, destinations, provider);
  }

  @Test
  void changedOriginalPayloadIsRejectedWithoutProviderOrMutableValidation() {
    CreationRecord original =
        new CreationRecord(
            CreationFixture.PAY_IN_ID, "different", 1, 30, CreationRecord.Status.ALLOCATED);
    when(store.find(CreationFixture.MERCHANT_ID, "key")).thenReturn(Optional.of(original));

    assertThatThrownBy(() -> useCase(30).execute(CreationFixture.details(), "key"))
        .isInstanceOf(ApplicationProblem.class)
        .extracting(problem -> ((ApplicationProblem) problem).kind())
        .isEqualTo(ApplicationProblem.Kind.IDEMPOTENCY_CONFLICT);
    verifyNoInteractions(assets, merchants, destinations, provider);
  }

  @Test
  void creationIsReservedAndClaimedBeforeCustodyIsInvoked() {
    AllocationLease lease =
        new AllocationLease(
            CreationFixture.PAY_IN_ID,
            CreationFixture.MERCHANT_ID,
            CreationFixture.asset().deployment(),
            1,
            1);
    CreationOutcome temporary =
        new CreationOutcome(CreationFixture.PAY_IN_ID, CreationOutcome.Status.RETRYABLE, 1);
    when(store.find(CreationFixture.MERCHANT_ID, "key")).thenReturn(Optional.empty());
    when(merchants.exists(CreationFixture.MERCHANT_ID)).thenReturn(true);
    when(assets.findEnabled("USDC", "ETHEREUM")).thenReturn(Optional.of(CreationFixture.asset()));
    when(store.reserve(orders.capture())).thenReturn(record(CreationRecord.Status.PENDING));
    when(store.claim(CreationFixture.PAY_IN_ID)).thenReturn(new AllocationClaim.Acquired(lease));
    when(provider.allocateDepositAddress(lease.payInId(), lease.merchantId(), lease.deployment()))
        .thenReturn(new AddressAllocation.RetryableFailure());
    when(store.retryAllocation(lease)).thenReturn(temporary);

    assertThat(useCase(30).execute(CreationFixture.details(), "key")).isEqualTo(temporary);

    NewPayIn saved = orders.getValue();
    assertThat(saved.creation().payIn().terms().createdAt()).isEqualTo(CreationFixture.CREATED_AT);
    assertThat(saved.creation().payIn().terms().expiresAt())
        .isEqualTo(CreationFixture.CREATED_AT.plusSeconds(1800));
    assertThat(saved.fingerprint())
        .isEqualTo(CreationFingerprint.calculate(CreationFixture.details(), 30));
    InOrder sequence = inOrder(store, provider);
    sequence.verify(store).find(CreationFixture.MERCHANT_ID, "key");
    sequence.verify(store).reserve(saved);
    sequence.verify(store).claim(CreationFixture.PAY_IN_ID);
    sequence
        .verify(provider)
        .allocateDepositAddress(lease.payInId(), lease.merchantId(), lease.deployment());
    sequence.verify(store).retryAllocation(lease);
  }

  @Test
  void unknownMerchantCannotReachAllocationOrAssetPolicy() {
    when(store.find(CreationFixture.MERCHANT_ID, "key")).thenReturn(Optional.empty());
    when(merchants.exists(CreationFixture.MERCHANT_ID)).thenReturn(false);

    assertThatThrownBy(() -> useCase(30).execute(CreationFixture.details(), "key"))
        .isInstanceOf(ApplicationProblem.class)
        .hasMessage("MERCHANT_NOT_FOUND");
    verifyNoInteractions(assets, destinations, provider);
  }

  private CreationRecord record(CreationRecord.Status status) {
    return new CreationRecord(
        CreationFixture.PAY_IN_ID,
        CreationFingerprint.calculate(CreationFixture.details(), 30),
        1,
        30,
        status);
  }

  private CreatePayInUseCase useCase(int defaultMinutes) {
    Clock clock = Clock.fixed(CreationFixture.CREATED_AT, ZoneOffset.UTC);
    return new CreatePayInUseCase(
        store,
        assets,
        merchants,
        destinations,
        new AllocateDepositAddressUseCase(store, provider, clock),
        clock,
        () -> CreationFixture.PAY_IN_ID,
        defaultMinutes);
  }
}
