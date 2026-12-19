package com.tumipay.usecase.recoverdepositallocations;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.tumipay.model.creation.gateways.CreationStore;
import com.tumipay.usecase.allocatedepositaddress.AllocateDepositAddressUseCase;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class RecoverDepositAllocationsUseCaseTest {

  private static final UUID FIRST = UUID.fromString("22222222-2222-4222-8222-222222222222");
  private static final UUID SECOND = UUID.fromString("33333333-3333-4333-8333-333333333333");

  @Mock private CreationStore creationStore;
  @Mock private AllocateDepositAddressUseCase allocateDepositAddressUseCase;

  @Test
  void retriesEveryDueAllocationInTheOrderTheStoreReturnsThem() {
    when(creationStore.findDueAllocations(20)).thenReturn(List.of(FIRST, SECOND));

    useCase().execute(20);

    InOrder order = inOrder(allocateDepositAddressUseCase);
    order.verify(allocateDepositAddressUseCase).execute(FIRST);
    order.verify(allocateDepositAddressUseCase).execute(SECOND);
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 21})
  void rejectsBatchesOutsideTheBoundBeforeQuerying(int limit) {
    assertThatThrownBy(() -> useCase().execute(limit)).isInstanceOf(IllegalArgumentException.class);
    verifyNoInteractions(creationStore, allocateDepositAddressUseCase);
  }

  private RecoverDepositAllocationsUseCase useCase() {
    return new RecoverDepositAllocationsUseCase(creationStore, allocateDepositAddressUseCase);
  }
}
