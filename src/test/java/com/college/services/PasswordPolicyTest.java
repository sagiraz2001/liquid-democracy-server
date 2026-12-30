package com.college.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

public class PasswordPolicyTest {

    private static final String REQUIRED = "נא להזין סיסמה.";
    private static final String CHARACTERS = "הסיסמה יכולה להכיל רק אותיות באנגלית, ספרות וסימנים, ללא רווחים.";
    private static final String TOO_SHORT = "הסיסמה צריכה להכיל לפחות 8 תווים.";
    private static final String TOO_LONG = "הסיסמה יכולה להכיל עד 128 תווים.";
    private static final String NO_UPPERCASE = "חסרה בסיסמה אות גדולה באנגלית (A-Z).";
    private static final String NO_SPECIAL = "חסר בסיסמה סימן מיוחד, לדוגמה ! או @.";
    private static final String NO_UPPERCASE_OR_SPECIAL = "חסרים בסיסמה אות גדולה באנגלית (A-Z) וסימן מיוחד.";

    static Stream<Arguments> validPasswords() {
        return Stream.of(
                arguments("exactly 8 characters", "Abcdef1!"),
                arguments("standard strong", "AirFlow@2026"),
                arguments("no digits", "Abcdefg!"),
                arguments("exactly 128 characters", "A!" + "a".repeat(126)),
                arguments("several special characters", "P@ss#Word$"),
                arguments("first and last printable characters", "!Abcdef~"));
    }

    /** Also used by AuthE2ETest, so every rule is checked over HTTP with the same cases. */
    public static Stream<Arguments> invalidPasswords() {
        return Stream.of(
                arguments("null", null, REQUIRED),
                arguments("empty", "", REQUIRED),
                arguments("only spaces", "        ", REQUIRED),
                arguments("7 characters", "Abcdef!", TOO_SHORT),
                arguments("129 characters", "A!" + "a".repeat(127), TOO_LONG),
                arguments("Hebrew", "אבגדהוזח", CHARACTERS),
                arguments("English and Hebrew", "AirFlow!שלום", CHARACTERS),
                arguments("accented letter", "AirFlow!é", CHARACTERS),
                arguments("symbol outside ASCII", "AirFlow!✈", CHARACTERS),
                arguments("emoji", "AirFlow!😀", CHARACTERS),
                arguments("space inside", "Air Flow!1", CHARACTERS),
                arguments("trailing space", "AirFlow!1 ", CHARACTERS),
                arguments("tab", "Air\tFlow!1", CHARACTERS),
                arguments("newline", "Air\nFlow!1", CHARACTERS),
                arguments("trailing newline", "AirFlow!1\n", CHARACTERS),
                arguments("DEL control character", "AirFlow!1\u007F", CHARACTERS),
                arguments("no uppercase", "airflow!123", NO_UPPERCASE),
                arguments("no special", "AirFlow1234", NO_SPECIAL),
                arguments("no uppercase and no special", "airflow1234", NO_UPPERCASE_OR_SPECIAL),
                arguments("digits and special only", "1234567!", NO_UPPERCASE),
                arguments("uppercase only", "ABCDEFGH", NO_SPECIAL),
                arguments("special only", "!@#$%^&*", NO_UPPERCASE));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("validPasswords")
    void strongPasswordIsAccepted(String description, String password) {
        assertThat(PasswordPolicy.registrationError(password)).isNull();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidPasswords")
    void weakPasswordIsRejectedWithItsReason(String description, String password, String expectedMessage) {
        assertThat(PasswordPolicy.registrationError(password)).isEqualTo(expectedMessage);
    }

    @Test
    void everyAsciiSymbolCountsAsSpecial() {
        for (char symbol : "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~".toCharArray()) {
            assertThat(PasswordPolicy.registrationError("Abcdefg" + symbol)).as("symbol %s", symbol).isNull();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"AirFlow!2026", "correct-horse", "short", "with space"})
    void loginDoesNotRepeatTheStrengthRules(String password) {
        assertThat(PasswordPolicy.isAllowedForLogin(password)).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "        ", "\t\n", "אבגדהוזח", "AirFlow!é", "AirFlow!😀"})
    void loginRejectsBlankAndNonAsciiPasswords(String password) {
        assertThat(PasswordPolicy.isAllowedForLogin(password)).isFalse();
    }

    @Test
    void loginAcceptsUpTo128Characters() {
        assertThat(PasswordPolicy.isAllowedForLogin("a".repeat(128))).isTrue();
        assertThat(PasswordPolicy.isAllowedForLogin("a".repeat(129))).isFalse();
    }
}
