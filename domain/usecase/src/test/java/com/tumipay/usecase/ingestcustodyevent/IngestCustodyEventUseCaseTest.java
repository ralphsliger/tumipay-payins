package com.tumipay.usecase.ingestcustodyevent;

import static com.tumipay.usecase.fixture.CustodyEventFixture.PROCESSED_AT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.tumipay.model.asset.gateways.AssetRegistry;
import com.tumipay.model.custodyevent.CustodyEvent;
import com.tumipay.model.custodyevent.CustodyEventType;
import com.tumipay.model.custodyevent.CustodyReceipt;
import com.tumipay.model.custodyevent.ReceivedCustodyEvent;
import com.tumipay.model.custodyevent.gateways.CustodyEventRepository;
import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.usecase.fixture.CustodyEventFixture;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class IngestCustodyEventUseCaseTest {

  private static final byte[] BODY =
      "{\"event_id\":\"synthetic\"}".getBytes(StandardCharsets.UTF_8);
  private static final Instant RECEIVED_AT = PROCESSED_AT.plusNanos(1_234_567);

  @Mock private CustodyEventRepository repository;
  @Mock private AssetRegistry assets;
  @Captor private ArgumentCaptor<ReceivedCustodyEvent> received;

  private IngestCustodyEventUseCase useCase;

  @BeforeEach
  void createUseCase() {
    useCase =
        new IngestCustodyEventUseCase(
            repository, assets, Clock.fixed(RECEIVED_AT, ZoneOffset.UTC), "SIMULATED_CUSTODY");
  }

  @Test
  void acceptsObservationWithItsSingleMatchingActiveDeployment() {
    CustodyEvent event = observation(Optional.of("USDC"), Optional.empty(), PROCESSED_AT);
    CustodyReceipt receipt =
        new CustodyReceipt(
            CustodyEventFixture.RECEIPT_ID,
            event.eventId(),
            PROCESSED_AT,
            CustodyReceipt.Outcome.ACCEPTED);
    when(assets.findActiveDeployments("ETHEREUM"))
        .thenReturn(List.of(CustodyEventFixture.usdc(), CustodyEventFixture.usdt()));
    when(repository.accept(received.capture())).thenReturn(receipt);

    CustodyReceipt result = useCase.ingest(event, BODY);

    assertThat(result).isEqualTo(receipt);
    assertThat(received.getValue().deployment()).contains(CustodyEventFixture.usdc());
    assertThat(received.getValue().providerCode()).isEqualTo("SIMULATED_CUSTODY");
    assertThat(received.getValue().receivedAt()).isEqualTo(PROCESSED_AT.plusNanos(1_234_000));
    assertThat(received.getValue().body()).isEqualTo(BODY);
  }

  @Test
  void keepsObservationUnresolvedWhenAssetAndTokenDisagree() {
    CustodyEvent event =
        observation(
            Optional.of("USDC"),
            Optional.of(ChainAddress.evm("ETHEREUM", CustodyEventFixture.usdt().tokenIdentifier())),
            PROCESSED_AT);
    when(assets.findActiveDeployments("ETHEREUM"))
        .thenReturn(List.of(CustodyEventFixture.usdc(), CustodyEventFixture.usdt()));
    when(repository.accept(received.capture()))
        .thenReturn(
            new CustodyReceipt(
                CustodyEventFixture.RECEIPT_ID,
                event.eventId(),
                PROCESSED_AT,
                CustodyReceipt.Outcome.ACCEPTED));

    useCase.ingest(event, BODY);

    assertThat(received.getValue().deployment()).isEmpty();
  }

  @Test
  void resolvesObservationIdentifiedOnlyByTokenContract() {
    CustodyEvent event =
        observation(
            Optional.empty(),
            Optional.of(ChainAddress.evm("ETHEREUM", CustodyEventFixture.usdt().tokenIdentifier())),
            PROCESSED_AT);
    when(assets.findActiveDeployments("ETHEREUM"))
        .thenReturn(List.of(CustodyEventFixture.usdc(), CustodyEventFixture.usdt()));
    when(repository.accept(received.capture()))
        .thenReturn(
            new CustodyReceipt(
                CustodyEventFixture.RECEIPT_ID,
                event.eventId(),
                PROCESSED_AT,
                CustodyReceipt.Outcome.ACCEPTED));

    useCase.ingest(event, BODY);

    assertThat(received.getValue().deployment()).contains(CustodyEventFixture.usdt());
  }

  @Test
  void rejectsObservationEmittedTooFarInTheFuture() {
    CustodyEvent event =
        observation(Optional.of("USDC"), Optional.empty(), RECEIVED_AT.plusSeconds(61));

    assertThatThrownBy(() -> useCase.ingest(event, BODY)).isInstanceOf(DomainRuleViolation.class);
    verifyNoInteractions(repository);
  }

  @Test
  void acceptsObservationAtTheFutureSkewBoundary() {
    CustodyEvent event =
        observation(Optional.of("USDC"), Optional.empty(), PROCESSED_AT.plusSeconds(60));
    when(assets.findActiveDeployments("ETHEREUM")).thenReturn(List.of());
    when(repository.accept(received.capture()))
        .thenReturn(
            new CustodyReceipt(
                CustodyEventFixture.RECEIPT_ID,
                event.eventId(),
                PROCESSED_AT,
                CustodyReceipt.Outcome.ACCEPTED));

    useCase.ingest(event, BODY);

    verify(repository).accept(received.getValue());
    assertThat(received.getValue().deployment()).isEmpty();
  }

  private static CustodyEvent observation(
      Optional<String> asset, Optional<ChainAddress> token, Instant eventAt) {
    return new CustodyEvent(
        "synthetic-event-001",
        CustodyEventType.TRANSFER_DETECTED,
        CustodyEventFixture.identity(),
        ChainAddress.evm("ETHEREUM", "0x" + "1".repeat(40)),
        ChainAddress.evm("ETHEREUM", CustodyEventFixture.DEPOSIT),
        asset,
        token,
        MinorUnits.parse("100000000"),
        100,
        1,
        CustodyEventFixture.OCCURRED_AT,
        eventAt);
  }
}
