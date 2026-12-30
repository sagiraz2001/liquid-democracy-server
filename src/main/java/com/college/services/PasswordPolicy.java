package com.college.services;

import java.util.regex.Pattern;

/**
 * The only place on the server with password rules. The registration rules match the client's
 * src/utils/authValidation.js; change both together, and docs/api-contract.md.
 */
final class PasswordPolicy {

    private static final int MIN_LENGTH = 8;
    private static final int MAX_LENGTH = 128;
    /** Printable ASCII without the space: English letters, digits and keyboard symbols. */
    private static final Pattern ALLOWED = Pattern.compile("[\\x21-\\x7E]+");
    private static final Pattern UPPERCASE = Pattern.compile("[A-Z]");
    /** Used only after ALLOWED has passed, so "not a letter or digit" means an ASCII symbol. */
    private static final Pattern SPECIAL = Pattern.compile("[^A-Za-z0-9]");

    private PasswordPolicy() {
    }

    /** Returns the reason a new password is rejected, in Hebrew for the user, or null when it is valid. */
    static String registrationError(String password) {
        if (password == null || password.isBlank()) {
            return "נא להזין סיסמה.";
        }
        if (!ALLOWED.matcher(password).matches()) {
            return "הסיסמה יכולה להכיל רק אותיות באנגלית, ספרות וסימנים, ללא רווחים.";
        }
        if (password.length() < MIN_LENGTH) {
            return "הסיסמה צריכה להכיל לפחות " + MIN_LENGTH + " תווים.";
        }
        if (password.length() > MAX_LENGTH) {
            return "הסיסמה יכולה להכיל עד " + MAX_LENGTH + " תווים.";
        }
        boolean hasUppercase = UPPERCASE.matcher(password).find();
        boolean hasSpecial = SPECIAL.matcher(password).find();
        if (!hasUppercase && !hasSpecial) {
            return "חסרים בסיסמה אות גדולה באנגלית (A-Z) וסימן מיוחד.";
        }
        if (!hasUppercase) {
            return "חסרה בסיסמה אות גדולה באנגלית (A-Z).";
        }
        return hasSpecial ? null : "חסר בסיסמה סימן מיוחד, לדוגמה ! או @.";
    }

    /** Login only filters input that can never match. It does not repeat the rules for new passwords. */
    static boolean isAllowedForLogin(String password) {
        return password != null && !password.isBlank() && password.length() <= MAX_LENGTH
                && password.chars().allMatch(character -> character < 128);
    }
}
