package com.college.services;

import com.college.exceptions.ApiException;
import com.college.utils.ErrorCodes;

import java.util.regex.Pattern;

/** Cleans text that other members will see, such as names and proposals. */
final class TextCleaner {

    /** Format characters are invisible or change the text direction, so a text could look like another one. */
    private static final Pattern INVISIBLE_CHARACTERS = Pattern.compile("\\p{Cf}");
    private static final Pattern LINE_BREAK = Pattern.compile("\\r\\n?");

    private TextCleaner() {
    }

    /**
     * Returns trimmed text without invisible characters, or "" when nothing is left.
     * errorMessage is for the user, when the text has forbidden characters; null sends only the error code.
     */
    static String singleLine(String value, String errorMessage) {
        String text = value == null ? "" : INVISIBLE_CHARACTERS.matcher(value).replaceAll("").strip();
        // PostgreSQL cannot store \0, and no control character or half of a Unicode pair belongs in a text.
        if (text.codePoints().anyMatch(character -> Character.isISOControl(character)
                || Character.getType(character) == Character.SURROGATE)) {
            throw new ApiException(ErrorCodes.ERROR_CODE_VALIDATION_FAILED, errorMessage);
        }
        return text;
    }

    /** Like singleLine, but lines are kept, separated by \n on every system. */
    static String multiLine(String value, String errorMessage) {
        String text = value == null ? "" : LINE_BREAK.matcher(value).replaceAll("\n").replace('\t', ' ');
        singleLine(text.replace('\n', ' '), errorMessage); // Rejects every other control character
        return INVISIBLE_CHARACTERS.matcher(text).replaceAll("").strip();
    }
}
