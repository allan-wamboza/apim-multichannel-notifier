package com.sybyl.apim.notifier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.json.simple.JSONArray;
import org.json.simple.JSONObject;
import org.wso2.carbon.apimgt.api.APIManagementException;
import org.wso2.carbon.apimgt.api.model.Workflow;
import org.wso2.carbon.apimgt.impl.dao.ApiMgtDAO;
import org.wso2.carbon.apimgt.impl.dto.WorkflowDTO;
import org.wso2.carbon.apimgt.impl.notification.NotificationDTO;
import org.wso2.carbon.apimgt.impl.notification.NotificationExecutor;
import org.wso2.carbon.apimgt.impl.notification.NotifierConstants;
import org.wso2.carbon.apimgt.impl.notification.exception.NotificationException;
import org.wso2.carbon.apimgt.impl.utils.APIUtil;
import org.wso2.carbon.apimgt.impl.workflow.WorkflowStatus;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static com.sybyl.apim.notifier.WorkflowNotifierConstants.METADATA_KEY;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.PROP_CONTEXT;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.PROP_REQUESTERS;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.TYPE_APPROVED;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.TYPE_PENDING;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.TYPE_REJECTED;

/**
 * Glue between the workflow executors and the notification framework.
 * <p>
 * An executor calls the four hooks around the stock logic:
 * <pre>
 *   beforeExecute(dto)  -> super.execute(dto)  -> afterExecute(dto)          (request raised)
 *   beforeComplete(dto) -> super.complete(dto) -> afterComplete(outcome)     (admin approved / rejected)
 * </pre>
 * No hook ever throws: a mail or SMS problem must not block or roll back an application, a subscription or an API
 * lifecycle change. Failures are logged and the workflow carries on.
 */
public final class WorkflowNotificationDispatcher {

    private static final Log log = LogFactory.getLog(WorkflowNotificationDispatcher.class);
    private static final String SUPER_TENANT_DOMAIN = "carbon.super";

    private WorkflowNotificationDispatcher() {
    }

    /** What {@link #beforeComplete} collected, to be sent once the completion has succeeded. */
    public static final class Outcome {
        private final String notificationType;
        private final String tenantDomain;
        private final int tenantId;
        private final Map<String, String> context;
        private final List<Recipient> requesters;

        private Outcome(String notificationType, String tenantDomain, int tenantId, Map<String, String> context,
                        List<Recipient> requesters) {
            this.notificationType = notificationType;
            this.tenantDomain = tenantDomain;
            this.tenantId = tenantId;
            this.context = context;
            this.requesters = requesters;
        }
    }

    /**
     * Captures who asked for what and parks it in the workflow metadata, so it is still known when the admin
     * decides. Must run before {@code super.execute()}, which is what persists the metadata.
     */
    public static void beforeExecute(WorkflowDTO dto, String executorType) {
        try {
            Map<String, String> context = WorkflowContext.fromRequest(dto, executorType);
            if (dto.getMetadata() == null) {
                dto.setMetadata(new JSONObject());
            }
            dto.setMetadata(METADATA_KEY, WorkflowContext.toJson(context));
        } catch (Exception | LinkageError e) {
            log.warn("Could not capture the notification context of workflow "
                    + dto.getExternalWorkflowReference() + ": " + e, e);
        }
    }

    /**
     * Tells the admins that a request is waiting. Does nothing when the stock executor resolved the request on the
     * spot, as the API state change executor does for transitions that are not in its stateList.
     */
    public static void afterExecute(WorkflowDTO dto, String executorType) {
        try {
            if (!WorkflowStatus.CREATED.equals(dto.getStatus())) {
                return;
            }
            String tenantDomain = tenantDomainOf(dto);
            if (!isConfigured(tenantDomain, TYPE_PENDING)) {
                return;
            }
            Map<String, String> context = WorkflowContext.fromMetadata(dto.getMetadata());
            if (context == null) {
                context = WorkflowContext.fromRequest(dto, executorType);
            }
            context.put(WorkflowContext.STATUS, String.valueOf(dto.getStatus()));
            putIfPresent(context, WorkflowContext.DESCRIPTION, dto.getWorkflowDescription());
            int tenantId = tenantIdOf(dto, tenantDomain);
            dispatch(TYPE_PENDING, tenantDomain, tenantId, context, requesters(context, tenantId));
        } catch (Exception | LinkageError e) {
            log.error("Could not send the pending-approval notification for workflow "
                    + dto.getExternalWorkflowReference() + ": " + e, e);
        }
    }

