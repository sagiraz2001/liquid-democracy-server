package com.college.config;

import com.college.responses.BasicResponse;
import com.college.utils.ErrorCodes;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** Runs before every controller: adds security headers and rejects oversized bodies before they are read. */
@Component
public class SecurityFilter extends OncePerRequestFilter {

    /** Our largest valid request, a new proposal, is under 13 KB. Tomcat itself does not limit JSON bodies. */
    private static final int MAX_BODY_BYTES = 16 * 1024;

    private final ObjectMapper objectMapper;
    private final boolean https;

    public SecurityFilter(ObjectMapper objectMapper, @Value("${auth.cookie.secure}") boolean https) {
        this.objectMapper = objectMapper;
        this.https = https;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Referrer-Policy", "no-referrer");
        // The server returns only JSON, so a browser never needs to load anything from it.
        response.setHeader("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'");
        // Responses hold personal data and must not stay in a shared computer's cache.
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        if (https) {
            response.setHeader("Strict-Transport-Security", "max-age=31536000");
        }

        if (request.getHeader(HttpHeaders.TRANSFER_ENCODING) != null) {
            reject(response, HttpStatus.LENGTH_REQUIRED); // The size is unknown in advance
        } else if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            reject(response, HttpStatus.PAYLOAD_TOO_LARGE);
        } else {
            chain.doFilter(request, response);
        }
    }

    private void reject(HttpServletResponse response, HttpStatus status) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(),
                new BasicResponse(false, ErrorCodes.ERROR_CODE_VALIDATION_FAILED));
    }
}
