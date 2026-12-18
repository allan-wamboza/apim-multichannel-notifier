package com.sybyl.apim.notifier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.wso2.carbon.apimgt.api.model.Identifier;
import org.wso2.carbon.apimgt.api.model.Subscriber;
import org.wso2.carbon.apimgt.impl.notification.NotificationDTO;
import org.wso2.carbon.apimgt.impl.notification.Notifier;
import org.wso2.carbon.apimgt.impl.notification.NotifierConstants;
import org.wso2.carbon.apimgt.impl.notification.exception.NotificationException;
import org.wso2.carbon.apimgt.impl.utils.APIUtil;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.sybyl.apim.notifier.WorkflowNotifierConstants.TYPE_NEW_API_VERSION;

/**
 * Multi-channel, multi-language replacement for the stock {@code NewAPIVersionEmailNotifier}
 * ({@code "Type": "new_api_version"}). API Manager raises it when a publisher creates a new version of an API; every
 * subscriber of the previous version is told, by email and/or SMS and in their own language.
 * <p>
 * Placeholders: <code>${apiName}</code>, <code>${newVersion}</code>, <code>${oldVersion}</code>,
 * <code>${apiProvider}</code>, <code>${subscriberCount}</code>, <code>${tenantDomain}</code>. The stock positional
 * placeholders still work: $1 = API name, $2 = new version, $3 = provider, $4 = API name, $5 = previous version.
 */
public class NewApiVersionNotifier extends Notifier {

    private static final Log log = LogFactory.getLog(NewApiVersionNotifier.class);
    private static final Pattern POSITIONAL = Pattern.compile("\\$([1-5])(?![0-9])");
    private static final String[] POSITIONAL_KEYS = {null, "apiName", "newVersion", "apiProvider", "apiName",
            "oldVersion"};

    @Override
    public void sendNotifications(NotificationDTO notificationDTO) throws NotificationException {
        Properties config = notificationDTO.getProperties();
        Identifier oldApi = identifierOf(config.get(NotifierConstants.API_KEY));
        Identifier newApi = identifierOf(config.get(NotifierConstants.NEW_API_KEY));
        Object subscribers = notificationDTO.getProperty(NotifierConstants.SUBSCRIBERS_PER_API);
        if (newApi == null || !(subscribers instanceof Collection) || ((Collection<?>) subscribers).isEmpty()) {
            if (log.isDebugEnabled()) {
                log.debug("No subscribers to notify about the new version of "
                        + (oldApi == null ? "the API" : oldApi.getName() + " " + oldApi.getVersion()));
            }
            return;
        }

        String tenantDomain = WorkflowMultiChannelNotifier.tenantDomainOf(notificationDTO, null);
        int tenantId = notificationDTO.getTenantID() != 0 ? notificationDTO.getTenantID()
                : APIUtil.getTenantIdFromTenantDomain(tenantDomain);

        List<Recipient> recipients = new ArrayList<>();
        for (Object item : (Collection<?>) subscribers) {
            if (!(item instanceof Subscriber)) {
                continue;
            }
            Subscriber subscriber = (Subscriber) item;
            int subscriberTenant = tenantId != 0 ? tenantId : subscriber.getTenantId();
            Recipient profile = UserProfileResolver.profileOf(subscriber.getName(), subscriberTenant);
            if (!profile.isReachable() && UserProfileResolver.isEmail(subscriber.getEmail())) {
                profile = new Recipient(subscriber.getName(), subscriber.getEmail(), null,
                        profile.getPreferredChannel(), profile.getLanguage());
            }
            recipients.add(profile);
        }

        Map<String, String> values = new LinkedHashMap<>();
        values.put("apiName", newApi.getName());
        values.put("newVersion", newApi.getVersion());
        values.put("apiProvider", newApi.getProviderName());
        values.put("oldVersion", oldApi == null ? "" : oldApi.getVersion());
        values.put("subscriberCount", String.valueOf(recipients.size()));
        values.put(WorkflowContext.TENANT_DOMAIN, tenantDomain);

        String reference = newApi.getName() + " " + newApi.getVersion();
        MultiChannelDelivery.deliver(TYPE_NEW_API_VERSION, config, null, new MultiChannelDelivery.Values() {
            @Override
            public Map<String, String> values(String language) {
                return values;
            }

            @Override
            public String prepare(String text) {
                return positionalToNamed(text);
            }
        }, recipients, tenantDomain, reference);
    }

    /** "$1" becomes "${apiName}" and so on, so the stock template text keeps working. */
    static String positionalToNamed(String text) {
        if (text == null) {
            return null;
        }
        Matcher matcher = POSITIONAL.matcher(text);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String key = POSITIONAL_KEYS[Integer.parseInt(matcher.group(1))];
            matcher.appendReplacement(out, Matcher.quoteReplacement("${" + key + "}"));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static Identifier identifierOf(Object value) {
        return value instanceof Identifier ? (Identifier) value : null;
    }
}
