package com.sybyl.apim.notifier;

import org.wso2.carbon.apimgt.impl.workflow.WorkflowConstants;

/**
 * Names shared by the workflow executors, the dispatcher and the notifiers.
 */
public final class WorkflowNotifierConstants {

    private WorkflowNotifierConstants() {
    }

    // ---- "Type" values of the entries under "Notifications" in tenant-conf.json ----

    /** Raised when a request is waiting for an approver. Goes to the admins by default. */
    public static final String TYPE_PENDING = "workflow_pending";
    /** Raised after an approver approves a request. Goes to the requester by default. */
    public static final String TYPE_APPROVED = "workflow_approved";
    /** Raised after an approver rejects a request. Goes to the requester by default. */
    public static final String TYPE_REJECTED = "workflow_rejected";
    /** Raised by API Manager itself when a new version of an API is created. Goes to the subscribers. */
    public static final String TYPE_NEW_API_VERSION = "new_api_version";

    // ---- Keys of a notifier entry (next to Class / Title / Template) ----

    public static final String CONF_TITLE = "Title";
    public static final String CONF_TEMPLATE = "Template";
    /** Plain-text SMS body. May contain the same placeholders as Title / Template. */
    public static final String CONF_SMS_TEMPLATE = "SmsTemplate";
    /** Per-language texts: {"am": {"Title": ..., "Template": ..., "SmsTemplate": ...}}. */
    public static final String CONF_LANGUAGES = "Languages";
    public static final String CONF_NOTIFY_ADMINS = "NotifyAdmins";
    public static final String CONF_NOTIFY_REQUESTER = "NotifyRequester";
    public static final String CONF_ADMIN_EMAILS = "AdminEmails";
    /** Fixed admin mobile numbers, sent by SMS. */
    public static final String CONF_ADMIN_MOBILES = "AdminMobiles";
    /** Language of the fixed AdminEmails / AdminMobiles recipients ("en" or "am"). */
    public static final String CONF_ADMIN_LANGUAGE = "AdminLanguage";
    public static final String CONF_ADMIN_ROLES = "AdminRoles";
    public static final String CONF_SKIP_WORKFLOW_TYPES = "SkipWorkflowTypes";
    public static final String CONF_OVERRIDES = "Overrides";

    // ---- NotificationDTO property keys filled in by the dispatcher ----

    public static final String PROP_CONTEXT = "workflow.context";
    /** {@code List<Recipient>}: the requester's contact details and preferences, read before completion. */
    public static final String PROP_REQUESTERS = "workflow.requesters";

    /** Key under which the request context is kept in the workflow metadata (AM_WORKFLOWS.WF_METADATA). */
    public static final String METADATA_KEY = "multiChannelNotifierContext";
    /** Key used before version 2; still read so requests raised before the upgrade can be completed. */
    public static final String LEGACY_METADATA_KEY = "emailNotifierContext";

    // ---- Languages ----

    public static final String LANG_ENGLISH = "en";
    public static final String LANG_AMHARIC = "am";

    // ---- Workflow types ----

    public static final String WF_USER_SIGNUP = WorkflowConstants.WF_TYPE_AM_USER_SIGNUP;
    public static final String WF_APPLICATION_CREATION = WorkflowConstants.WF_TYPE_AM_APPLICATION_CREATION;
    /** Literal on purpose: the constant does not exist in API-M packs that predate the application update workflow. */
    public static final String WF_APPLICATION_UPDATE = "AM_APPLICATION_UPDATE";
    public static final String WF_APPLICATION_DELETION = WorkflowConstants.WF_TYPE_AM_APPLICATION_DELETION;
    public static final String WF_APPLICATION_REGISTRATION_PRODUCTION =
            WorkflowConstants.WF_TYPE_AM_APPLICATION_REGISTRATION_PRODUCTION;
    public static final String WF_APPLICATION_REGISTRATION_SANDBOX =
            WorkflowConstants.WF_TYPE_AM_APPLICATION_REGISTRATION_SANDBOX;
    public static final String WF_SUBSCRIPTION_CREATION = WorkflowConstants.WF_TYPE_AM_SUBSCRIPTION_CREATION;
    public static final String WF_SUBSCRIPTION_UPDATE = WorkflowConstants.WF_TYPE_AM_SUBSCRIPTION_UPDATE;
    public static final String WF_SUBSCRIPTION_DELETION = WorkflowConstants.WF_TYPE_AM_SUBSCRIPTION_DELETION;
    public static final String WF_API_STATE = WorkflowConstants.WF_TYPE_AM_API_STATE;
    public static final String WF_API_PRODUCT_STATE = WorkflowConstants.WF_TYPE_AM_API_PRODUCT_STATE;
    public static final String WF_REVISION_DEPLOYMENT = WorkflowConstants.WF_TYPE_AM_REVISION_DEPLOYMENT;
}
