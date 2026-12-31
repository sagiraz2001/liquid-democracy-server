package com.college.controllers;

import com.college.models.AuthSession;
import com.college.requests.LoginRequest;
import com.college.requests.RegisterRequest;
import com.college.responses.BasicResponse;
import com.college.responses.UserDto;
import com.college.responses.UserResponse;
import com.college.services.AuthService;
import jakarta.servlet.http.Cookie;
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
    public ResponseEntity<BasicResponse> register(
            @RequestBody RegisterRequest request, HttpServletRequest httpRequest,
            @CookieValue(name = SESSION_COOKIE, required = false) Cookie previousCookie) {
        return replaceSession(previousCookie, authService.register(request, httpRequest.getRemoteAddr()));
    }

    @RequestMapping(value = "/login", method = RequestMethod.POST)
    public ResponseEntity<BasicResponse> login(
            @RequestBody LoginRequest request, HttpServletRequest httpRequest,
            @CookieValue(name = SESSION_COOKIE, required = false) Cookie previousCookie) {
        // getRemoteAddr and not X-Forwarded-For, which any client can forge.
        return replaceSession(previousCookie, authService.login(request, httpRequest.getRemoteAddr()));
    }

    @RequestMapping(value = "/logout", method = RequestMethod.POST)
    public ResponseEntity<BasicResponse> logout(
            @CookieValue(name = SESSION_COOKIE, required = false) Cookie cookie) {
        authService.logout(rawToken(cookie));
        return withCookie("", 0, new BasicResponse(true, null));
    }

    @RequestMapping(value = "/me", method = RequestMethod.GET)
    public UserResponse me(@CookieValue(name = SESSION_COOKIE, required = false) Cookie cookie) {
        return new UserResponse(UserDto.from(authService.resolveAuthenticatedUser(rawToken(cookie))));
    }

    /**
     * The cookie is read as a Cookie and not as a String, because Spring URL-decodes a String and answers
     * a badly encoded one, such as %u0041, with an error 500.
     */
    private static String rawToken(Cookie cookie) {
        return cookie == null ? null : cookie.getValue();
    }

    /** The browser is about to lose its previous cookie, so that session must not stay valid. */
    private ResponseEntity<BasicResponse> replaceSession(Cookie previousCookie, AuthSession session) {
        authService.logout(rawToken(previousCookie));
        return withCookie(session.rawToken(), session.maxAgeSeconds(), new UserResponse(UserDto.from(session.user())));
    }

    private ResponseEntity<BasicResponse> withCookie(String value, long maxAgeSeconds, BasicResponse body) {
        ResponseCookie cookie = ResponseCookie.from(SESSION_COOKIE, value)
                .httpOnly(true).secure(secureCookie).sameSite("Lax").path("/").maxAge(maxAgeSeconds).build();
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookie.toString()).body(body);
    }
}
