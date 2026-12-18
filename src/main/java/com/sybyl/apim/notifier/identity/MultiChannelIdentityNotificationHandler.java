package com.sybyl.apim.notifier.identity;

import com.sybyl.apim.notifier.ChannelSettings;
import com.sybyl.apim.notifier.NotificationChannel;
import com.sybyl.apim.notifier.Recipient;
import com.sybyl.apim.notifier.SmsSender;
import com.sybyl.apim.notifier.UserProfileResolver;
import com.sybyl.apim.notifier.WorkflowNotifierConstants;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.wso2.carbon.email.mgt.model.EmailTemplate;
import org.wso2.carbon.identity.event.IdentityEventException;
import org.wso2.carbon.identity.event.event.Event;
import org.wso2.carbon.identity.event.handler.notification.NotificationHandler;
import org.wso2.carbon.identity.event.handler.notification.email.bean.Notification;
import org.wso2.carbon.identity.event.handler.notification.util.NotificationUtil;
import org.wso2.carbon.user.api.UserStoreException;
import org.wso2.carbon.user.api.UserStoreManager;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Replaces the stock {@code emailSend} handler for the WSO2 identity notifications (AskPassword, PasswordReset,
 * AccountLock, OneTimePassword ...), the {@code TRIGGER_NOTIFICATION} events.
 * <p>
 * For each event the user's profile decides:
 * <ul>
 *   <li><b>Channel</b> ({@code preferredChannel}: email, sms or both; default email). A user without the
 *       contact detail for the chosen channel is reached on the other one.</li>
 *   <li><b>Language</b> ({@code preferredLanguage}: en or am; default en).</li>
 * </ul>
 * English email is sent exactly as before, by the stock code and from the registry templates. Amharic email and
 * all SMS texts come from {@code "IdentityNotifications"} in the tenant's Advanced configuration; see
 * {@link IdentityNotificationTemplates}. When an Amharic email template is missing, the English one is sent.
 * <p>
 * Registered as an OSGi service by the bundle activator. It only becomes active with a matching
 * {@code [[event_handler]]} entry in deployment.toml, and the stock {@code emailSend} module must be unsubscribed
 * from TRIGGER_NOTIFICATION, otherwise users get the English email twice.
 */
public class MultiChannelIdentityNotificationHandler extends NotificationHandler {

    /** Module name used in deployment.toml: [[event_handler]] name = "multiChannelNotificationSender". */
    public static final String NAME = "multiChannelNotificationSender";

    private static final Log log = LogFactory.getLog(MultiChannelIdentityNotificationHandler.class);

