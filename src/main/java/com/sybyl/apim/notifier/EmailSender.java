package com.sybyl.apim.notifier;

import org.wso2.carbon.apimgt.impl.internal.ServiceReferenceHolder;
import org.wso2.carbon.apimgt.impl.notification.NotifierConstants;
import org.wso2.carbon.apimgt.impl.notification.exception.NotificationException;
import org.wso2.carbon.event.output.adapter.core.OutputEventAdapterConfiguration;
import org.wso2.carbon.event.output.adapter.core.OutputEventAdapterService;
import org.wso2.carbon.event.output.adapter.core.exception.OutputEventAdapterException;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sends HTML email through the email output event adapter, i.e. the SMTP account of {@code [apim.notification]}
 * (the same one the stock new-API-version notification uses). The adapter mails each address separately.
 */
public final class EmailSender {

    /** Kept apart from the adapter of NewAPIVersionEmailNotifier ("email" + tenant domain), which tracks its own. */
    private static final String ADAPTER_NAME_PREFIX = "multichannel-email-";
    private static final Set<String> CREATED_ADAPTERS = ConcurrentHashMap.newKeySet();

    private EmailSender() {
    }

    public static void send(String tenantDomain, Collection<String> recipients, String subject, String htmlBody)
            throws NotificationException {
        OutputEventAdapterService adapterService = ServiceReferenceHolder.getInstance().getOutputEventAdapterService();
        if (adapterService == null) {
            throw new NotificationException("OutputEventAdapterService is not available; cannot send email");
        }
        String adapterName = ADAPTER_NAME_PREFIX + tenantDomain;
        Map<String, String> emailProperties = new HashMap<>();
        emailProperties.put(NotifierConstants.EMAIL_ADDRESS_KEY, String.join(",", recipients));
        emailProperties.put(NotifierConstants.EMAIL_SUBJECT_KEY, subject);
        emailProperties.put(NotifierConstants.EMAIL_TYPE_KEY, NotifierConstants.EMAIL_FORMAT_HTML);
        try {
            ensureAdapter(adapterService, adapterName);
            try {
                adapterService.publish(adapterName, emailProperties, htmlBody);
            } catch (RuntimeException e) {
                // The adapter disappears when its tenant is unloaded. Recreate it once and retry.
                CREATED_ADAPTERS.remove(adapterName);
                ensureAdapter(adapterService, adapterName);
                adapterService.publish(adapterName, emailProperties, htmlBody);
            }
        } catch (OutputEventAdapterException e) {
            throw new NotificationException("Could not create the email adapter '" + adapterName + "'. Is "
                    + "[apim.notification] configured in deployment.toml?", e);
        }
    }

    private static void ensureAdapter(OutputEventAdapterService adapterService, String adapterName)
            throws OutputEventAdapterException {
        if (CREATED_ADAPTERS.contains(adapterName)) {
            return;
        }
        synchronized (CREATED_ADAPTERS) {
            if (CREATED_ADAPTERS.contains(adapterName)) {
                return;
            }
            OutputEventAdapterConfiguration configuration = new OutputEventAdapterConfiguration();
            configuration.setName(adapterName);
            configuration.setType(NotifierConstants.EMAIL_ADAPTER_TYPE);
            configuration.setMessageFormat(NotifierConstants.EMAIL_ADAPTER_TYPE);
            try {
                adapterService.create(configuration);
            } catch (OutputEventAdapterException e) {
                // Thrown when the adapter outlived this class (e.g. the bundle was reloaded). That is fine.
                if (e.getMessage() == null || !e.getMessage().contains("already exist")) {
                    throw e;
                }
            }
            CREATED_ADAPTERS.add(adapterName);
        }
    }
}
