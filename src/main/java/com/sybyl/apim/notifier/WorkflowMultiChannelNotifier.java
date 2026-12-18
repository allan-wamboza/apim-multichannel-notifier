package com.sybyl.apim.notifier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.wso2.carbon.apimgt.impl.notification.NotificationDTO;
import org.wso2.carbon.apimgt.impl.notification.Notifier;
import org.wso2.carbon.apimgt.impl.notification.exception.NotificationException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static com.sybyl.apim.notifier.WorkflowNotifierConstants.CONF_ADMIN_EMAILS;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.CONF_ADMIN_LANGUAGE;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.CONF_ADMIN_MOBILES;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.CONF_ADMIN_ROLES;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.CONF_NOTIFY_ADMINS;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.CONF_NOTIFY_REQUESTER;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.CONF_SKIP_WORKFLOW_TYPES;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.PROP_CONTEXT;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.PROP_REQUESTERS;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.TYPE_PENDING;

/**
 * Email and SMS notifier for API Manager approval workflows.
 * <p>
 * It plugs into the same extension point as the stock {@code NewAPIVersionEmailNotifier}: it extends
 * {@link Notifier} and is registered under {@code "Notifications"} in tenant-conf.json. Each person is reached on
 * the channel of their {@code preferredChannel} claim (email, sms or both; default email) and in the language of
 * their {@code preferredLanguage} claim (en or am; default en). See {@link MultiChannelDelivery}.
 * <p>
 * One class serves three notification types:
 * <ul>
 *   <li>{@code workflow_pending}  - a request is waiting for approval (default recipients: admins)</li>
 *   <li>{@code workflow_approved} - the admin approved it (default recipient: the requester)</li>
 *   <li>{@code workflow_rejected} - the admin rejected it (default recipient: the requester)</li>
 * </ul>
 * Renamed from {@code WorkflowEmailNotifier} in version 2: tenant-conf.json entries must name this class.
 */
public class WorkflowMultiChannelNotifier extends Notifier {

    private static final Log log = LogFactory.getLog(WorkflowMultiChannelNotifier.class);

    @Override
    public void sendNotifications(NotificationDTO notificationDTO) throws NotificationException {
        Properties config = notificationDTO.getProperties();
        Map<String, String> context = contextOf(config);
        if (context == null) {
            log.warn("Notification of type '" + notificationDTO.getType() + "' carries no workflow context. "
                    + "WorkflowMultiChannelNotifier only handles the workflow_* notification types.");
            return;
        }
        String workflowType = context.get(WorkflowContext.WORKFLOW_TYPE);
        if (toList(config.get(CONF_SKIP_WORKFLOW_TYPES)).contains(workflowType)) {
            if (log.isDebugEnabled()) {
                log.debug(workflowType + " is listed under " + CONF_SKIP_WORKFLOW_TYPES + "; nothing sent.");
            }
            return;
        }

        List<Recipient> recipients = resolveRecipients(notificationDTO, config);
        String notificationType = notificationDTO.getType();
        String reference = workflowType + " request " + context.get(WorkflowContext.EXTERNAL_REFERENCE);
        MultiChannelDelivery.deliver(notificationType, config, workflowType, new MultiChannelDelivery.Values() {
            @Override
            public Map<String, String> values(String language) {
                return Localization.workflowValues(context, notificationType, language);
            }

            @Override
            public Map<String, String> rawValues(String language, Map<String, String> values) {
                return Collections.singletonMap("details", Localization.detailsTable(values, language));
            }
        }, recipients, tenantDomainOf(notificationDTO, context), reference);
    }

    /**
     * Decides who is notified. Admins by default for pending requests, the requester for outcomes; both
     * switches can be set explicitly with NotifyAdmins / NotifyRequester.
     */
    protected List<Recipient> resolveRecipients(NotificationDTO notificationDTO, Properties config) {
        boolean pending = TYPE_PENDING.equals(notificationDTO.getType());
        List<Recipient> recipients = new ArrayList<>();

        if (flag(config.get(CONF_NOTIFY_ADMINS), pending)) {
            String adminLanguage = Recipient.parseLanguage(stringOf(config.get(CONF_ADMIN_LANGUAGE)),
                    ChannelSettings.get().defaultLanguage());
            for (String address : toList(config.get(CONF_ADMIN_EMAILS))) {
                if (UserProfileResolver.isEmail(address)) {
                    recipients.add(Recipient.ofEmail(address, adminLanguage));
                } else {
                    log.warn("Ignoring invalid address '" + address + "' in " + CONF_ADMIN_EMAILS);
                }
            }
            for (String mobile : toList(config.get(CONF_ADMIN_MOBILES))) {
                if (UserProfileResolver.isMobile(mobile)) {
                    recipients.add(Recipient.ofMobile(mobile, adminLanguage));
                } else {
                    log.warn("Ignoring invalid number '" + Recipient.mask(mobile) + "' in " + CONF_ADMIN_MOBILES);
                }
            }
            List<String> roles = toList(config.get(CONF_ADMIN_ROLES));
            int tenantId = notificationDTO.getTenantID();
            if (roles.isEmpty() && recipients.isEmpty()) {
                // Nothing configured: fall back to the members of the tenant's admin role.
                roles = Collections.singletonList(UserProfileResolver.adminRoleOf(tenantId));
            }
            recipients.addAll(UserProfileResolver.profilesOfRoles(roles, tenantId));
        }

        if (flag(config.get(CONF_NOTIFY_REQUESTER), !pending)) {
            Object requesters = config.get(PROP_REQUESTERS);
            if (requesters instanceof Collection) {
                for (Object requester : (Collection<?>) requesters) {
                    if (requester instanceof Recipient) {
                        recipients.add((Recipient) requester);
                    }
                }
            }
        }
        return recipients;
    }

    private static Map<String, String> contextOf(Properties config) {
        Object context = config.get(PROP_CONTEXT);
        if (!(context instanceof Map)) {
            return null;
        }
        Map<String, String> copy = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : ((Map<?, ?>) context).entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                copy.put(String.valueOf(entry.getKey()), String.valueOf(entry.getValue()));
            }
        }
        return copy;
    }

    static String tenantDomainOf(NotificationDTO notificationDTO, Map<String, String> context) {
        if (!WorkflowContext.isBlank(notificationDTO.getTenantDomain())) {
            return notificationDTO.getTenantDomain();
        }
        String fromContext = context == null ? null : context.get(WorkflowContext.TENANT_DOMAIN);
        return WorkflowContext.isBlank(fromContext) ? "carbon.super" : fromContext;
    }

    private static String stringOf(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    /** Accepts JSON booleans as well as "true"/"false" strings. */
    private static boolean flag(Object value, boolean defaultValue) {
        if (value == null || String.valueOf(value).trim().isEmpty()) {
            return defaultValue;
        }
        return Boolean.parseBoolean(String.valueOf(value).trim());
    }

    /** Accepts a JSON array or a comma separated string. */
    static List<String> toList(Object value) {
        List<String> items = new ArrayList<>();
        if (value instanceof Collection) {
            for (Object item : (Collection<?>) value) {
                if (item != null && !String.valueOf(item).trim().isEmpty()) {
                    items.add(String.valueOf(item).trim());
                }
            }
        } else if (value != null) {
            for (String item : String.valueOf(value).split(",")) {
                if (!item.trim().isEmpty()) {
                    items.add(item.trim());
                }
            }
        }
        return items;
    }
}