    private static final String TEMPLATE_TYPE = "TEMPLATE_TYPE";
    private static final String USER_NAME = "user-name";
    private static final String USER_STORE_MANAGER = "userStoreManager";
    private static final String USER_STORE_DOMAIN = "userstore-domain";
    private static final String TENANT_DOMAIN = "tenant-domain";
    private static final String SEND_TO = "send-to";
    private static final String SEND_FROM = "send-from";
    private static final String STREAM_ID_KEY = "tmp-stream-id";
    private static final Pattern WSO2_PLACEHOLDER = Pattern.compile("\\{\\{(url:)?([^}]+)}}");

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public void handleEvent(Event event) throws IdentityEventException {
        Map<String, Object> props = event.getEventProperties();
        String templateType = stringOf(props.get(TEMPLATE_TYPE));
        if (isBlank(templateType)) {
            templateType = getNotificationTemplate(event);
            if (!isBlank(templateType)) {
                props.put(TEMPLATE_TYPE, templateType);
            }
        }
        String tenantDomain = isBlank(stringOf(props.get(TENANT_DOMAIN))) ? "carbon.super"
                : stringOf(props.get(TENANT_DOMAIN));

        IdentityNotificationTemplates templates = IdentityNotificationTemplates.of(tenantDomain);
        String username = stringOf(props.get(USER_NAME));
        if (!templates.enabled() || isBlank(username)) {
            // Not configured, or no user to look up (e.g. an arbitrary address): stock behaviour.
            super.handleEvent(event);
            return;
        }

        Map<String, String> claims = claimsOf(props, username, tenantDomain);
        String explicitSendTo = stringOf(props.get(SEND_TO));
        Recipient recipient = UserProfileResolver.fromClaims(username, claims, explicitSendTo);
        String claimEmail = claims.get(ChannelSettings.get().emailClaim());
        boolean toOtherAddress = !isBlank(explicitSendTo) && !explicitSendTo.equalsIgnoreCase(nvl(claimEmail));

        NotificationChannel channel;
        if (templates.isEmailOnly(templateType) || toOtherAddress) {
            // Verifying an email address only makes sense by email.
            channel = NotificationChannel.EMAIL;
        } else {
            channel = recipient.effectiveChannel();
        }
        String language = recipient.getLanguage();
        String reference = templateType + " for " + username;
        if (log.isDebugEnabled()) {
            log.debug("Identity notification " + reference + ": preferred " + recipient.getPreferredChannel()
                    + ", using " + channel + ", language " + language);
        }

        boolean smsQueued = false;
        if (channel != null && channel.includesSms()) {
            smsQueued = sendSms(event, props, claims, templates, templateType, language, recipient, reference);
        }
        if (channel == null || channel.includesEmail() || (!smsQueued && recipient.getEmail() != null)) {
            if (channel == NotificationChannel.SMS) {
                log.warn("SMS for " + reference + " could not be sent; sending the email instead.");
            }
            sendEmail(event, props, claims, templates, templateType, language, recipient, reference);
        } else if (!smsQueued) {
            log.warn("Identity notification " + reference + " was not delivered: SMS failed and the user has no "
                    + "email address.");
        }
    }

    private void sendEmail(Event event, Map<String, Object> props, Map<String, String> claims,
                           IdentityNotificationTemplates templates, String templateType, String language,
                           Recipient recipient, String reference) throws IdentityEventException {
        if (WorkflowNotifierConstants.LANG_ENGLISH.equals(language)) {
            super.handleEvent(event);
            return;
        }
        String subject = templates.text(templateType, language, IdentityNotificationTemplates.SUBJECT);
        String body = templates.text(templateType, language, IdentityNotificationTemplates.BODY);
        if (subject == null || body == null || recipient.getEmail() == null) {
            if (recipient.getEmail() != null) {
                log.warn("No '" + language + "' email template for " + templateType + " in IdentityNotifications; "
                        + "sending the English email instead.");
            }
            super.handleEvent(event);
            return;
        }
        try {
            Map<String, String> placeholderData = placeholderData(props);
            EmailTemplate template = template(templateType, language, subject, body, "text/html");
            Notification notification = build(template, placeholderData, claims, recipient.getEmail(),
                    stringOf(props.get(SEND_FROM)));
            placeholderData.put(STREAM_ID_KEY, getStreamDefinitionID(event));
            publishToStream(notification, placeholderData);
            if (log.isDebugEnabled()) {
                log.debug("Sent the '" + language + "' email " + reference);
            }
        } catch (RuntimeException | LinkageError e) {
            log.error("Could not send the '" + language + "' email " + reference + "; sending English instead.", e);
            super.handleEvent(event);
        }
    }

    private boolean sendSms(Event event, Map<String, Object> props, Map<String, String> claims,
                            IdentityNotificationTemplates templates, String templateType, String language,
                            Recipient recipient, String reference) {
        if (recipient.getMobile() == null) {
            return false;
        }
        String smsTemplate = templates.smsText(templateType, language);
        if (smsTemplate == null) {
            log.warn("No SMS text for " + templateType + " in IdentityNotifications; SMS " + reference + " skipped.");
            return false;
        }
        String message;
        try {
            Map<String, String> placeholderData = placeholderData(props);
            EmailTemplate template = template(templateType, language, "", smsTemplate, "text/plain");
            message = build(template, placeholderData, claims, recipient.getMobile(), null).getBody();
        } catch (RuntimeException | LinkageError e) {
            // Stock utilities unavailable or changed: plain substitution of the event and claim values.
            if (log.isDebugEnabled()) {
                log.debug("Stock placeholder resolution failed for the SMS " + reference + ": " + e);
            }
            message = simpleRender(smsTemplate, placeholderData(props), claims);
        }
        return SmsSender.sendAsync(recipient.getMobile(), message, reference);
    }

