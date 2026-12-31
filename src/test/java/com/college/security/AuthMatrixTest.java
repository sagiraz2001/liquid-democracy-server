package com.college.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/** Functional matrix. Every invalid password is also covered over HTTP in AuthE2ETest. */
class AuthMatrixTest extends SecurityTestBase {

    // --- Fields ---

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "a", "a@", "@b.com", "a@b", "a b@c.com", "a@b c.com", "a@@b.com", "a@b@c.com",
            "a@.com", "a@b..com", "a@b.com.", "דנה@airflow.co.il", "a@דומיין.com", "a@b.com\nBcc: x@y.com",
            "<a@b.com>", "\"a\"@b.com"})
    void invalidEmailIsRejectedEverywhere(String email) throws Exception {
        assertRejected(register(email, PASSWORD), 400, 3);
        assertRejected(login(email, PASSWORD), 400, 3);
    }

    @Test
    void emailLengthLimit() throws Exception {
        String longest = "a".repeat(255 - TEST_DOMAIN.length()) + TEST_DOMAIN;
        assertThat(register(longest, PASSWORD).statusCode()).isEqualTo(200);
        assertRejected(register("a" + longest, PASSWORD), 400, 3);
    }

    @ParameterizedTest
    @CsvSource({"'Abcdef1!', 200", "'Abcdef!', 400", "'airflow!1', 400", "'AirFlow12', 400", "'AirFlow!ש', 400",
            "'Air Flow!', 400", "' AirFlow!', 400"})
    void passwordRulesOnRegister(String password, int status) throws Exception {
        assertThat(register(newEmail(), password).statusCode()).isEqualTo(status);
    }

    @Test
    void passwordLengthLimits() throws Exception {
        String longest = "A!" + "a".repeat(126);
        String email = newEmail();
        assertThat(register(email, longest).statusCode()).isEqualTo(200);
        assertThat(login(email, longest).statusCode()).isEqualTo(200);
        assertRejected(login(email, longest.substring(1)), 401, 5);
        assertRejected(login(email, longest + "a"), 400, 3);
        assertThat(register(newEmail(), longest + "a").statusCode()).isEqualTo(400);
    }

    static Stream<Arguments> namesAndDepartments() {
        return Stream.of(
                arguments("no department", "Dana", null, 200, null),
                arguments("empty department", "Dana", "", 200, null),
                arguments("blank department", "Dana", "   ", 200, null),
                arguments("department from the list", "Dana", "תחזוקה", 200, "תחזוקה"),
                arguments("custom department, trimmed", "Dana", "  מחקר ופיתוח ", 200, "מחקר ופיתוח"),
                arguments("longest department", "Dana", "d".repeat(100), 200, "d".repeat(100)),
                arguments("department too long", "Dana", "d".repeat(101), 400, null),
                arguments("department with a control character", "Dana", "a\tb", 400, null),
                arguments("longest name", "n".repeat(120), null, 200, null),
                arguments("name too long", "n".repeat(121), null, 400, null),
                arguments("no name", null, null, 400, null),
                arguments("empty name", "", null, 400, null),
                arguments("blank name", " \t ", null, 400, null),
                arguments("name with a newline", "Dana\nLevi", null, 400, null));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("namesAndDepartments")
    void nameAndDepartment(String description, String name, String department, int status, String stored)
            throws Exception {
        String email = newEmail();
        Map<String, Object> body = registration(email, PASSWORD);
        body.put("fullName", name);
        body.put("department", department);
        HttpResponse<String> response = postJson("/auth/register", body);
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(userCount(email)).isEqualTo(status == 200 ? 1 : 0);
        if (status == 200) {
            assertThat(jdbc.queryForObject("SELECT department FROM users WHERE email = ?", String.class, email))
                    .isEqualTo(stored);
        }
    }

    /** 3 emails x 3 passwords x 3 names x 3 departments: only a fully valid request creates a user. */
    static Stream<Arguments> combinations() {
        List<Arguments> all = new ArrayList<>();
        for (String email : new String[]{"valid", "a@b", ""}) {
            for (String password : new String[]{PASSWORD, "airflow2026", "סיסמה!ABC"}) {
                for (String name : new String[]{"Dana", " ", "n".repeat(121)}) {
                    for (String department : new String[]{"מטה", "", "d".repeat(101)}) {
                        all.add(arguments(email, password, name, department));
                    }
                }
            }
        }
        return all.stream();
    }

    @ParameterizedTest
    @MethodSource("combinations")
    void onlyAFullyValidCombinationRegisters(String email, String password, String name, String department)
            throws Exception {
        boolean valid = email.equals("valid") && password.equals(PASSWORD) && name.equals("Dana")
                && department.length() <= 100;
        String address = email.equals("valid") ? newEmail() : email;
        Map<String, Object> body = registration(address, password);
        body.put("fullName", name);
        body.put("department", department);
        HttpResponse<String> response = postJson("/auth/register", body);
        assertThat(response.statusCode()).isEqualTo(valid ? 200 : 400);
        assertThat(response.headers().firstValue("Set-Cookie").isPresent()).isEqualTo(valid);
        assertThat(userCount(address)).isEqualTo(valid ? 1 : 0);
    }

    // --- Accounts ---

    @Test
    void existingEmailIsAConflictThatRevealsNothingElse() throws Exception {
        String email = newEmail();
        register(email, PASSWORD);
        assertRejected(register(email, "Other!2026"), 409, 4);
        assertRejected(register("  " + email.toUpperCase() + " ", PASSWORD), 409, 4);
        assertThat(login(email, PASSWORD).statusCode()).as("the first password still works").isEqualTo(200);
        assertRejected(login(email, "Other!2026"), 401, 5);
    }

    @Test
    void emailIgnoresCaseButPasswordDoesNot() throws Exception {
        String email = newEmail();
        register(email, PASSWORD);
        HttpResponse<String> response = login(" " + email.toUpperCase() + " ", PASSWORD);
        assertThat(userIn(response).get("email").asText()).isEqualTo(email);
        assertThat(response.headers().firstValue("Set-Cookie").orElseThrow())
                .contains("HttpOnly", "SameSite=Lax", "Path=/");
        assertRejected(login(email, PASSWORD.toLowerCase()), 401, 5);
        assertRejected(login(email, PASSWORD + " "), 401, 5);
        assertRejected(login(email, " " + PASSWORD), 401, 5);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "    ", "סיסמה!ABC"})
    void unusableLoginPasswordIsAValidationError(String password) throws Exception {
        String email = newEmail();
        register(email, PASSWORD);
        assertRejected(login(email, password), 400, 3);
        assertRejected(login(newEmail(), password), 400, 3);
    }

    // --- Protocol ---

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "{", "{bad", "[]", "\"text\"", "{}", "{\"email\":{\"$ne\":null}}",
            "{\"email\":[\"a@b.com\"],\"password\":[\"x\"]}", "{\"email\":true,\"password\":12345678}"})
    void malformedOrUnexpectedJsonIsAValidationError(String body) throws Exception {
        assertRejected(postRaw("/auth/login", "application/json", body), 400, 3);
        assertRejected(postRaw("/auth/register", "application/json", body), 400, 3);
    }

    @ParameterizedTest
    @CsvSource({"GET, /auth/login", "PUT, /auth/login", "DELETE, /auth/register", "GET, /auth/logout",
            "POST, /auth/me"})
    void wrongMethodIsRejected(String method, String path) throws Exception {
        assertRejected(send(request(path).method(method, HttpRequest.BodyPublishers.noBody())), 405, 3);
    }

    @Test
    void missingContentTypeIsRejected() throws Exception {
        String body = json.writeValueAsString(registration(newEmail(), PASSWORD));
        assertRejected(send(request("/auth/login").POST(HttpRequest.BodyPublishers.ofString(body))), 415, 3);
    }
}
