package com.tumipay.model.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.fixture.OnChainTransferFixture;
import org.junit.jupiter.api.Test;

class TransferChangeTest {

  @Test
  void shouldDistinguishNewReorganizationFromReplay() {
    OnChainTransfer before = OnChainTransferFixture.transfer(12);
    OnChainTransfer after = before.reorganize(before.facts(), before.lastEventAt().plusSeconds(1));

    assertThat(new TransferChange(before, after).becameReorganized()).isTrue();
    assertThat(new TransferChange(after, after).becameReorganized()).isFalse();
  }

  @Test
  void shouldRejectResurrectionOfTerminalIdentity() {
    OnChainTransfer live = OnChainTransferFixture.transfer(12);
    OnChainTransfer reorganized = live.reorganize(live.facts(), live.lastEventAt());

    assertThatThrownBy(() -> new TransferChange(reorganized, live))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void shouldRejectChangedOriginalFacts() {
    OnChainTransfer before = OnChainTransferFixture.transfer(12);
    OnChainTransfer other =
        OnChainTransfer.detected(
            OnChainTransferFixture.withAmount(before.facts(), "99000000"),
            12,
            before.lastEventAt());

    assertThatThrownBy(() -> new TransferChange(before, other))
        .isInstanceOf(DomainRuleViolation.class);
  }
}
