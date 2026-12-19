package com.tumipay.notification;

import java.net.InetAddress;
import java.net.UnknownHostException;

@FunctionalInterface
public interface HostLookup {

  InetAddress[] lookup(String host) throws UnknownHostException;
}