    /**
     * Collects everything the outcome email needs. This has to happen before {@code super.complete()}, because
     * completing can remove what we would look up afterwards: a rejected sign-up deletes the user (and the email
     * claim with it), an approved deletion removes the application.
     *
     * @return what to send, or {@code null} when there is nothing to send
     */
    public static Outcome beforeComplete(WorkflowDTO dto, String executorType) {
        try {
            String notificationType;
            if (WorkflowStatus.APPROVED.equals(dto.getStatus())) {
                notificationType = TYPE_APPROVED;
            } else if (WorkflowStatus.REJECTED.equals(dto.getStatus())) {
                notificationType = TYPE_REJECTED;
            } else {
                return null;
            }
            String tenantDomain = tenantDomainOf(dto);
            if (!isConfigured(tenantDomain, notificationType)) {
                return null;
            }

            // The DTO built by the Admin REST API has the admin's note as its description. The stored row still
            // has the original request text, which lets us tell the two apart.
            Workflow stored = storedWorkflow(dto.getExternalWorkflowReference());
            Map<String, String> context = stored == null ? null : WorkflowContext.fromMetadata(stored.getMetadata());
            if (context == null) {
                context = WorkflowContext.fromMetadata(dto.getMetadata());
            }
            if (context == null) {
                // Raised before this extension was deployed. Only the sign-up requester can still be worked out.
                context = WorkflowContext.fromRequest(dto, executorType);
                if (log.isDebugEnabled()) {
                    log.debug("Workflow " + dto.getExternalWorkflowReference() + " has no stored notification "
                            + "context; it was raised before the email executors were engaged.");
                }
            }
            String requestText = stored == null ? null : stored.getWorkflowStatusDesc();
            String currentText = dto.getWorkflowDescription();
            putIfPresent(context, WorkflowContext.DESCRIPTION, requestText);
            if (currentText != null && !currentText.equals(requestText)) {
                putIfPresent(context, WorkflowContext.COMMENT, currentText);
            }
            context.put(WorkflowContext.STATUS, String.valueOf(dto.getStatus()));

            int tenantId = tenantIdOf(dto, tenantDomain);
            return new Outcome(notificationType, tenantDomain, tenantId, context, requesters(context, tenantId));
        } catch (Exception | LinkageError e) {
            log.error("Could not prepare the outcome notification for workflow "
                    + dto.getExternalWorkflowReference() + ": " + e, e);
            return null;
        }
    }

    /** Sends what {@link #beforeComplete} prepared. Call it only after {@code super.complete()} returned. */
    public static void afterComplete(Outcome outcome) {
        if (outcome == null) {
            return;
        }
        try {
            dispatch(outcome.notificationType, outcome.tenantDomain, outcome.tenantId, outcome.context,
                    outcome.requesters);
        } catch (Exception | LinkageError e) {
            log.error("Could not send the '" + outcome.notificationType + "' notification for workflow "
                    + outcome.context.get(WorkflowContext.EXTERNAL_REFERENCE) + ": " + e, e);
        }
    }

    /**
     * Hands over to the stock {@link NotificationExecutor}, which finds the notifiers registered for the type in
     * tenant-conf.json, merges their settings into the DTO properties and runs each on its own thread.
     */
    private static void dispatch(String notificationType, String tenantDomain, int tenantId,
                                 Map<String, String> context, List<Recipient> requesters)
            throws NotificationException {
        Properties properties = new Properties();
        properties.put(PROP_CONTEXT, context);
        properties.put(PROP_REQUESTERS, requesters);
        NotificationDTO notification = new NotificationDTO(properties, notificationType);
        notification.setTenantDomain(tenantDomain);
        notification.setTenantID(tenantId);
        new NotificationExecutor().sendAsyncNotifications(notification);
    }

    /** True when notifications are switched on for the tenant and a notifier is registered for the type. */
    private static boolean isConfigured(String tenantDomain, String notificationType) throws APIManagementException {
        JSONObject tenantConfig = APIUtil.getTenantConfig(tenantDomain);
        if (tenantConfig == null) {
            return false;
        }
        Object enabled = tenantConfig.get(NotifierConstants.NOTIFICATIONS_ENABLED);
        if (enabled == null || !Boolean.parseBoolean(String.valueOf(enabled).trim())) {
            return false;
        }
        Object notifications = tenantConfig.get(NotifierConstants.Notifications_KEY);
        if (notifications instanceof JSONArray) {
            for (Object entry : (JSONArray) notifications) {
                if (entry instanceof Map && notificationType.equals(((Map<?, ?>) entry).get(NotifierConstants.TYPE_KEY))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The requester's contact details and preferences. Read before the completion runs, because a rejected sign-up
     * deletes the user (and the profile with it).
     */
    private static List<Recipient> requesters(Map<String, String> context, int tenantId) {
        String requester = context.get(WorkflowContext.REQUESTER);
        if (WorkflowContext.isBlank(requester)) {
            return Collections.emptyList();
        }
        Recipient profile = UserProfileResolver.profileOf(requester, tenantId);
        if (!profile.isReachable()) {
            log.warn("User '" + requester + "' has no email address or mobile number on record; they will not be "
                    + "notified about workflow " + context.get(WorkflowContext.EXTERNAL_REFERENCE) + ".");
            return Collections.emptyList();
        }
        return Collections.singletonList(profile);
    }

    private static Workflow storedWorkflow(String externalReference) {
        if (WorkflowContext.isBlank(externalReference)) {
            return null;
        }
        try {
            return ApiMgtDAO.getInstance().getworkflowReferenceByExternalWorkflowReference(externalReference);
        } catch (Exception | LinkageError e) {
            log.warn("Could not read the stored workflow " + externalReference + ": " + e);
            return null;
        }
    }

    private static String tenantDomainOf(WorkflowDTO dto) {
        return WorkflowContext.isBlank(dto.getTenantDomain()) ? SUPER_TENANT_DOMAIN : dto.getTenantDomain();
    }

    private static int tenantIdOf(WorkflowDTO dto, String tenantDomain) {
        // 0 is not a valid tenant id (super tenant is -1234), so it means "not set on the DTO".
        return dto.getTenantId() != 0 ? dto.getTenantId() : APIUtil.getTenantIdFromTenantDomain(tenantDomain);
    }

    private static void putIfPresent(Map<String, String> context, String key, String value) {
        if (!WorkflowContext.isBlank(value)) {
            context.put(key, value);
        }
    }
}
