package com.college.config;

import com.college.utils.ErrorCodes;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.core.StandardHost;
import org.apache.catalina.valves.ErrorReportValve;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Tomcat rejects a malformed address, such as /proposals/%zz, before Spring sees it, and answers with an English
 * HTML page. This valve replaces that page with the same JSON as every other error.
 */
public class JsonErrorValve extends ErrorReportValve {

    @Override
    protected void report(Request request, Response response, Throwable throwable) {
        int status = response.getStatus();
        if (status < 400 || response.getContentWritten() > 0 || !response.setErrorReported()) {
            return; // Not an error, or a controller has already answered
        }
        int errorCode = status >= 500 ? ErrorCodes.ERROR_CODE_INTERNAL
                : status == 404 ? ErrorCodes.ERROR_CODE_NOT_FOUND : ErrorCodes.ERROR_CODE_VALIDATION_FAILED;
        String message = status == 400 ? ",\"message\":\"הבקשה אינה תקינה.\"" : "";
        byte[] body = ("{\"success\":false,\"errorCode\":" + errorCode + message + "}").getBytes(StandardCharsets.UTF_8);
        try {
            response.setContentType("application/json");
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setContentLength(body.length);
            response.getOutputStream().write(body);
            response.finishResponse();
        } catch (IOException | IllegalStateException e) {
            // The client has disconnected, so nobody is waiting for the answer.
        }
    }

    @Configuration
    static class Registration {

        @Bean
        WebServerFactoryCustomizer<TomcatServletWebServerFactory> jsonErrors() {
            return factory -> factory.addContextCustomizers(context ->
                    ((StandardHost) context.getParent()).setErrorReportValveClass(JsonErrorValve.class.getName()));
        }
    }
}
