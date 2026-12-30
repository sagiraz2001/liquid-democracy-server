package com.college.controllers;

import com.college.models.AuthSession;
import com.college.requests.LoginRequest;
import com.college.requests.RegisterRequest;
import com.college.responses.BasicResponse;
import com.college.responses.UserDto;
import com.college.responses.UserResponse;
import com.college.services.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/auth")
public class AuthController {

    public static final String SESSION_COOKIE = "session_token";

    private final AuthService authService;
    private final boolean secureCookie;

    public AuthController(AuthService authService, @Value("${auth.cookie.secure}") boolean secureCookie) {
        this.authService = authService;
        this.secureCookie = secureCookie;
    }

    @RequestMapping(value = "/register", method = RequestMethod.POST)
    public ResponseEntity<BasicResponse> register(@RequestBody RegisterRequest request) {
        return sessionResponse(authService.register(request));
    }

    @RequestMapping(value = "/login", method = RequestMethod.POST)
    public ResponseEntity<BasicResponse> login(@RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        // getRemoteAddr and not X-Forwarded-For, which any client can forge.
        return sessionResponse(authService.login(request, httpRequest.getRemoteAddr()));
    }

    @RequestMapping(value = "/logout", method = RequestMethod.POST)
    public ResponseEntity<BasicResponse> logout(
            @CookieValue(name = SESSION_COOKIE, required = false) String rawToken) {
        authService.logout(rawToken);
        return withCookie("", 0, new BasicResponse(true, null));
    }

    @RequestMapping(value = "/me", method = RequestMethod.GET)
    public UserResponse me(@CookieValue(name = SESSION_COOKIE, required = false) String rawToken) {
        return new UserResponse(UserDto.from(authService.resolveAuthenticatedUser(rawToken)));
    }

    private ResponseEntity<BasicResponse> sessionResponse(AuthSession session) {
        return withCookie(session.rawToken(), session.maxAgeSeconds(), new UserResponse(UserDto.from(session.user())));
    }

    private ResponseEntity<BasicResponse> withCookie(String value, long maxAgeSeconds, BasicResponse body) {
        ResponseCookie cookie = ResponseCookie.from(SESSION_COOKIE, value)
                .httpOnly(true).secure(secureCookie).sameSite("Lax").path("/").maxAge(maxAgeSeconds).build();
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookie.toString()).body(body);
    }
}
