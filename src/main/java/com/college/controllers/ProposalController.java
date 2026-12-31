package com.college.controllers;

import com.college.exceptions.ApiException;
import com.college.models.User;
import com.college.requests.CreateProposalRequest;
import com.college.responses.BasicResponse;
import com.college.responses.ProposalListResponse;
import com.college.responses.ProposalResponse;
import com.college.services.AuthService;
import com.college.services.ProposalService;
import com.college.utils.ErrorCodes;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import static com.college.controllers.AuthController.SESSION_COOKIE;
import static com.college.controllers.AuthController.rawToken;

/**
 * Every method identifies the user first. The ID and filters arrive as text and are validated only after that.
 * There is deliberately no PUT, PATCH or DELETE: a published proposal cannot be changed, closed or removed.
 */
@RestController
@RequestMapping("/proposals")
public class ProposalController {

    private static final String MALFORMED_REQUEST = "הבקשה אינה תקינה.";
    /** Set by Tomcat when it drops a parameter that it cannot decode, such as ?topic=%zz. */
    private static final String DROPPED_PARAMETER = "org.apache.catalina.parameter_parse_failed";

    private final AuthService authService;
    private final ProposalService proposalService;

    public ProposalController(AuthService authService, ProposalService proposalService) {
        this.authService = authService;
        this.proposalService = proposalService;
    }

    @RequestMapping(method = RequestMethod.GET)
    public ProposalListResponse list(@CookieValue(name = SESSION_COOKIE, required = false) Cookie cookie,
                                     @RequestParam(required = false) String status,
                                     @RequestParam(required = false) String topic, HttpServletRequest httpRequest) {
        User user = authService.resolveAuthenticatedUser(rawToken(cookie));
        if (httpRequest.getAttribute(DROPPED_PARAMETER) != null) {
            // Otherwise a broken filter would look like no filter, and everything would be returned.
            throw new ApiException(ErrorCodes.ERROR_CODE_VALIDATION_FAILED, MALFORMED_REQUEST);
        }
        return new ProposalListResponse(proposalService.list(status, topic), user.id());
    }

    @RequestMapping(value = "/{id}", method = RequestMethod.GET)
    public ProposalResponse get(@CookieValue(name = SESSION_COOKIE, required = false) Cookie cookie,
                                @PathVariable String id) {
        User user = authService.resolveAuthenticatedUser(rawToken(cookie));
        return new ProposalResponse(proposalService.get(id), user.id());
    }

    @RequestMapping(method = RequestMethod.POST)
    @ResponseStatus(HttpStatus.CREATED)
    public ProposalResponse publish(@CookieValue(name = SESSION_COOKIE, required = false) Cookie cookie,
                                    @RequestBody CreateProposalRequest request, HttpServletRequest httpRequest) {
        User user = authService.resolveAuthenticatedUser(rawToken(cookie));
        return new ProposalResponse(proposalService.publish(user, request, httpRequest.getRemoteAddr()), user.id());
    }

    /** Like the global handler, but with a message, which every 400 of this controller has. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public BasicResponse handleMalformedBody() {
        BasicResponse response = new BasicResponse(false, ErrorCodes.ERROR_CODE_VALIDATION_FAILED);
        response.setMessage(MALFORMED_REQUEST);
        return response;
    }
}
