package com.sybyl.apim.notifier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.wso2.carbon.apimgt.impl.notification.exception.NotificationException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import static com.sybyl.apim.notifier.WorkflowNotifierConstants.CONF_LANGUAGES;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.CONF_OVERRIDES;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.CONF_SMS_TEMPLATE;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.CONF_TEMPLATE;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.CONF_TITLE;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.LANG_ENGLISH;

/**
 * Delivers one API Manager notification ({@code workflow_*}, {@code new_api_version}) to a set of people, each on
 * the channel and in the language of their own profile.
 * <p>
 * Texts come from the notifier entry in tenant-conf.json (Admin Portal &gt; Settings &gt; Advanced):
 * <pre>
 * "Title": "...", "Template": "...", "SmsTemplate": "...",          English (the default)
 * "Languages": { "am": { "Title": "...", "Template": "...", "SmsTemplate": "..." } },
 * "Overrides": { "AM_USER_SIGNUP": { "Title": ..., "Languages": { "am": {...} } } }
 * </pre>
 * Lookup order for a language L: the workflow override in L, the entry's Languages[L], then the English text.
 * A missing translation therefore falls back to English instead of sending nothing.
 */
public final class MultiChannelDelivery {

    private static final Log log = LogFactory.getLog(MultiChannelDelivery.class);

    /** Supplies the placeholder values for a language, and lets a notifier adapt its legacy template syntax. */
    public interface Values {
        Map<String, String> values(String language);

        default Map<String, String> rawValues(String language, Map<String, String> values) {
            return Collections.emptyMap();
        }

        default String prepare(String text) {
            return text;
        }
    }

    private MultiChannelDelivery() {
    }

    /**
     * @param config       the notifier entry from tenant-conf.json (merged into the DTO properties)
     * @param workflowType workflow type for the Overrides lookup; null when not a workflow notification
     * @param reference    shown in logs, e.g. the workflow reference
     * @throws NotificationException when nothing at all could be sent
     */
    public static void deliver(String notificationType, Properties config, String workflowType, Values values,
                               Collection<Recipient> recipients, String tenantDomain, String reference)
            throws NotificationException {
        // Group addresses by language; an address is used once, whatever its language.
        Map<String, Set<String>> emailsByLanguage = new LinkedHashMap<>();
        Map<String, Set<String>> mobilesByLanguage = new LinkedHashMap<>();
        Set<String> seenEmails = new HashSet<>();
        Set<String> seenMobiles = new HashSet<>();
        for (Recipient recipient : recipients) {
            NotificationChannel channel = recipient.effectiveChannel();
            if (channel == null) {
                log.warn("No email address or mobile number for " + recipient + "; not notified about '"
                        + notificationType + "' " + reference + ".");
                continue;
            }
            String language = recipient.getLanguage();
            boolean smsUsable = channel.includesSms() && !text(config, workflowType, language, CONF_SMS_TEMPLATE)
                    .trim().isEmpty() && ChannelSettings.get().smsEnabled();
            boolean email = channel.includesEmail()
                    || (channel == NotificationChannel.SMS && !smsUsable && recipient.getEmail() != null);
            if (channel.includesSms() && !smsUsable) {
                log.warn("SMS to " + recipient + " for '" + notificationType + "' " + reference + " is not possible ("
                        + (ChannelSettings.get().smsEnabled() ? "no SmsTemplate configured" : "SMS gateway not "
                        + "configured") + ")" + (recipient.getEmail() != null ? "; using email instead." : "."));
            }
            if (email && seenEmails.add(recipient.getEmail().toLowerCase(java.util.Locale.ROOT))) {
                emailsByLanguage.computeIfAbsent(language, l -> new LinkedHashSet<>()).add(recipient.getEmail());
            }
            if (smsUsable && seenMobiles.add(recipient.getMobile())) {
                mobilesByLanguage.computeIfAbsent(language, l -> new LinkedHashSet<>()).add(recipient.getMobile());
            }
        }
        if (emailsByLanguage.isEmpty() && mobilesByLanguage.isEmpty()) {
            log.warn("Nobody to notify for '" + notificationType + "' " + reference + ". Check the recipients "
                    + "configuration and the email / mobile claims in the user profiles.");
            return;
        }

        int sent = 0;
        List<String> failures = new ArrayList<>();
        for (Map.Entry<String, Set<String>> group : emailsByLanguage.entrySet()) {
            String language = group.getKey();
            Map<String, String> v = values.values(language);
            String subject = TemplateRenderer.subject(values.prepare(text(config, workflowType, language, CONF_TITLE)), v);
            String body = TemplateRenderer.html(values.prepare(text(config, workflowType, language, CONF_TEMPLATE)), v,
                    values.rawValues(language, v));
            if (subject.isEmpty() || body.isEmpty()) {
                failures.add("Title or Template missing for '" + notificationType + "' (" + language + ")");
                continue;
            }
            try {
                EmailSender.send(tenantDomain, group.getValue(), subject, body);
                sent++;
                if (log.isDebugEnabled()) {
                    log.debug("Queued '" + notificationType + "' email (" + language + ") for " + reference + " to "
                            + group.getValue().size() + " address(es)");
                }
            } catch (NotificationException e) {
                failures.add("email (" + language + "): " + e.getMessage());
                log.error("Could not send the '" + notificationType + "' email for " + reference, e);
            }
        }
        for (Map.Entry<String, Set<String>> group : mobilesByLanguage.entrySet()) {
            String language = group.getKey();
            Map<String, String> v = values.values(language);
            String message = TemplateRenderer.text(values.prepare(text(config, workflowType, language,
                    CONF_SMS_TEMPLATE)), v);
            for (String mobile : group.getValue()) {
                if (SmsSender.sendAsync(mobile, message, "'" + notificationType + "' " + reference)) {
                    sent++;
                } else {
                    failures.add("sms to " + Recipient.mask(mobile));
                }
            }
        }
        if (sent == 0 && !failures.isEmpty()) {
            throw new NotificationException("No '" + notificationType + "' notification could be sent for "
                    + reference + ": " + failures);
        }
    }

