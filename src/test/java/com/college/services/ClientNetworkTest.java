package com.college.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class ClientNetworkTest {

    @ParameterizedTest
    @CsvSource({"10.0.0.1,10.0.0.1", "::ffff:10.0.0.1,10.0.0.1", "0:0:0:0:0:0:0:1,0000000000000000/64",
            "2001:db8:1:2:3:4:5:6,20010db800010002/64", "2001:DB8:1:2::,20010db800010002/64",
            "fe80::1%eth0,fe80000000000000/64", "not:an:address,not:an:address"})
    void addressIsReducedToItsNetwork(String address, String expected) {
        assertThat(ClientNetwork.of(address)).isEqualTo(expected);
    }

    @Test
    void missingAddressIsNotAnError() {
        assertThat(ClientNetwork.of(null)).isNull();
    }
}
