package com.sybyl.apim.notifier.executor;

import com.sybyl.apim.notifier.WorkflowNotificationDispatcher;
import org.wso2.carbon.apimgt.api.WorkflowResponse;
import org.wso2.carbon.apimgt.impl.dto.WorkflowDTO;
import org.wso2.carbon.apimgt.impl.workflow.UserSignUpApprovalWorkflowExecutor;
import org.wso2.carbon.apimgt.impl.workflow.WorkflowException;

/**
 * Self sign-up. The new user is told whether the account was approved or rejected.
 * <p>
 * Behaves exactly like {@link UserSignUpApprovalWorkflowExecutor} and adds the notifications (email or SMS): the admins are notified when a
 * request is raised, the requester when it is approved or rejected.
 * <p>
 * On rejection the stock executor deletes the user, which is why the dispatcher reads the email
 * address before the completion runs.
 * <p>
 * workflow-extensions.xml element: {@code UserSignUp}
 */
public class UserSignUpMultiChannelWorkflowExecutor extends UserSignUpApprovalWorkflowExecutor {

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
