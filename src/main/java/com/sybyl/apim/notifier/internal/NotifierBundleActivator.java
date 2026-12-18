package com.sybyl.apim.notifier.internal;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;

/**
 * Registers the identity notification handler with the identity event framework when the bundle starts.
 * <p>
 * The workflow executors and the API Manager notifiers need no registration: API Manager loads them by class
 * name from workflow-extensions.xml and tenant-conf.json.
 */
public class NotifierBundleActivator implements BundleActivator {

    private static final Log log = LogFactory.getLog(NotifierBundleActivator.class);
    private static final String EVENT_HANDLER_SERVICE = "org.wso2.carbon.identity.event.handler.AbstractEventHandler";
    private static final String HANDLER_CLASS =
            "com.sybyl.apim.notifier.identity.MultiChannelIdentityNotificationHandler";

    // Raw type on purpose: the Maven build resolves an old pre-generics OSGi API (Equinox 3.7) ahead of newer ones.
    @SuppressWarnings("rawtypes")
    private ServiceRegistration registration;

    @Override
    public void start(BundleContext context) {
        try {
            Object handler = Class.forName(HANDLER_CLASS).getDeclaredConstructor().newInstance();
            registration = context.registerService(EVENT_HANDLER_SERVICE, handler, null);
            log.info("Multi-channel notification handler registered. It is active only when deployment.toml has "
                    + "[[event_handler]] name = \"multiChannelNotificationSender\".");
        } catch (Exception | LinkageError e) {
            // Nodes without the identity components (e.g. a gateway) simply do not get the handler.
            log.warn("Multi-channel identity notification handler not registered: " + e);
        }
    }

    @Override
    public void stop(BundleContext context) {
        if (registration != null) {
            try {
                registration.unregister();
            } catch (IllegalStateException ignored) {
                // Already gone with the framework.
            }
            registration = null;
        }
    }
}
