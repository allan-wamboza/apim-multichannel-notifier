package com.sybyl.apim.notifier;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * One person to notify: where to reach them and how they want to be reached.
 */
public final class Recipient {

    private static final Pattern LANGUAGE = Pattern.compile("^(en|am)$");

    private final String username;
    private final String email;
    private final String mobile;
    private final NotificationChannel preferredChannel;
    private final String language;

    public Recipient(String username, String email, String mobile, NotificationChannel preferredChannel,
                     String language) {
        this.username = username;
        this.email = blankToNull(email);
        this.mobile = blankToNull(mobile);
        this.preferredChannel = preferredChannel == null ? NotificationChannel.EMAIL : preferredChannel;
        this.language = language == null ? WorkflowNotifierConstants.LANG_ENGLISH : language;
    }

    /** A fixed email address from the configuration (e.g. a shared admin mailbox). */
    public static Recipient ofEmail(String email, String language) {
        return new Recipient(null, email, null, NotificationChannel.EMAIL, language);
    }

    /** A fixed mobile number from the configuration. */
    public static Recipient ofMobile(String mobile, String language) {
        return new Recipient(null, null, mobile, NotificationChannel.SMS, language);
    }

    /**
     * Normalises a {@code http://wso2.org/claims/preferredLanguage} value: {@code ^(en|am)$}. Case is ignored and a
     * region suffix is dropped, so "AM", "am_ET" and "en-US" are accepted.
     *
     * @return "en" or "am", or {@code defaultLanguage} when the value is empty or unsupported
     */
    public static String parseLanguage(String value, String defaultLanguage) {
        if (value == null || value.trim().isEmpty()) {
            return defaultLanguage;
        }
        String normalised = value.trim().toLowerCase(Locale.ROOT).split("[-_]")[0];
        return LANGUAGE.matcher(normalised).matches() ? normalised : defaultLanguage;
    }

    /**
     * The channel actually used. A person who asked for one channel but has no contact detail for it is reached
     * on the other one instead, so nobody misses a notification over a missing profile field.
     */
    public NotificationChannel effectiveChannel() {
        boolean hasEmail = email != null;
        boolean hasMobile = mobile != null;
        boolean wantEmail = preferredChannel.includesEmail() && hasEmail;
        boolean wantSms = preferredChannel.includesSms() && hasMobile;
        if (wantEmail && wantSms) {
            return NotificationChannel.BOTH;
        }
        if (wantEmail) {
            return NotificationChannel.EMAIL;
        }
        if (wantSms) {
            return NotificationChannel.SMS;
        }
        // Preferred channel unreachable: fall back to whatever we have.
        if (hasEmail) {
            return NotificationChannel.EMAIL;
        }
        if (hasMobile) {
            return NotificationChannel.SMS;
        }
        return null;
    }

    public boolean isReachable() {
        return effectiveChannel() != null;
    }

    public String getUsername() {
        return username;
    }

    public String getEmail() {
        return email;
    }

    public String getMobile() {
        return mobile;
    }

    public NotificationChannel getPreferredChannel() {
        return preferredChannel;
    }

    public String getLanguage() {
        return language;
    }

    /** For logs: identifies the person without printing full contact details. */
    @Override
    public String toString() {
        String who = username != null ? username : (email != null ? mask(email) : mask(mobile));
        return who + "[" + preferredChannel.name().toLowerCase(Locale.ROOT) + "," + language + "]";
    }

    /** "+251911223344" becomes "+2519*****344"; "abebe@example.com" becomes "ab***@example.com". */
    public static String mask(String value) {
        if (value == null) {
            return "-";
        }
        int at = value.indexOf('@');
        if (at > 0) {
            return value.substring(0, Math.min(2, at)) + "***" + value.substring(at);
        }
        if (value.length() <= 6) {
            return "***";
        }
        return value.substring(0, 5) + "*****" + value.substring(value.length() - 3);
    }

    private static String blankToNull(String value) {
        return value == null || value.trim().isEmpty() ? null : value.trim();
    }
}
