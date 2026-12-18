package com.tumipay.model.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.fixture.OnChainTransferFixture;
import org.junit.jupiter.api.Test;

class TransferChangeTest {

  @Test
  void shouldDistinguishNewReorganizationFromReplay() {
    var before = OnChainTransferFixture.transfer(12);
    var after = before.reorganize(before.facts(), before.lastEventAt().plusSeconds(1));

    assertThat(new TransferChange(before, after).becameReorganized()).isTrue();
    assertThat(new TransferChange(after, after).becameReorganized()).isFalse();
  }

  @Test
  void shouldRejectResurrectionOfTerminalIdentity() {
    var live = OnChainTransferFixture.transfer(12);
    var reorganized = live.reorganize(live.facts(), live.lastEventAt());

    assertThatThrownBy(() -> new TransferChange(reorganized, live))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void shouldRejectChangedOriginalFacts() {
    var before = OnChainTransferFixture.transfer(12);
    var other =
        OnChainTransfer.detected(
            OnChainTransferFixture.withAmount(before.facts(), "99000000"),
            12,
            before.lastEventAt());

    assertThatThrownBy(() -> new TransferChange(before, other))
        .isInstanceOf(DomainRuleViolation.class);
  }
}
