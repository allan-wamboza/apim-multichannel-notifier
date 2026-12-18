package com.sybyl.apim.notifier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.wso2.carbon.apimgt.impl.internal.ServiceReferenceHolder;
import org.wso2.carbon.user.api.UserRealm;
import org.wso2.carbon.user.api.UserStoreException;
import org.wso2.carbon.user.api.UserStoreManager;
import org.wso2.carbon.user.core.service.RealmService;
import org.wso2.carbon.utils.multitenancy.MultitenantUtils;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Reads what is needed to notify a user from the tenant's user store: email address, mobile number, preferred
 * channel ({@code http://wso2.org/claims/identity/preferredChannel}) and preferred language
 * ({@code http://wso2.org/claims/preferredLanguage}). Claim URIs and defaults come from {@link ChannelSettings}.
 */
public final class UserProfileResolver {

    private static final Log log = LogFactory.getLog(UserProfileResolver.class);
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s,;]+@[^@\\s,;]+\\.[^@\\s,;]+$");
    private static final Pattern MOBILE = Pattern.compile("^\\+?[0-9][0-9 ()\\-]{5,20}$");

    private UserProfileResolver() {
    }

    /**
     * Contact details and preferences of one user.
     *
     * @return the profile; never null. Check {@link Recipient#isReachable()} before sending.
     */
    public static Recipient profileOf(String username, int tenantId) {
        if (WorkflowContext.isBlank(username)) {
            return new Recipient(username, null, null, null, null);
        }
        String tenantAwareName = MultitenantUtils.getTenantAwareUsername(username);
        Map<String, String> claims = claimsOf(tenantAwareName, tenantId);
        Recipient recipient = fromClaims(username, claims, null);
        if (recipient.getEmail() == null && (isEmail(tenantAwareName) || isEmail(username))) {
            // Deployments that use the email address as the username need no email claim.
            String email = isEmail(tenantAwareName) ? tenantAwareName : username;
            recipient = new Recipient(username, email, recipient.getMobile(), recipient.getPreferredChannel(),
                    recipient.getLanguage());
        }
        return recipient;
    }

    /**
     * Builds a profile from claim values that were already read (the identity event handler gets them from the
     * stock notification utilities).
     *
     * @param emailOverride address to use instead of the email claim (an event's explicit send-to), may be null
     */
    public static Recipient fromClaims(String username, Map<String, String> claims, String emailOverride) {
        ChannelSettings settings = ChannelSettings.get();
        Map<String, String> c = claims == null ? Collections.emptyMap() : claims;
        String email = !WorkflowContext.isBlank(emailOverride) ? emailOverride : c.get(settings.emailClaim());
        String mobile = c.get(settings.mobileClaim());
        NotificationChannel channel = NotificationChannel.parse(c.get(settings.channelClaim()),
                settings.defaultChannel());
        String language = Recipient.parseLanguage(c.get(settings.languageClaim()), settings.defaultLanguage());
        return new Recipient(username, isEmail(email) ? email.trim() : null, isMobile(mobile) ? mobile.trim() : null,
                channel, language);
    }

    /** Profiles of every user holding at least one of the given roles. */
    public static List<Recipient> profilesOfRoles(Collection<String> roles, int tenantId) {
        List<Recipient> profiles = new ArrayList<>();
        Map<String, Boolean> seen = new HashMap<>();
        for (String role : roles) {
            if (WorkflowContext.isBlank(role)) {
                continue;
            }
            try {
                UserStoreManager users = userStoreManager(tenantId);
                String[] members = users == null ? null : users.getUserListOfRole(role.trim());
                if (members == null) {
                    continue;
                }
                for (String member : members) {
                    if (seen.put(member, Boolean.TRUE) != null) {
                        continue;
                    }
                    Recipient profile = profileOf(member, tenantId);
                    if (profile.isReachable()) {
                        profiles.add(profile);
                    } else if (log.isDebugEnabled()) {
                        log.debug("User '" + member + "' in role '" + role + "' has no email or mobile; skipped.");
                    }
                }
            } catch (UserStoreException e) {
                log.warn("Could not list the users of role '" + role + "': " + e.getMessage());
            }
        }
        return profiles;
    }

    /** Name of the tenant's built-in administrator role (normally {@code admin}). */
    public static String adminRoleOf(int tenantId) {
        try {
            UserRealm realm = realm(tenantId);
            if (realm != null && realm.getRealmConfiguration() != null) {
                return realm.getRealmConfiguration().getAdminRoleName();
            }
        } catch (UserStoreException e) {
            log.warn("Could not determine the admin role of tenant " + tenantId + ": " + e.getMessage());
        }
        return "admin";
    }

    public static boolean isEmail(String value) {
        return value != null && EMAIL.matcher(value.trim()).matches();
    }

    public static boolean isMobile(String value) {
        return value != null && MOBILE.matcher(value.trim()).matches();
    }

    private static Map<String, String> claimsOf(String tenantAwareName, int tenantId) {
        ChannelSettings settings = ChannelSettings.get();
        String[] uris = {settings.emailClaim(), settings.mobileClaim(), settings.channelClaim(),
                settings.languageClaim()};
        try {
            UserStoreManager users = userStoreManager(tenantId);
            if (users == null) {
                return Collections.emptyMap();
            }
            try {
                Map<String, String> values = users.getUserClaimValues(tenantAwareName, uris, null);
                return values == null ? Collections.emptyMap() : values;
            } catch (UserStoreException e) {
                // One unmapped claim can fail the whole batch in some user stores: read them one by one.
                if (log.isDebugEnabled()) {
                    log.debug("Batch claim read failed for " + tenantAwareName + ", reading one by one: "
                            + e.getMessage());
                }
                Map<String, String> values = new LinkedHashMap<>();
                for (String uri : uris) {
                    try {
                        String value = users.getUserClaimValue(tenantAwareName, uri, null);
                        if (value != null) {
                            values.put(uri, value);
                        }
                    } catch (UserStoreException single) {
                        if (log.isDebugEnabled()) {
                            log.debug("Claim " + uri + " of " + tenantAwareName + " unreadable: " + single.getMessage());
                        }
                    }
                }
                return values;
            }
        } catch (UserStoreException e) {
            // Typical for users that only exist in an external identity provider.
            log.warn("Could not read the profile of user '" + tenantAwareName + "': " + e.getMessage());
            return Collections.emptyMap();
        }
    }

    private static UserStoreManager userStoreManager(int tenantId) throws UserStoreException {
        UserRealm realm = realm(tenantId);
        return realm == null ? null : realm.getUserStoreManager();
    }

    private static UserRealm realm(int tenantId) throws UserStoreException {
        RealmService realmService = ServiceReferenceHolder.getInstance().getRealmService();
        return realmService == null ? null : realmService.getTenantUserRealm(tenantId);
    }
}
