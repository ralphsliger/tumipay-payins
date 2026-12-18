package com.tumipay.model.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.exception.DomainRuleViolation;
import org.junit.jupiter.api.Test;

class TransferIdentityTest {

  @Test
  void shouldCanonicalizeSupportedEvmReferences() {
    TransferIdentity upper = TransferIdentity.evm("ETHEREUM", "0X" + "A".repeat(64), 0);
    TransferIdentity lower = TransferIdentity.evm("ETHEREUM", "0x" + "a".repeat(64), 0);

    assertThat(upper).isEqualTo(lower);
    assertThat(ChainAddress.evm("ETHEREUM", "0X" + "B".repeat(40)))
        .isEqualTo(ChainAddress.evm("ETHEREUM", "0x" + "b".repeat(40)));
  }

  @Test
  void shouldScopeIdentityToNetworkAndEventIndex() {
    String hash = "0x" + "a".repeat(64);

    assertThat(TransferIdentity.evm("ETHEREUM", hash, 0))
        .isNotEqualTo(TransferIdentity.evm("POLYGON", hash, 0))
        .isNotEqualTo(TransferIdentity.evm("ETHEREUM", hash, 1));
  }

  @Test
  void shouldPreserveOpaqueCanonicalReferencesForOtherNetworkAdapters() {
    assertThat(
            new TransferIdentity("ANOTHER_NETWORK", "AbCdSensitiveReference", 1).transactionHash())
        .isEqualTo("AbCdSensitiveReference");
  }

  @Test
  void shouldRejectMalformedEvmReferencesAndNegativeIndexes() {
    assertThatThrownBy(() -> TransferIdentity.evm("ETHEREUM", "0x1234", 0))
        .isInstanceOf(DomainRuleViolation.class);
    assertThatThrownBy(() -> TransferIdentity.evm("ETHEREUM", "0x" + "a".repeat(64), -1))
        .isInstanceOf(DomainRuleViolation.class);
    assertThatThrownBy(() -> ChainAddress.evm("ETHEREUM", "not-an-address"))
        .isInstanceOf(DomainRuleViolation.class);
  }
}
