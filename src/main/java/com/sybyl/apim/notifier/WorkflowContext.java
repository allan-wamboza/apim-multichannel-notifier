package com.sybyl.apim.notifier;

import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;
import org.wso2.carbon.apimgt.api.model.Application;
import org.wso2.carbon.apimgt.impl.dto.APIRevisionWorkflowDTO;
import org.wso2.carbon.apimgt.impl.dto.ApplicationRegistrationWorkflowDTO;
import org.wso2.carbon.apimgt.impl.dto.ApplicationWorkflowDTO;
import org.wso2.carbon.apimgt.impl.dto.SubscriptionWorkflowDTO;
import org.wso2.carbon.apimgt.impl.dto.WorkflowDTO;
import org.wso2.carbon.apimgt.impl.workflow.APIStateWorkflowDTO;
import org.wso2.carbon.utils.multitenancy.MultitenantUtils;

import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_API_PRODUCT_STATE;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_API_STATE;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_APPLICATION_CREATION;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_APPLICATION_DELETION;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_APPLICATION_REGISTRATION_PRODUCTION;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_APPLICATION_REGISTRATION_SANDBOX;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_APPLICATION_UPDATE;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_REVISION_DEPLOYMENT;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_SUBSCRIPTION_CREATION;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_SUBSCRIPTION_DELETION;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_SUBSCRIPTION_UPDATE;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_USER_SIGNUP;

/**
 * Flattens a workflow request into a {@code Map<String, String>}.
 * <p>
 * The typed DTO (application, API, subscriber ...) only exists while the request is being raised. When the admin
 * approves or rejects it later, API Manager rebuilds a bare DTO from the AM_WORKFLOWS row. So the map is built at
 * request time, stored as JSON in the workflow metadata, and read back at completion time. Every key in the map is
 * usable as a <code>${placeholder}</code> in the email title and template.
 */
public final class WorkflowContext {

    // Keys present for every workflow
    public static final String WORKFLOW_TYPE = "workflowType";
    public static final String WORKFLOW_LABEL = "workflowLabel";
    public static final String WORKFLOW_REFERENCE = "workflowReference";
    public static final String EXTERNAL_REFERENCE = "externalReference";
    public static final String TENANT_DOMAIN = "tenantDomain";
    public static final String REQUESTER = "requester";
    public static final String REQUESTED_TIME = "requestedTime";
    public static final String SUMMARY = "summary";

    // Keys added by the dispatcher just before sending
    public static final String STATUS = "status";
    public static final String OUTCOME = "outcome";
    public static final String DESCRIPTION = "description";
    public static final String COMMENT = "comment";

    // Keys that depend on the workflow
    public static final String APPLICATION_NAME = "applicationName";
    public static final String APPLICATION_TIER = "applicationTier";
    public static final String KEY_TYPE = "keyType";
    public static final String API_NAME = "apiName";
    public static final String API_VERSION = "apiVersion";
    public static final String API_CONTEXT = "apiContext";
    public static final String API_PROVIDER = "apiProvider";
    public static final String TIER = "tier";
    public static final String REQUESTED_TIER = "requestedTier";
    public static final String CURRENT_STATE = "currentState";
    public static final String ACTION = "action";
    public static final String ENVIRONMENT = "environment";
    public static final String REVISION_ID = "revisionId";

    private WorkflowContext() {
    }

