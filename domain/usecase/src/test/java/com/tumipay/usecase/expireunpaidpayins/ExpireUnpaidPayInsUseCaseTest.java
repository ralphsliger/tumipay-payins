package com.tumipay.usecase.expireunpaidpayins;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.tumipay.model.creation.gateways.CreationStore;
import com.tumipay.model.payin.PayIn;
import com.tumipay.model.payin.PayInChange;
import com.tumipay.model.payin.PayInState;
import com.tumipay.usecase.fixture.CreationFixture;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ExpireUnpaidPayInsUseCaseTest {

  private static final Instant AFTER_DEADLINE = Instant.parse("2026-12-18T13:00:00Z");

  @Mock private CreationStore creationStore;
  @Captor private ArgumentCaptor<Function<PayIn, PayInChange>> decisions;

  @Test
  void expiresEachOverdueOrderAtTheClockInstantInsideTheGuardedStoreCall() {
    when(creationStore.findExpiredUnpaid(20)).thenReturn(List.of(CreationFixture.PAY_IN_ID));

    useCase().execute(20);

    verify(creationStore).expireUnpaid(eq(CreationFixture.PAY_IN_ID), decisions.capture());
    PayInChange change = decisions.getValue().apply(CreationFixture.created());
    assertThat(change.payIn().state()).isEqualTo(PayInState.EXPIRED);
    assertThat(change.transitions().getFirst().changedAt()).isEqualTo(AFTER_DEADLINE);
    assertThat(change.journal()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 21})
  void rejectsBatchesOutsideTheBoundBeforeQuerying(int limit) {
    assertThatThrownBy(() -> useCase().execute(limit)).isInstanceOf(IllegalArgumentException.class);
    verifyNoInteractions(creationStore);
  }

  private ExpireUnpaidPayInsUseCase useCase() {
    return new ExpireUnpaidPayInsUseCase(
        creationStore, Clock.fixed(AFTER_DEADLINE, ZoneOffset.UTC));
  }
}
