package com.tumipay.notification.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.notification.exception.NonPublicDestination;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PublicAddressResolverTest {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "0.0.0.0",
        "10.1.2.3",
        "100.64.0.1",
        "127.0.0.1",
        "169.254.169.254",
        "172.16.0.1",
        "172.31.255.255",
        "192.0.0.8",
        "192.0.2.1",
        "192.168.1.1",
        "198.18.0.1",
        "198.51.100.7",
        "203.0.113.9",
        "224.0.0.1",
        "240.0.0.1",
        "255.255.255.255",
        "::",
        "::1",
        "::7f00:1",
        "::ffff:127.0.0.1",
        "::ffff:10.0.0.1",
        "64:ff9b::a00:1",
        "100::1",
        "2001:db8::1",
        "2002:a00:1::",
        "fc00::1",
        "fd12:3456::1",
        "fe80::1",
        "fec0::1",
        "ff02::1"
      })
  void nonPublicAddressesAreRejected(String literal) throws UnknownHostException {
    InetAddress address = InetAddress.getByName(literal);
    PublicAddressResolver resolver =
        new PublicAddressResolver(host -> new InetAddress[] {address}, Set.of());

    assertThat(PublicAddressResolver.isPublic(address)).isFalse();
    assertThatThrownBy(() -> resolver.resolve("merchant.example.com"))
        .isInstanceOf(NonPublicDestination.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"8.8.8.8", "1.1.1.1", "172.32.0.1", "100.128.0.1", "2606:4700::1111"})
  void publicAddressesAreUsedForTheConnection(String literal) throws UnknownHostException {
    InetAddress address = InetAddress.getByName(literal);
    PublicAddressResolver resolver =
        new PublicAddressResolver(host -> new InetAddress[] {address}, Set.of());

    assertThat(resolver.resolve("merchant.example.com")).containsExactly(address);
  }

  @Test
  void oneNonPublicAnswerAmongPublicOnesRejectsTheHost() throws UnknownHostException {
    InetAddress[] answers = {InetAddress.getByName("8.8.8.8"), InetAddress.getByName("10.0.0.5")};
    PublicAddressResolver resolver = new PublicAddressResolver(host -> answers, Set.of());

    assertThatThrownBy(() -> resolver.resolve("merchant.example.com"))
        .isInstanceOf(NonPublicDestination.class);
  }

  @Test
  void onlyTheExactSimulationHostMayResolvePrivately() throws UnknownHostException {
    InetAddress receiver = InetAddress.getByName("172.20.0.5");
    PublicAddressResolver resolver =
        new PublicAddressResolver(
            host -> new InetAddress[] {receiver}, Set.of("merchant-receiver"));

    assertThat(resolver.resolve("MERCHANT-RECEIVER")).containsExactly(receiver);
    assertThatThrownBy(() -> resolver.resolve("other-receiver"))
        .isInstanceOf(NonPublicDestination.class);
    assertThat(resolver.resolveCanonicalHostname("merchant-receiver"))
        .isEqualTo("merchant-receiver");
  }

  @Test
  void emptyResolutionIsRejected() {
    PublicAddressResolver resolver =
        new PublicAddressResolver(host -> new InetAddress[0], Set.of());

    assertThatThrownBy(() -> resolver.resolve("merchant.example.com"))
        .isInstanceOf(NonPublicDestination.class);
  }
}