    /** Placeholder values as the stock NotificationUtil.buildNotification prepares them. */
    private static Map<String, String> placeholderData(Map<String, Object> props) {
        Map<String, String> data = new HashMap<>();
        for (Map.Entry<String, Object> entry : props.entrySet()) {
            if (entry.getValue() instanceof String) {
                data.put(entry.getKey(), (String) entry.getValue());
            }
        }
        data.put("current-year", String.valueOf(Calendar.getInstance().get(Calendar.YEAR)));
        data.putIfAbsent("organization-name", nvl(stringOf(props.get(TENANT_DOMAIN))));
        return data;
    }

    private static EmailTemplate template(String type, String language, String subject, String body,
                                          String contentType) {
        EmailTemplate template = new EmailTemplate();
        template.setTemplateType(type);
        template.setTemplateDisplayName(type);
        template.setLocale(WorkflowNotifierConstants.LANG_AMHARIC.equals(language) ? "am_ET" : "en_US");
        template.setSubject(subject);
        template.setBody(body);
        template.setFooter("");
        template.setEmailContentType(contentType);
        return template;
    }

    /** Resolves placeholders exactly as the stock handler does (claims, server URLs, branding, url: encoding). */
    private static Notification build(EmailTemplate template, Map<String, String> placeholderData,
                                      Map<String, String> claims, String sendTo, String sendFrom) {
        Map<String, String> values = NotificationUtil.getPlaceholderValues(template, placeholderData, claims);
        Notification.EmailNotificationBuilder builder = new Notification.EmailNotificationBuilder(sendTo);
        builder.setSendFrom(sendFrom);
        builder.setTemplate(template);
        builder.setPlaceHolderData(values);
        return builder.build();
    }

    private static String simpleRender(String text, Map<String, String> data, Map<String, String> claims) {
        Matcher matcher = WSO2_PLACEHOLDER.matcher(text);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String key = matcher.group(2);
            String value = data.get(key);
            if (value == null && key.startsWith("user.claim.")) {
                value = claims.get("http://wso2.org/claims/" + key.substring("user.claim.".length()));
            }
            value = nvl(value);
            if (matcher.group(1) != null) {
                value = URLEncoder.encode(value, StandardCharsets.UTF_8);
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /** All claims of the user, read the way the stock handler reads them, plus any preference claims it missed. */
    private static Map<String, String> claimsOf(Map<String, Object> props, String username, String tenantDomain) {
        Map<String, String> claims = null;
        Object manager = props.get(USER_STORE_MANAGER);
        try {
            if (manager instanceof UserStoreManager) {
                claims = NotificationUtil.getUserClaimValues(username, (UserStoreManager) manager);
            } else {
                claims = NotificationUtil.getUserClaimValues(username, stringOf(props.get(USER_STORE_DOMAIN)),
                        tenantDomain);
            }
        } catch (Exception | LinkageError e) {
            log.warn("Could not read the claims of user '" + username + "': " + e);
        }
        Map<String, String> result = claims == null ? new HashMap<>() : new HashMap<>(claims);
        if (manager instanceof UserStoreManager) {
            ChannelSettings settings = ChannelSettings.get();
            for (String uri : new String[]{settings.channelClaim(), settings.languageClaim(), settings.mobileClaim()}) {
                if (!result.containsKey(uri)) {
                    try {
                        String value = ((UserStoreManager) manager).getUserClaimValue(username, uri, null);
                        if (value != null) {
                            result.put(uri, value);
                        }
                    } catch (UserStoreException e) {
                        if (log.isDebugEnabled()) {
                            log.debug("Claim " + uri + " of " + username + " unreadable: " + e.getMessage());
                        }
                    }
                }
            }
        }
        return result.isEmpty() ? Collections.emptyMap() : result;
    }

    private static String stringOf(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static String nvl(String value) {
        return value == null ? "" : value;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
