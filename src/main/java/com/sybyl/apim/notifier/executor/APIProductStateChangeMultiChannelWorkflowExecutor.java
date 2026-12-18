package com.sybyl.apim.notifier.executor;

import com.sybyl.apim.notifier.WorkflowNotificationDispatcher;
import org.wso2.carbon.apimgt.api.WorkflowResponse;
import org.wso2.carbon.apimgt.impl.dto.WorkflowDTO;
import org.wso2.carbon.apimgt.impl.workflow.GeneralWorkflowResponse;
import org.wso2.carbon.apimgt.impl.workflow.APIProductStateChangeApprovalWorkflowExecutor;
import org.wso2.carbon.apimgt.impl.workflow.WorkflowException;

/**
 * API product lifecycle change. The publisher who triggered the change is told the outcome.
 * <p>
 * Behaves exactly like {@link APIProductStateChangeApprovalWorkflowExecutor} and adds the notifications (email or SMS): the admins are notified when a
 * request is raised, the requester when it is approved or rejected.
 * <p>
 * The <code>stateList</code> property is inherited. Transitions outside that list are approved on the spot
 * by the stock executor and produce no notification.
 * <p>
 * Unlike the stock executor, the Publisher's lifecycle checklist ("Deprecate old versions after publishing",
 * "Requires re-subscription when publishing") is honoured when the request is approved. See
 * {@link LifecycleChecklist}.
 * <p>
 * workflow-extensions.xml element: {@code APIProductStateChange}
 */
public class APIProductStateChangeMultiChannelWorkflowExecutor extends APIProductStateChangeApprovalWorkflowExecutor {

    private static final long serialVersionUID = 1L;

    @Override
    public WorkflowResponse execute(WorkflowDTO workflowDTO) throws WorkflowException {
        WorkflowNotificationDispatcher.beforeExecute(workflowDTO, getWorkflowType());
        LifecycleChecklist.capture(workflowDTO);
        WorkflowResponse response = super.execute(workflowDTO);
        WorkflowNotificationDispatcher.afterExecute(workflowDTO, getWorkflowType());
        return response;
    }

    @Override
    public WorkflowResponse complete(WorkflowDTO workflowDTO) throws WorkflowException {
        WorkflowNotificationDispatcher.Outcome outcome =
                WorkflowNotificationDispatcher.beforeComplete(workflowDTO, getWorkflowType());
        WorkflowResponse response = LifecycleChecklist.complete(workflowDTO)
                ? new GeneralWorkflowResponse()
                : super.complete(workflowDTO);
        WorkflowNotificationDispatcher.afterComplete(outcome);
        return response;
    }
}
