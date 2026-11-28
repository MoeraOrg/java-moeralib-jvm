package org.moera.lib.http;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;

import okhttp3.Dns;

final class PublicAddressDns implements Dns {

    // https://www.iana.org/assignments/iana-ipv4-special-registry/
    // https://www.iana.org/assignments/iana-ipv6-special-registry/
    private static final Prefix GLOBAL_UNICAST_V6 = Prefix.parse("2000::/3");
    private static final List<Prefix> SPECIAL_USE = prefixes(
        "0.0.0.0/8", "10.0.0.0/8", "100.64.0.0/10", "127.0.0.0/8", "169.254.0.0/16", "172.16.0.0/12",
        "192.0.0.0/24", "192.0.2.0/24", "192.88.99.0/24", "192.168.0.0/16", "198.18.0.0/15", "198.51.100.0/24",
        "203.0.113.0/24", "224.0.0.0/4", "240.0.0.0/4",
        "2001::/23", "2001:db8::/32", "2002::/16", "3fff::/20"
    );
    private static final List<Prefix> PUBLIC_EXCEPTIONS = prefixes(
        "192.0.0.9/32", "192.0.0.10/32", "2001:1::1/128", "2001:1::2/128", "2001:1::3/128",
        "2001:3::/32", "2001:4:112::/48", "2001:20::/28", "2001:30::/28"
    );

    private final Dns resolver;

    PublicAddressDns(Dns resolver) {
        this.resolver = resolver;
    }

    @Override
    public List<InetAddress> lookup(String host) throws UnknownHostException {
        List<InetAddress> addresses = resolver.lookup(host);
        try {
            for (InetAddress address : addresses) {
                checkAddress(address);
            }
        } catch (RejectedHttpTargetException e) {
            var failure = new UnknownHostException("Host resolves to a non-public address");
            failure.initCause(e);
            throw failure;
        }
        return addresses;
    }

    static void checkAddress(InetAddress address) throws RejectedHttpTargetException {
        byte[] bytes = address.getAddress();
        if (address instanceof Inet6Address && !GLOBAL_UNICAST_V6.contains(bytes)
            || SPECIAL_USE.stream().anyMatch(prefix -> prefix.contains(bytes))
                && PUBLIC_EXCEPTIONS.stream().noneMatch(prefix -> prefix.contains(bytes))) {
            throw new RejectedHttpTargetException("Non-public IP address");
        }
    }

    private static List<Prefix> prefixes(String... ranges) {
        return Arrays.stream(ranges).map(Prefix::parse).toList();
    }

    private record Prefix(byte[] network, int bits) {

        static Prefix parse(String cidr) {
            int slash = cidr.indexOf('/');
            try {
                byte[] network = InetAddress.getByName(cidr.substring(0, slash)).getAddress();
                return new Prefix(network, Integer.parseInt(cidr.substring(slash + 1)));
            } catch (UnknownHostException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        boolean contains(byte[] address) {
            int wholeBytes = bits / Byte.SIZE;
            if (network.length != address.length || !Arrays.equals(network, 0, wholeBytes, address, 0, wholeBytes)) {
                return false;
            }
            int remaining = bits % Byte.SIZE;
            int mask = 0xff << (Byte.SIZE - remaining);
            return remaining == 0 || ((network[wholeBytes] ^ address[wholeBytes]) & mask) == 0;
        }

    }

}
