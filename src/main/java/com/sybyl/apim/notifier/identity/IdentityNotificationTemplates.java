package com.sybyl.apim.notifier.identity;

import com.sybyl.apim.notifier.WorkflowNotifierConstants;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.json.simple.JSONObject;
import org.wso2.carbon.apimgt.impl.utils.APIUtil;

import java.util.Collection;
import java.util.Locale;
import java.util.Map;

/**
 * Texts for the WSO2 identity notifications (AskPassword, PasswordReset, AccountLock ...), kept in the tenant's
 * Advanced configuration (Admin Portal &gt; Settings &gt; Advanced) under the top-level key
 * {@code "IdentityNotifications"}:
 * <pre>
 * "IdentityNotifications": {
 *   "Enabled": true,
 *   "EmailOnlyTemplateTypes": ["EmailConfirm"],
 *   "Templates": {
 *     "AskPassword": {
 *       "am": { "Subject": "...", "Body": "&lt;html&gt;...", "Sms": "..." },
 *       "en": { "Sms": "..." }
 *     }
 *   }
 * }
 * </pre>
 * English email keeps coming from the stock email templates in the registry (Carbon console), so "en" only needs
 * an "Sms" text. Template types are matched without regard to case. Placeholders use the WSO2 syntax:
 * {@code {{user-name}}}, {@code {{confirmation-code}}}, {@code {{url:user-name}}}, {@code {{user.claim.givenname}}} ...
 */
final class IdentityNotificationTemplates {

    private static final Log log = LogFactory.getLog(IdentityNotificationTemplates.class);

    static final String ROOT_KEY = "IdentityNotifications";
    static final String SUBJECT = "Subject";
    static final String BODY = "Body";
    static final String SMS = "Sms";

    private final Map<?, ?> root;

    private IdentityNotificationTemplates(Map<?, ?> root) {
        this.root = root;
    }

    /** Reads the tenant's configuration; an absent section yields an object with nothing configured. */
    static IdentityNotificationTemplates of(String tenantDomain) {
        try {
            JSONObject tenantConfig = APIUtil.getTenantConfig(tenantDomain);
            Object section = tenantConfig == null ? null : tenantConfig.get(ROOT_KEY);
            if (section instanceof Map) {
                return new IdentityNotificationTemplates((Map<?, ?>) section);
            }
        } catch (Exception | LinkageError e) {
            log.warn("Could not read '" + ROOT_KEY + "' from the advanced configuration of tenant " + tenantDomain
                    + ": " + e);
        }
        return new IdentityNotificationTemplates(null);
    }

    /** False when the section is missing or "Enabled" is false: the stock behaviour then applies unchanged. */
    boolean enabled() {
        if (root == null) {
            return false;
        }
        Object enabled = root.get("Enabled");
        return enabled == null || Boolean.parseBoolean(String.valueOf(enabled).trim());
    }

    /**
     * Types that always go by email whatever the user prefers, typically because they verify an email address.
     * Default: EmailConfirm.
     */
    boolean isEmailOnly(String templateType) {
        Object types = root == null ? null : root.get("EmailOnlyTemplateTypes");
        if (types == null) {
            return "EmailConfirm".equalsIgnoreCase(templateType);
        }
        Iterable<?> list = types instanceof Collection ? (Collection<?>) types
                : java.util.Arrays.asList(String.valueOf(types).split(","));
        for (Object type : list) {
            if (type != null && String.valueOf(type).trim().equalsIgnoreCase(templateType)) {
                return true;
            }
        }
        return false;
    }

    /** A text, or null when not configured. */
    String text(String templateType, String language, String key) {
        Map<?, ?> forLanguage = languageEntry(templateType, language);
        Object value = forLanguage == null ? null : forLanguage.get(key);
        return value == null || String.valueOf(value).trim().isEmpty() ? null : String.valueOf(value);
    }

    /** The SMS text in the language, falling back to English. */
    String smsText(String templateType, String language) {
        String text = text(templateType, language, SMS);
        if (text == null && !WorkflowNotifierConstants.LANG_ENGLISH.equals(language)) {
            text = text(templateType, WorkflowNotifierConstants.LANG_ENGLISH, SMS);
        }
        return text;
    }

    private Map<?, ?> languageEntry(String templateType, String language) {
        if (root == null || templateType == null) {
            return null;
        }
        Object templates = root.get("Templates");
        if (!(templates instanceof Map)) {
            return null;
        }
        Object forType = ((Map<?, ?>) templates).get(templateType);
        if (forType == null) {
            String wanted = templateType.toLowerCase(Locale.ROOT);
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) templates).entrySet()) {
                if (String.valueOf(entry.getKey()).toLowerCase(Locale.ROOT).equals(wanted)) {
                    forType = entry.getValue();
                    break;
                }
            }
        }
        if (!(forType instanceof Map)) {
            return null;
        }
        Object forLanguage = ((Map<?, ?>) forType).get(language);
        return forLanguage instanceof Map ? (Map<?, ?>) forLanguage : null;
    }
}
