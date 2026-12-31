package com.college.models;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class ProposalStatusTest {

    private static final Instant OPENS = Instant.parse("2027-01-01T10:00:00Z");
    private static final Instant CLOSES = Instant.parse("2027-01-01T11:00:00Z");

    @ParameterizedTest
    @CsvSource({"2027-01-01T09:59:59Z,SCHEDULED", "2027-01-01T09:59:59.999999999Z,SCHEDULED",
            "2027-01-01T10:00:00Z,OPEN", "2027-01-01T10:59:59Z,OPEN", "2027-01-01T10:59:59.999999999Z,OPEN",
            "2027-01-01T11:00:00Z,CLOSED", "2027-01-01T11:00:01Z,CLOSED"})
    void openingIsInclusiveAndClosingIsExclusive(Instant now, ProposalStatus expected) {
        assertThat(ProposalStatus.at(now, OPENS, CLOSES)).isEqualTo(expected);
    }
}
