package com.college.controllers;

import com.college.models.User;
import com.college.requests.DelegateRequest;
import com.college.responses.CandidateListResponse;
import com.college.responses.DelegationResponse;
import com.college.services.AuthService;
import com.college.services.DelegationService;
import com.college.services.DelegationStreamService;
import com.college.services.DelegationViewService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import static com.college.controllers.AuthController.SESSION_COOKIE;
import static com.college.controllers.AuthController.rawToken;

/** The logged-in member's own delegations. No path or parameter names another member. */
@RestController
@RequestMapping("/delegations")
public class DelegationController {

    private final AuthService authService;
    private final DelegationService delegationService;
    private final DelegationViewService viewService;
    private final DelegationStreamService streamService;

    public DelegationController(AuthService authService, DelegationService delegationService,
                                DelegationViewService viewService, DelegationStreamService streamService) {
        this.authService = authService;
        this.delegationService = delegationService;
        this.viewService = viewService;
        this.streamService = streamService;
    }

    @RequestMapping(value = "/me", method = RequestMethod.GET)
    public DelegationResponse get(@CookieValue(name = SESSION_COOKIE, required = false) Cookie cookie) {
        return new DelegationResponse(viewService.state(authService.resolveAuthenticatedUser(rawToken(cookie))));
    }

    @RequestMapping(value = "/candidates", method = RequestMethod.GET)
    public CandidateListResponse candidates(@CookieValue(name = SESSION_COOKIE, required = false) Cookie cookie,
                                            @RequestParam(name = "q", required = false) String search,
                                            @RequestParam(required = false) String department,
                                            HttpServletRequest httpRequest) {
        User user = authService.resolveAuthenticatedUser(rawToken(cookie));
        MalformedRequestAdvice.requireReadableParameters(httpRequest);
        return viewService.candidates(user, search, department);
    }

    /** Chooses a delegate or replaces the earlier one. Repeating the same request changes nothing. */
    @RequestMapping(value = "/me", method = RequestMethod.PUT)
    public DelegationResponse choose(@CookieValue(name = SESSION_COOKIE, required = false) Cookie cookie,
                                     @RequestBody DelegateRequest request, HttpServletRequest httpRequest) {
        return new DelegationResponse(delegationService.choose(identifyDelegator(cookie, httpRequest), request));
    }

    @RequestMapping(value = "/me", method = RequestMethod.DELETE)
    public DelegationResponse cancel(@CookieValue(name = SESSION_COOKIE, required = false) Cookie cookie,
                                     HttpServletRequest httpRequest) {
        return new DelegationResponse(delegationService.cancel(identifyDelegator(cookie, httpRequest)));
    }

    /** Live delegations. The database is no longer in use when this returns and the connection stays open. */
    @RequestMapping(value = "/stream", method = RequestMethod.GET)
    public SseEmitter stream(@CookieValue(name = SESSION_COOKIE, required = false) Cookie cookie,
                             HttpServletResponse httpResponse) {
        SseEmitter emitter = streamService.open(authService.resolveAuthenticatedUser(rawToken(cookie)));
        httpResponse.setHeader("X-Accel-Buffering", "no"); // Nginx would otherwise hold the events back
        return emitter;
    }

    private User identifyDelegator(Cookie cookie, HttpServletRequest httpRequest) {
        String token = rawToken(cookie);
        delegationService.limitRequests(AuthService.sessionKey(token), httpRequest.getRemoteAddr());
        return authService.resolveAuthenticatedUser(token);
    }
}
