package com.sybyl.apim.notifier.executor;

import com.sybyl.apim.notifier.WorkflowNotificationDispatcher;
import org.wso2.carbon.apimgt.api.WorkflowResponse;
import org.wso2.carbon.apimgt.impl.dto.WorkflowDTO;
import org.wso2.carbon.apimgt.impl.workflow.ApplicationRegistrationApprovalWorkflowExecutor;
import org.wso2.carbon.apimgt.impl.workflow.WorkflowException;

/**
 * Application key generation (production and sandbox). The application owner is told the outcome.
 * <p>
 * Behaves exactly like {@link ApplicationRegistrationApprovalWorkflowExecutor} and adds the notifications (email or SMS): the admins are notified when a
 * request is raised, the requester when it is approved or rejected.
 * <p>
 * workflow-extensions.xml element: {@code ProductionApplicationRegistration and SandboxApplicationRegistration}
 */
public class ApplicationRegistrationMultiChannelWorkflowExecutor extends ApplicationRegistrationApprovalWorkflowExecutor {

    private static final long serialVersionUID = 1L;

    @Override
    public WorkflowResponse execute(WorkflowDTO workflowDTO) throws WorkflowException {
        WorkflowNotificationDispatcher.beforeExecute(workflowDTO, getWorkflowType());
        WorkflowResponse response = super.execute(workflowDTO);
        WorkflowNotificationDispatcher.afterExecute(workflowDTO, getWorkflowType());
        return response;
    }

    @Override
    public WorkflowResponse complete(WorkflowDTO workflowDTO) throws WorkflowException {
        WorkflowNotificationDispatcher.Outcome outcome =
                WorkflowNotificationDispatcher.beforeComplete(workflowDTO, getWorkflowType());
        WorkflowResponse response = super.complete(workflowDTO);
        WorkflowNotificationDispatcher.afterComplete(outcome);
        return response;
    }
}
