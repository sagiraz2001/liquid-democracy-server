package com.college.security;

import com.college.repositories.TallyRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

class ProposalPublishFailureTest extends VoteTestBase {

    @MockitoSpyBean
    private TallyRepository tallies;

    /** Nobody can delete a proposal, so a member who tries again after an error must not get two of them. */
    @Test
    void anErrorMeansThatNothingWasPublished() throws Exception {
        doThrow(new DataAccessResourceFailureException("connection lost")).when(tallies).findVotes(any());
        assertRejected(publish(proposal()), 500, 1);
        assertThat(ownProposals()).isZero();
    }
}
