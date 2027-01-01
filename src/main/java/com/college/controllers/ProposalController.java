package com.college.controllers;

import com.college.models.User;
import com.college.requests.CreateProposalRequest;
import com.college.requests.VoteRequest;
import com.college.responses.ProposalListResponse;
import com.college.responses.ProposalResponse;
import com.college.responses.VoteResponse;
import com.college.services.AuthService;
import com.college.services.ProposalService;
import com.college.services.ProposalStreamService;
import com.college.services.VoteService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import static com.college.controllers.AuthController.SESSION_COOKIE;
import static com.college.controllers.AuthController.rawToken;

/**
 * Every method identifies the user first. The ID and filters arrive as text and are validated only after that.
 * A proposal itself has no PUT, PATCH or DELETE on purpose: once published, it cannot be changed, closed or removed.
 * PUT and DELETE exist only for the member's own vote.
 */
@RestController
@RequestMapping("/proposals")
public class ProposalController {

    private final AuthService authService;
    private final ProposalService proposalService;
    private final VoteService voteService;
    private final ProposalStreamService streamService;

    public ProposalController(AuthService authService, ProposalService proposalService, VoteService voteService,
                              ProposalStreamService streamService) {
        this.authService = authService;
        this.proposalService = proposalService;
        this.voteService = voteService;
        this.streamService = streamService;
    }

    @RequestMapping(method = RequestMethod.GET)
    public ProposalListResponse list(@CookieValue(name = SESSION_COOKIE, required = false) Cookie cookie,
                                     @RequestParam(required = false) String status,
                                     @RequestParam(required = false) String topic, HttpServletRequest httpRequest) {
        User user = authService.resolveAuthenticatedUser(rawToken(cookie));
        MalformedRequestAdvice.requireReadableParameters(httpRequest);
        return new ProposalListResponse(proposalService.list(status, topic, user), user.id());
    }

    @RequestMapping(value = "/{id}", method = RequestMethod.GET)
    public ProposalResponse get(@CookieValue(name = SESSION_COOKIE, required = false) Cookie cookie,
                                @PathVariable String id) {
        User user = authService.resolveAuthenticatedUser(rawToken(cookie));
        return new ProposalResponse(proposalService.get(id, user), user.id());
    }

    @RequestMapping(method = RequestMethod.POST)
    @ResponseStatus(HttpStatus.CREATED)
    public ProposalResponse publish(@CookieValue(name = SESSION_COOKIE, required = false) Cookie cookie,
                                    @RequestBody CreateProposalRequest request, HttpServletRequest httpRequest) {
        User user = authService.resolveAuthenticatedUser(rawToken(cookie));
        return new ProposalResponse(proposalService.publish(user, request, httpRequest.getRemoteAddr()), user.id());
    }

    /** Votes, or changes the vote. Repeating the same request changes nothing. */
    @RequestMapping(value = "/{id}/vote", method = RequestMethod.PUT)
    public VoteResponse vote(@CookieValue(name = SESSION_COOKIE, required = false) Cookie cookie,
                             @PathVariable String id, @RequestBody VoteRequest request, HttpServletRequest httpRequest) {
        return new VoteResponse(voteService.vote(identifyVoter(cookie, httpRequest), id, request));
    }

    @RequestMapping(value = "/{id}/vote", method = RequestMethod.DELETE)
    public VoteResponse cancelVote(@CookieValue(name = SESSION_COOKIE, required = false) Cookie cookie,
                                   @PathVariable String id, HttpServletRequest httpRequest) {
        return new VoteResponse(voteService.cancel(identifyVoter(cookie, httpRequest), id));
    }

    /** Live results. The database is no longer in use when this returns and the connection stays open. */
    @RequestMapping(value = "/{id}/stream", method = RequestMethod.GET)
    public SseEmitter stream(@CookieValue(name = SESSION_COOKIE, required = false) Cookie cookie,
                             @PathVariable String id, HttpServletResponse httpResponse) {
        User user = authService.resolveAuthenticatedUser(rawToken(cookie));
        SseEmitter emitter = streamService.open(user, id);
        httpResponse.setHeader("X-Accel-Buffering", "no"); // Nginx would otherwise hold the events back
        return emitter;
    }

    private User identifyVoter(Cookie cookie, HttpServletRequest httpRequest) {
        String token = rawToken(cookie);
        voteService.limitRequests(AuthService.sessionKey(token), httpRequest.getRemoteAddr());
        return authService.resolveAuthenticatedUser(token);
    }
}
