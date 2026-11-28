package org.moera.lib.http;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PublicAddressDnsTest {

    @ParameterizedTest
    @ValueSource(strings = {
        "0.0.0.0", "10.0.0.1", "100.64.1.1", "169.254.1.1", "172.16.0.1", "192.168.1.1", "198.18.1.1",
        "224.0.0.1", "192.0.0.1", "192.0.2.1", "198.51.100.1", "203.0.113.1", "192.88.99.2",
        "::1", "fd00::1", "fe80::1", "2002::1", "2001::1", "2001:2::1", "2001:db8::1", "3fff:fff::1"
    })
    void rejectsNonPublicAddresses(String host) throws UnknownHostException {
        InetAddress address = InetAddress.getByName(host);
        assertThrows(RejectedHttpTargetException.class, () -> PublicAddressDns.checkAddress(address));
    }

    @ParameterizedTest
    @ValueSource(strings = {"192.0.0.9", "192.0.0.10", "2001:1::3", "2001:3::1", "2001:4:112::1", "2001:20::1"})
    void allowsGloballyReachableExceptionsWithinSpecialPurposeRanges(String host) throws Exception {
        PublicAddressDns.checkAddress(InetAddress.getByName(host));
    }

    @Test
    void checksEveryAddressReturnedByTheResolver() throws UnknownHostException {
        InetAddress publicAddress = InetAddress.getByName("8.8.8.8");
        var mixed = List.of(publicAddress, InetAddress.getLoopbackAddress());
        var dns = new PublicAddressDns(host -> mixed);

        var rejection = assertThrows(UnknownHostException.class, () -> dns.lookup("node.example"));
        assertInstanceOf(RejectedHttpTargetException.class, rejection.getCause());
    }

    @Test
    void returnsPublicAddressesInResolverOrder() throws UnknownHostException {
        var addresses = List.of(InetAddress.getByName("2001:4860:4860::8888"), InetAddress.getByName("8.8.8.8"));
        var dns = new PublicAddressDns(host -> addresses);

        assertSame(addresses, dns.lookup("node.example"));
    }

    @Test
    void preservesDnsLookupFailures() {
        var failure = new UnknownHostException("unresolved");
        var dns = new PublicAddressDns(host -> {
            throw failure;
        });

        assertSame(failure, assertThrows(UnknownHostException.class, () -> dns.lookup("node.example")));
    }

}
