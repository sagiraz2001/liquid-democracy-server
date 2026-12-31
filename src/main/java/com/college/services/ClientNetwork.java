package com.college.services;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.HexFormat;

/** Turns a client address into the key that rate limits are counted by. */
final class ClientNetwork {

    private static final int IPV6_NETWORK_BYTES = 8;

    private ClientNetwork() {
    }

    /**
     * One IPv6 customer controls a whole /64 network, about 18 quintillion addresses, so it is counted as one
     * client. An IPv4 address stays as it is, also when it is written inside an IPv6 address (::ffff:10.0.0.1).
     */
    static String of(String address) {
        if (address == null || address.indexOf(':') < 0) {
            return address;
        }
        try {
            InetAddress parsed = InetAddress.getByName(address.split("%", 2)[0]); // Without a zone such as %eth0
            return parsed instanceof Inet6Address
                    ? HexFormat.of().formatHex(parsed.getAddress(), 0, IPV6_NETWORK_BYTES) + "/64"
                    : parsed.getHostAddress();
        } catch (UnknownHostException e) {
            return address;
        }
    }
}
