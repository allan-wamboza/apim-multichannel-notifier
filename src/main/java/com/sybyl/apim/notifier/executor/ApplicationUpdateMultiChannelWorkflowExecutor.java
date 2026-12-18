package com.sybyl.apim.notifier.executor;

import com.sybyl.apim.notifier.WorkflowNotificationDispatcher;
import com.sybyl.apim.notifier.WorkflowNotifierConstants;
import org.wso2.carbon.apimgt.api.WorkflowResponse;
import org.wso2.carbon.apimgt.impl.dto.WorkflowDTO;
import org.wso2.carbon.apimgt.impl.workflow.WorkflowException;
import org.wso2.carbon.apimgt.impl.workflow.WorkflowExecutor;

import java.util.List;

/**
 * Application update. The application owner is told the outcome.
 * <p>
 * The application update workflow only exists in newer API Manager packs (4.6.0 onwards, and 4.5.0 at recent
 * update levels). To keep one JAR working on every pack, this executor does not extend the stock
 * {@code ApplicationUpdateApprovalWorkflowExecutor}; it looks the class up by name and delegates to it. On packs
 * without the workflow the {@code ApplicationUpdate} element of workflow-extensions.xml is never read, so this class
 * is never instantiated there.
 * <p>
 * workflow-extensions.xml element: {@code ApplicationUpdate}
 */
public class ApplicationUpdateMultiChannelWorkflowExecutor extends WorkflowExecutor {

    private static final long serialVersionUID = 1L;
    private static final String STOCK_EXECUTOR =
            "org.wso2.carbon.apimgt.impl.workflow.ApplicationUpdateApprovalWorkflowExecutor";

    private WorkflowExecutor delegate;
    private Boolean applicationAttributesVisibility;

    @Override
    public String getWorkflowType() {
        return WorkflowNotifierConstants.WF_APPLICATION_UPDATE;
    }

    @Override
    public WorkflowResponse execute(WorkflowDTO workflowDTO) throws WorkflowException {
        WorkflowExecutor stock = delegate();
        WorkflowNotificationDispatcher.beforeExecute(workflowDTO, getWorkflowType());
        WorkflowResponse response = stock.execute(workflowDTO);
        WorkflowNotificationDispatcher.afterExecute(workflowDTO, getWorkflowType());
        return response;
    }

    @Override
    public WorkflowResponse complete(WorkflowDTO workflowDTO) throws WorkflowException {
        WorkflowExecutor stock = delegate();
        WorkflowNotificationDispatcher.Outcome outcome =
                WorkflowNotificationDispatcher.beforeComplete(workflowDTO, getWorkflowType());
        WorkflowResponse response = stock.complete(workflowDTO);
        WorkflowNotificationDispatcher.afterComplete(outcome);
        return response;
    }

    @Override
    public List<WorkflowDTO> getWorkflowDetails(String workflowStatus) throws WorkflowException {
        return delegate().getWorkflowDetails(workflowStatus);
    }

    @Override
    public void cleanUpPendingTask(String workflowExtRef) throws WorkflowException {
        delegate().cleanUpPendingTask(workflowExtRef);
    }

    @Override
    public void setCallbackURL(String callbackURL) {
        super.setCallbackURL(callbackURL);
        if (delegate != null) {
            delegate.setCallbackURL(callbackURL);
        }
    }

    /** Passes the optional {@code applicationAttributesVisibility} property on to the stock executor. */
    public void setApplicationAttributesVisibility(boolean applicationAttributesVisibility) {
        this.applicationAttributesVisibility = applicationAttributesVisibility;
        if (delegate != null) {
            applyAttributesVisibility(delegate);
        }
    }

    public boolean getApplicationAttributesVisibility() {
        return Boolean.TRUE.equals(applicationAttributesVisibility);
    }

    private synchronized WorkflowExecutor delegate() throws WorkflowException {
        if (delegate == null) {
            try {
                Class<?> stockClass = Class.forName(STOCK_EXECUTOR, true, WorkflowExecutor.class.getClassLoader());
                WorkflowExecutor created = (WorkflowExecutor) stockClass.getDeclaredConstructor().newInstance();
                created.setCallbackURL(getCallbackURL());
                applyAttributesVisibility(created);
                delegate = created;
            } catch (ReflectiveOperationException | LinkageError | ClassCastException e) {
                throw new WorkflowException("The application update approval workflow is not available in this "
                        + "API Manager version (" + STOCK_EXECUTOR + " could not be loaded)", e);
            }
        }
        return delegate;
    }

    private void applyAttributesVisibility(WorkflowExecutor target) {
        if (applicationAttributesVisibility == null) {
            return;
        }
        try {
            target.getClass().getMethod("setApplicationAttributesVisibility", boolean.class)
                    .invoke(target, applicationAttributesVisibility.booleanValue());
        } catch (ReflectiveOperationException | RuntimeException e) {
            // Older update levels have no such property; nothing to pass on.
        }
    }
}