    /**
     * The text for a key in a language, following the lookup order described on the class. Returns "" when the key
     * is not configured at all.
     */
    static String text(Properties config, String workflowType, String language, String key) {
        Map<?, ?> override = null;
        Object overrides = config.get(CONF_OVERRIDES);
        if (overrides instanceof Map && workflowType != null) {
            Object forType = ((Map<?, ?>) overrides).get(workflowType);
            if (forType instanceof Map) {
                override = (Map<?, ?>) forType;
            }
        }
        String[] languages = LANG_ENGLISH.equals(language) ? new String[]{LANG_ENGLISH}
                : new String[]{language, LANG_ENGLISH};
        for (String lang : languages) {
            String text = firstNonBlank(
                    override == null ? null : languageEntry(override, lang, key),
                    override == null || !LANG_ENGLISH.equals(lang) ? null : override.get(key),
                    languageEntry(config, lang, key),
                    LANG_ENGLISH.equals(lang) ? config.get(key) : null);
            if (text != null) {
                if (!lang.equals(language) && log.isDebugEnabled()) {
                    log.debug("No " + key + " in '" + language + "' for " + workflowType + "; using English.");
                }
                return text;
            }
        }
        return "";
    }

    private static Object languageEntry(Map<?, ?> holder, String language, String key) {
        Object languages = holder.get(CONF_LANGUAGES);
        if (!(languages instanceof Map)) {
            return null;
        }
        Object entry = ((Map<?, ?>) languages).get(language);
        return entry instanceof Map ? ((Map<?, ?>) entry).get(key) : null;
    }

    private static String firstNonBlank(Object... candidates) {
        for (Object candidate : candidates) {
            if (candidate != null && !String.valueOf(candidate).trim().isEmpty()) {
                return String.valueOf(candidate);
            }
        }
        return null;
    }
}