    /**
     * Builds the context from the DTO handed to {@code WorkflowExecutor.execute()}.
     *
     * @param dto          workflow DTO; the typed subclass is used when available
     * @param executorType type reported by the executor, used when the DTO does not carry one
     */
    public static Map<String, String> fromRequest(WorkflowDTO dto, String executorType) {
        Map<String, String> ctx = new LinkedHashMap<>();
        String type = isBlank(dto.getWorkflowType()) ? executorType : dto.getWorkflowType();
        put(ctx, WORKFLOW_TYPE, type);
        put(ctx, WORKFLOW_LABEL, labelOf(type));
        put(ctx, WORKFLOW_REFERENCE, dto.getWorkflowReference());
        put(ctx, EXTERNAL_REFERENCE, dto.getExternalWorkflowReference());
        put(ctx, TENANT_DOMAIN, dto.getTenantDomain());
        if (dto.getCreatedTime() > 0) {
            put(ctx, REQUESTED_TIME, new SimpleDateFormat("yyyy-MM-dd HH:mm z").format(new Date(dto.getCreatedTime())));
        }

        if (dto instanceof SubscriptionWorkflowDTO) {
            SubscriptionWorkflowDTO sub = (SubscriptionWorkflowDTO) dto;
            put(ctx, REQUESTER, sub.getSubscriber());
            put(ctx, APPLICATION_NAME, sub.getApplicationName());
            put(ctx, API_NAME, sub.getApiName());
            put(ctx, API_VERSION, sub.getApiVersion());
            put(ctx, API_CONTEXT, sub.getApiContext());
            put(ctx, API_PROVIDER, sub.getApiProvider());
            put(ctx, TIER, sub.getTierName());
            put(ctx, REQUESTED_TIER, sub.getRequestedTierName());
        } else if (dto instanceof ApplicationRegistrationWorkflowDTO) {
            ApplicationRegistrationWorkflowDTO reg = (ApplicationRegistrationWorkflowDTO) dto;
            Application app = reg.getApplication();
            put(ctx, REQUESTER, firstNonBlank(reg.getUserName(), ownerOf(app)));
            put(ctx, KEY_TYPE, reg.getKeyType());
            addApplication(ctx, app);
        } else if (dto instanceof ApplicationWorkflowDTO) {
            ApplicationWorkflowDTO appDto = (ApplicationWorkflowDTO) dto;
            // For an update request getApplication() is the requested state; report the application under the name
            // its owner currently knows it by. getExistingApplication() only exists in packs that have that workflow.
            Application current = existingApplicationOf(appDto);
            Application app = current != null ? current : appDto.getApplication();
            put(ctx, REQUESTER, firstNonBlank(appDto.getUserName(), ownerOf(app)));
            addApplication(ctx, app);
        } else if (dto instanceof APIStateWorkflowDTO) {
            APIStateWorkflowDTO state = (APIStateWorkflowDTO) dto;
            // The invoker is the publisher who pressed the lifecycle button; fall back to the API provider.
            put(ctx, REQUESTER, firstNonBlank(state.getInvoker(), state.getApiProvider()));
            put(ctx, API_NAME, state.getApiName());
            put(ctx, API_VERSION, state.getApiVersion());
            put(ctx, API_CONTEXT, state.getApiContext());
            put(ctx, API_PROVIDER, state.getApiProvider());
            put(ctx, CURRENT_STATE, state.getApiCurrentState());
            put(ctx, ACTION, state.getApiLCAction());
        } else if (dto instanceof APIRevisionWorkflowDTO) {
            APIRevisionWorkflowDTO rev = (APIRevisionWorkflowDTO) dto;
            put(ctx, REQUESTER, firstNonBlank(rev.getUserName(), rev.getApiProvider()));
            put(ctx, API_NAME, rev.getApiName());
            put(ctx, API_VERSION, rev.getApiVersion());
            put(ctx, API_PROVIDER, rev.getApiProvider());
            put(ctx, ENVIRONMENT, rev.getEnvironment());
            put(ctx, REVISION_ID, rev.getRevisionId());
        } else if (WF_USER_SIGNUP.equals(type)) {
            // Sign-up uses the plain WorkflowDTO; the reference is the new user's name.
            put(ctx, REQUESTER, dto.getWorkflowReference());
        }

        put(ctx, SUMMARY, summaryOf(type, ctx));
        return ctx;
    }

    /** Serialises the context for storage in the workflow metadata. */
    public static String toJson(Map<String, String> ctx) {
        return JSONObject.toJSONString(ctx);
    }

