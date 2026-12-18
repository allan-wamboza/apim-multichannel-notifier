package com.sybyl.apim.notifier;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Value of the {@code http://wso2.org/claims/identity/preferredChannel} claim: {@code ^(email|sms|both)$}.
 */
public enum NotificationChannel {
    EMAIL, SMS, BOTH;

    private static final Pattern VALID = Pattern.compile("^(email|sms|both)$");

    /**
     * Parses a claim value. Surrounding spaces and letter case are ignored ("SMS" and " sms " both mean sms).
     *
     * @return the channel, or {@code defaultChannel} when the value is empty or not one of email, sms, both
     */
    public static NotificationChannel parse(String value, NotificationChannel defaultChannel) {
        if (value == null) {
            return defaultChannel;
        }
        String normalised = value.trim().toLowerCase(Locale.ROOT);
        if (!VALID.matcher(normalised).matches()) {
            return defaultChannel;
        }
        return valueOf(normalised.toUpperCase(Locale.ROOT));
    }

    public boolean includesEmail() {
        return this != SMS;
    }

    public boolean includesSms() {
        return this != EMAIL;
    }
}
