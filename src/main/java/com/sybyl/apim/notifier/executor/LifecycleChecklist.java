package com.sybyl.apim.notifier.executor;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.json.simple.JSONObject;
import org.wso2.carbon.apimgt.api.APIProvider;
import org.wso2.carbon.apimgt.api.model.APIIdentifier;
import org.wso2.carbon.apimgt.api.model.ApiTypeWrapper;
import org.wso2.carbon.apimgt.api.model.Workflow;
import org.wso2.carbon.apimgt.impl.APIManagerFactory;
import org.wso2.carbon.apimgt.impl.dao.ApiMgtDAO;
import org.wso2.carbon.apimgt.impl.dto.WorkflowDTO;
import org.wso2.carbon.apimgt.impl.utils.APIUtil;
import org.wso2.carbon.apimgt.impl.utils.LifeCycleUtils;
import org.wso2.carbon.apimgt.impl.workflow.WorkflowException;
import org.wso2.carbon.apimgt.impl.workflow.WorkflowStatus;
import org.wso2.carbon.context.PrivilegedCarbonContext;

import java.io.UnsupportedEncodingException;
import java.lang.reflect.Method;
import java.net.URLDecoder;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Keeps the Publisher's lifecycle checklist ("Deprecate old versions after publishing the API", "Requires
 * re-subscription when publishing the API") alive across an approval.
 * <p>
 * Stock API Manager drops it: {@code APIProviderImpl.changeLifeCycleStatus} does not hand the checklist to the
 * workflow executor, and on approval {@code WorkflowUtils.completeStateChangeWorkflow} changes the lifecycle with
 * an empty checklist. The result is that old versions are never deprecated and subscriptions are always carried
 * over to the new version, whatever the publisher ticked.
 * <p>
 * The fix has two halves:
 * <ul>
 *   <li>{@link #capture}: when the request is raised, the checklist is read from the Publisher REST call
 *       ({@code POST /apis/change-lifecycle?lifecycleChecklist=...}, same for API products) and stored in the
 *       workflow metadata;</li>
 *   <li>{@link #complete}: when the admin approves, the lifecycle is changed with that checklist instead of the
 *       empty one.</li>
 * </ul>
 * When nothing was ticked the stock completion runs unchanged, because an empty checklist means the same thing.
 */
public final class LifecycleChecklist {

    private static final Log log = LogFactory.getLog(LifecycleChecklist.class);

    /** Workflow metadata key (AM_WORKFLOWS.WF_METADATA) holding the checklist as {@code name:true,name:false}. */
    static final String METADATA_KEY = "lifecycleChecklist";

    private static final String QUERY_PARAM = "lifecycleChecklist";
    private static final String CXF_CHAIN = "org.apache.cxf.phase.PhaseInterceptorChain";
    private static final String CXF_QUERY_STRING = "org.apache.cxf.message.Message.QUERY_STRING";
    private static final String CXF_HTTP_REQUEST = "HTTP.REQUEST";

    private LifecycleChecklist() {
    }

    /**
     * Stores the checklist of the current Publisher request in the workflow metadata. Must run before
     * {@code super.execute()}, which persists the metadata. Never throws.
     */
    @SuppressWarnings("unchecked")
    static void capture(WorkflowDTO dto) {
        try {
            String checklist = fromCurrentRequest();
            if (checklist == null || checklist.trim().isEmpty()) {
                return;
            }
            if (dto.getMetadata() == null) {
                dto.setMetadata(new JSONObject());
            }
            dto.setMetadata(METADATA_KEY, checklist);
            if (log.isDebugEnabled()) {
                log.debug("Lifecycle checklist of workflow " + dto.getExternalWorkflowReference() + ": " + checklist);
            }
        } catch (Exception | LinkageError e) {
            log.warn("Could not capture the lifecycle checklist of workflow " + dto.getExternalWorkflowReference()
                    + "; it will be completed without it: " + e, e);
        }
    }

    /**
     * Completes an approved state change with the stored checklist.
     *
     * @return {@code false} when there is no stored checklist (or nothing in it is ticked) or the request was not
     *         approved: the caller then runs the stock completion
     */
    static boolean complete(WorkflowDTO dto) throws WorkflowException {
        if (!WorkflowStatus.APPROVED.equals(dto.getStatus())) {
            return false;
        }
        ApiMgtDAO dao = ApiMgtDAO.getInstance();
        Workflow stored;
        try {
            stored = dao.getworkflowReferenceByExternalWorkflowReference(dto.getExternalWorkflowReference());
        } catch (Exception e) {
            log.warn("Could not read workflow " + dto.getExternalWorkflowReference() + "; completing it without "
                    + "the lifecycle checklist: " + e);
            return false;
        }
        Map<String, Boolean> checklist = stored == null ? null : parse(stored.getMetadata(METADATA_KEY));
        if (checklist == null || !checklist.containsValue(Boolean.TRUE)) {
            return false;
        }

        // What WorkflowExecutor.complete() does: record the decision.
        dto.setUpdatedTime(System.currentTimeMillis());
        try {
            dao.updateWorkflowStatus(dto);
        } catch (Exception e) {
            throw new WorkflowException("Error while updating workflow", e);
        }

        // What WorkflowUtils.completeStateChangeWorkflow() does, with the checklist instead of an empty map.
        String apiName = stored.getMetadata("ApiName");
        String action = stored.getMetadata("Action");
        String providerName = stored.getMetadata("ApiProvider");
        String version = stored.getMetadata("ApiVersion");
        String invoker = stored.getMetadata("Invoker");
        try {
            PrivilegedCarbonContext.getThreadLocalCarbonContext().setUsername(invoker);
            APIIdentifier identifier = new APIIdentifier(providerName, apiName, version);
            APIProvider provider = APIManagerFactory.getInstance().getAPIProvider(providerName);
            String tenantDomain = APIUtil.getTenantDomainFromTenantId(dto.getTenantId());
            String uuid = dao.getUUIDFromIdentifier(identifier, tenantDomain);
            if (uuid == null || uuid.isEmpty()) {
                log.error("Could not complete the state change workflow " + dto.getExternalWorkflowReference()
                        + ": " + apiName + " " + version + " no longer exists.");
                return true;
            }
            ApiTypeWrapper wrapper = provider.getAPIorAPIProductByUUID(uuid, tenantDomain);
            LifeCycleUtils.changeLifecycle(invoker, provider, tenantDomain, wrapper, action, checklist);
            log.info("Lifecycle of " + apiName + " " + version + " changed by approved workflow "
                    + dto.getExternalWorkflowReference() + " (action " + action + ", checklist " + checklist + ").");
        } catch (Exception e) {
            // Same as the stock completion: the decision is recorded, the failure is logged.
            log.error("Could not complete api state change workflow " + dto.getExternalWorkflowReference(), e);
        }
        return true;
    }

    /** Parses {@code name:true,name:false} exactly as the Publisher REST API does. */
    static Map<String, Boolean> parse(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        Map<String, Boolean> map = new LinkedHashMap<>();
        for (String item : value.split(",")) {
            String[] pair = item.split(":");
            if (pair.length == 2) {
                map.put(pair[0].trim(), Boolean.parseBoolean(pair[1].trim()));
            }
        }
        return map;
    }

    /**
     * The {@code lifecycleChecklist} parameter of the Publisher REST call being served on this thread, or
     * {@code null}. CXF lives in the web application's class loader, not in OSGi, so it is reached through the
     * thread context class loader and reflection.
     */
    private static String fromCurrentRequest() throws Exception {
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        if (loader == null) {
            return null;
        }
        Class<?> chain;
        try {
            chain = Class.forName(CXF_CHAIN, false, loader);
        } catch (ClassNotFoundException e) {
            return null; // not inside a REST call (e.g. a script or another entry point)
        }
        Object message = chain.getMethod("getCurrentMessage").invoke(null);
        if (!(message instanceof Map)) {
            return null;
        }
        Map<?, ?> map = (Map<?, ?>) message;
        String fromQuery = queryParameter((String) map.get(CXF_QUERY_STRING), QUERY_PARAM);
        if (fromQuery != null) {
            return fromQuery;
        }
        Object request = map.get(CXF_HTTP_REQUEST);
        if (request != null) {
            Method getParameter = request.getClass().getMethod("getParameter", String.class);
            Object value = getParameter.invoke(request, QUERY_PARAM);
            return value == null ? null : value.toString();
        }
        return null;
    }

    private static String queryParameter(String query, String name) throws UnsupportedEncodingException {
        if (query == null) {
            return null;
        }
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            String key = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), "UTF-8");
            if (name.equals(key)) {
                return eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
            }
        }
        return null;
    }
}
