package com.tumipay.notification.security;

import com.tumipay.notification.exception.NonPublicDestination;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.apache.hc.client5.http.DnsResolver;

public final class PublicAddressResolver implements DnsResolver {

  private static final List<Block> NON_PUBLIC =
      List.of(
          Block.of("0.0.0.0", 8),
          Block.of("10.0.0.0", 8),
          Block.of("100.64.0.0", 10),
          Block.of("127.0.0.0", 8),
          Block.of("169.254.0.0", 16),
          Block.of("172.16.0.0", 12),
          Block.of("192.0.0.0", 24),
          Block.of("192.0.2.0", 24),
          Block.of("192.88.99.0", 24),
          Block.of("192.168.0.0", 16),
          Block.of("198.18.0.0", 15),
          Block.of("198.51.100.0", 24),
          Block.of("203.0.113.0", 24),
          Block.of("224.0.0.0", 3),
          Block.of("::", 96),
          Block.of("64:ff9b::", 96),
          Block.of("64:ff9b:1::", 48),
          Block.of("100::", 64),
          Block.of("2001::", 23),
          Block.of("2001:db8::", 32),
          Block.of("2002::", 16),
          Block.of("fc00::", 7),
          Block.of("fe80::", 10),
          Block.of("fec0::", 10),
          Block.of("ff00::", 8));

  private final HostLookup lookup;
  private final Set<String> simulationHosts;

  public PublicAddressResolver(HostLookup lookup, Set<String> simulationHosts) {
    this.lookup = lookup;
    this.simulationHosts = Set.copyOf(simulationHosts);
  }

  @Override
  public InetAddress[] resolve(String host) throws UnknownHostException {
    InetAddress[] addresses = lookup.lookup(host);
    if (simulationHosts.contains(host.toLowerCase(Locale.ROOT))) {
      return addresses;
    }
    if (addresses.length == 0) {
      throw new NonPublicDestination();
    }
    for (InetAddress address : addresses) {
      if (!isPublic(address)) {
        throw new NonPublicDestination();
      }
    }
    return addresses;
  }

  @Override
  public String resolveCanonicalHostname(String host) {
    return host;
  }

  public static boolean isPublic(InetAddress address) {
    byte[] bytes = address.getAddress();
    for (Block block : NON_PUBLIC) {
      if (block.contains(bytes)) {
        return false;
      }
    }
    return true;
  }

  private record Block(byte[] prefix, int length) {

    private static Block of(String literal, int length) {
      try {
        return new Block(InetAddress.getByName(literal).getAddress(), length);
      } catch (UnknownHostException exception) {
        throw new IllegalStateException("Invalid address block literal", exception);
      }
    }

    private boolean contains(byte[] address) {
      if (address.length != prefix.length) {
        return false;
      }
      int fullBytes = length / 8;
      for (int index = 0; index < fullBytes; index++) {
        if (address[index] != prefix[index]) {
          return false;
        }
      }
      int remainingBits = length % 8;
      if (remainingBits == 0) {
        return true;
      }
      int mask = (0xFF << (8 - remainingBits)) & 0xFF;
      return (address[fullBytes] & mask) == (prefix[fullBytes] & mask);
    }
  }
}