    /**
     * Reads the context back from workflow metadata.
     *
     * @return the stored context, or {@code null} when the request was raised without this extension in place
     */
    public static Map<String, String> fromMetadata(Map<?, ?> metadata) {
        if (metadata == null) {
            return null;
        }
        Object stored = metadata.get(WorkflowNotifierConstants.METADATA_KEY);
        if (stored == null) {
            stored = metadata.get(WorkflowNotifierConstants.LEGACY_METADATA_KEY);
        }
        if (stored == null) {
            return null;
        }
        Object parsed = stored;
        if (stored instanceof String) {
            try {
                parsed = new JSONParser().parse((String) stored);
            } catch (ParseException e) {
                return null;
            }
        }
        if (!(parsed instanceof Map)) {
            return null;
        }
        Map<String, String> ctx = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : ((Map<?, ?>) parsed).entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                ctx.put(String.valueOf(entry.getKey()), String.valueOf(entry.getValue()));
            }
        }
        return ctx;
    }

    /** Human readable name of a workflow type, e.g. "Subscription creation". */
    public static String labelOf(String type) {
        if (type == null) {
            return "Workflow";
        }
        switch (type) {
            case WF_USER_SIGNUP:
                return "User sign-up";
            case WF_APPLICATION_CREATION:
                return "Application creation";
            case WF_APPLICATION_UPDATE:
                return "Application update";
            case WF_APPLICATION_DELETION:
                return "Application deletion";
            case WF_APPLICATION_REGISTRATION_PRODUCTION:
                return "Production key generation";
            case WF_APPLICATION_REGISTRATION_SANDBOX:
                return "Sandbox key generation";
            case WF_SUBSCRIPTION_CREATION:
                return "Subscription creation";
            case WF_SUBSCRIPTION_UPDATE:
                return "Subscription update";
            case WF_SUBSCRIPTION_DELETION:
                return "Subscription deletion";
            case WF_API_STATE:
                return "API lifecycle change";
            case WF_API_PRODUCT_STATE:
                return "API product lifecycle change";
            case WF_REVISION_DEPLOYMENT:
                return "API revision deployment";
            default:
                return type;
        }
    }

    /** One line saying what was asked for, worded so it reads correctly to the admin and to the requester. */
    private static String summaryOf(String type, Map<String, String> c) {
        if (type == null) {
            return "Workflow request";
        }
        String app = quoted(c.get(APPLICATION_NAME));
        String api = (nvl(c.get(API_NAME)) + " " + nvl(c.get(API_VERSION))).trim();
        switch (type) {
            case WF_USER_SIGNUP:
                return "Sign-up of user " + tenantAware(c.get(REQUESTER));
            case WF_APPLICATION_CREATION:
                return "Creation of application " + app;
            case WF_APPLICATION_UPDATE:
                return "Update of application " + app;
            case WF_APPLICATION_DELETION:
                return "Deletion of application " + app;
            case WF_APPLICATION_REGISTRATION_PRODUCTION:
            case WF_APPLICATION_REGISTRATION_SANDBOX:
                return nvl(c.get(KEY_TYPE)) + " key generation for application " + app;
            case WF_SUBSCRIPTION_CREATION:
                return "Subscription of application " + app + " to API " + api
                        + (c.containsKey(TIER) ? " on the " + c.get(TIER) + " plan" : "");
            case WF_SUBSCRIPTION_UPDATE:
                return "Change of plan for the subscription of application " + app + " to API " + api
                        + (c.containsKey(REQUESTED_TIER) ? " (" + nvl(c.get(TIER)) + " to " + c.get(REQUESTED_TIER) + ")" : "");
            case WF_SUBSCRIPTION_DELETION:
                return "Removal of the subscription of application " + app + " to API " + api;
            case WF_API_STATE:
                return "Lifecycle action " + quoted(c.get(ACTION)) + " on API " + api;
            case WF_API_PRODUCT_STATE:
                return "Lifecycle action " + quoted(c.get(ACTION)) + " on API product " + api;
            case WF_REVISION_DEPLOYMENT:
                return "Deployment of revision " + nvl(c.get(REVISION_ID)) + " of API " + api
                        + " to " + nvl(c.get(ENVIRONMENT));
            default:
                return labelOf(type);
        }
    }

    private static void addApplication(Map<String, String> ctx, Application app) {
        if (app != null) {
            put(ctx, APPLICATION_NAME, app.getName());
            put(ctx, APPLICATION_TIER, app.getTier());
        }
    }

    private static String ownerOf(Application app) {
        if (app == null) {
            return null;
        }
        if (app.getSubscriber() != null && !isBlank(app.getSubscriber().getName())) {
            return app.getSubscriber().getName();
        }
        return app.getOwner();
    }

    private static Application existingApplicationOf(ApplicationWorkflowDTO dto) {
        try {
            Method getter = dto.getClass().getMethod("getExistingApplication");
            Object existing = getter.invoke(dto);
            return existing instanceof Application ? (Application) existing : null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    private static String tenantAware(String username) {
        return isBlank(username) ? "" : MultitenantUtils.getTenantAwareUsername(username);
    }

    private static void put(Map<String, String> ctx, String key, String value) {
        if (!isBlank(value)) {
            ctx.put(key, value);
        }
    }

    private static String firstNonBlank(String first, String second) {
        return isBlank(first) ? second : first;
    }

    private static String quoted(String value) {
        return "'" + nvl(value) + "'";
    }

    private static String nvl(String value) {
        return value == null ? "" : value;
    }

    static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
