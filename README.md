# WSO2 API Manager multi-channel notifier (email and SMS, English and Amharic)

Sends API Manager and identity notifications by **email, SMS or both**, in **English or Amharic**. Each person gets
them on the channel and in the language set in their own profile.

| Group | Notifications | Where the texts live |
|---|---|---|
| Approval workflows | `workflow_pending`, `workflow_approved`, `workflow_rejected`, each with its own text for all 12 workflow types | Advanced configuration, `Notifications` |
| New API version | `new_api_version` | Advanced configuration, `Notifications` |
| Identity (account and password) | `AskPassword`, `PasswordReset`, `AccountLock`, `OneTimePassword`, ... (23 types, listed below) | English email: registry email templates (Carbon console), as before. Amharic email and all SMS: Advanced configuration, `IdentityNotifications` |

It works with API Manager 4.3.0 and later. It was compiled against 4.7.0.

## Who gets what

Two claims in the user's profile decide the channel and the language:

| Claim | Allowed values | When empty or invalid |
|---|---|---|
| `http://wso2.org/claims/identity/preferredChannel` | `^(email\|sms\|both)$` | `email` (`default_channel` in deployment.toml) |
| `http://wso2.org/claims/preferredLanguage` | `^(en\|am)$` | `en` (`default_language` in deployment.toml) |

The email address comes from `http://wso2.org/claims/emailaddress` and the mobile number from
`http://wso2.org/claims/mobile`.

Rules:

- **No notification is lost to a missing profile field.** If a user prefers SMS but has no mobile number, they get
  email, and the reverse. If SMS cannot be sent (no SMS text, or the gateway is not configured), the user gets email
  when they have an address.
- **Missing translations fall back to English.** An Amharic user still gets the English text when an Amharic one is
  not configured. This is logged at DEBUG for workflow notifications and at WARN for identity notifications.
- **Email verification is always sent by email.** `EmailConfirm`, and any identity email sent to an address other
  than the one on the profile, ignore the channel preference (see `EmailOnlyTemplateTypes`).
- **Values are matched leniently.** Case and surrounding spaces are ignored (`SMS` means `sms`). Region suffixes are
  dropped from languages, so `am_ET` and `am-ET` mean `am`.
- **Fixed admin addresses.** `AdminEmails` and `AdminMobiles` have no profile, so `AdminLanguage` sets their language.

## How it fits together

```
 Developer Portal / Publisher / Admin Portal                 Account & password flows (Identity)
            |                                                              |
  *MultiChannelWorkflowExecutor  /  new API version                     TRIGGER_NOTIFICATION event
            |                                                              |
  NotificationExecutor (stock) -> WorkflowMultiChannelNotifier        MultiChannelIdentityNotificationHandler
                                 NewApiVersionNotifier          (replaces the stock "emailSend" module)
            |                                                              |
            +---------- user profile: channel + language ------------------+
            |                                                              |
   EmailSender (email adapter, [apim.notification])     English email: stock registry template, stock code
   SmsSender   (HTTP gateway, [multichannel_notification.sms])   Amharic email / SMS: IdentityNotifications
```

- Each workflow executor extends the stock `*ApprovalWorkflowExecutor`, so approval behaviour is unchanged.
- A mail or SMS problem never blocks or rolls back a workflow, a login or a password reset. Failures are logged.
- SMS goes out on a small background pool, so a slow gateway does not slow down the user.
- The JAR is an OSGi bundle. Its activator registers the identity handler with the identity event framework.

## Build

**Option A: against an installed pack (recommended).**

```sh
APIM_HOME=/opt/wso2am-4.7.0 ./build.sh
```

**Option B: Maven.** Check the identity component versions in `pom.xml` against your pack (see the comment there).

```sh
mvn clean package -Papim-4.7.0
```

In PowerShell, quote the profile (`mvn clean package "-Papim-4.7.0"`): unquoted, PowerShell splits the argument at
the dot and Maven fails with `Unknown lifecycle phase ".7.0"`.

Both produce `target/apim-multichannel-notifier-2.0.0.jar`. Needs JDK 11 or later.

## Deploy

Do these steps on every control-plane node (the nodes that serve Publisher, Developer Portal, Admin Portal and the
Key Manager). Gateway and Traffic Manager nodes do not need the JAR.

1. **Remove version 1** (then called `apim-workflow-email-notifier`). Delete `apim-workflow-email-notifier-1.0.0.jar` from `repository/components/lib`, and any
   converted copy (`apim_workflow_email_notifier_1.0.0_1.0.0.jar`) from `repository/components/dropins`.
   Two copies of the same packages break class loading.

2. **JAR.** Copy `apim-multichannel-notifier-2.0.0.jar` to **`repository/components/dropins`**. Version 2 is an
   OSGi bundle, so it goes in `dropins`, not `lib`.

   > If a node cannot load an executor class, API Manager silently falls back to the Simple executor, and that
   > workflow is **auto-approved** on that node. Deploy the JAR everywhere before step 6.

3. **deployment.toml.** Merge `conf/deployment.toml.snippet` into `repository/conf/deployment.toml`:
   - `[apim.notification]`: the SMTP account (unchanged from version 1);
   - `[multichannel_notification]`: the channel and language defaults;
   - `[multichannel_notification.sms]`: the SMS gateway (from number, API URL, Basic auth username and password,
     API key);
   - the `[[event_handler]]` entry and the `[identity_mgt.events.schemes.emailSend]` override. Both are required.
     Without the override, English users get every identity email twice.

   If you use `$env{...}` for the SMS password, the variable must be set before the server starts. API Manager
   refuses to start on an unresolved `$env` reference.

4. **Claims.** In the Management Console, under **Main > Identity > Claims**, make sure the `preferredChannel`,
   `preferredLanguage` and `mobile` local claims are mapped to user store attributes. Show them in the user profile
   if users should choose themselves.

5. **Restart** the node. Look for `Multi-channel notification handler registered` in `wso2carbon.log`.

6. **Advanced configuration** (per tenant). In the Admin Portal, open **Settings > Advanced** and merge the three
   top-level keys from `conf/tenant-conf-notifications.json`:
   - `"NotificationsEnabled": "true"` (a string);
   - `"Notifications"`: replace the stock `new_api_version` entry and add the three `workflow_*` entries
     (version 2 renamed their `Class` from `WorkflowEmailNotifier` to `WorkflowMultiChannelNotifier`);
   - `"IdentityNotifications"`: the Amharic identity emails and all identity SMS texts.

   Then set `AdminEmails`, `AdminMobiles` and `AdminRoles`. Regenerate the file with your public portal URL so the
   links are right (step 7).

7. **Regenerate the configuration** whenever a template, subject or SMS text changes, with the public portal URL
   of the environment:

   ```sh
   node ../../Platform-Setup/customizations/email-templates/_build/build-apim-notification-templates.js
   python tools/build-tenant-conf.py --portal-url https://devportal.ethiotelecom.et
   ```

   The first command is only needed when the API Manager notification texts changed (see
   [Email and SMS texts](#email-and-sms-texts)). The second reads everything under
   `Platform-Setup/customizations/email-templates` and writes `conf/tenant-conf-notifications.json`.

   The file is about 1.2 MB, because every email is a complete branded HTML document. The Advanced configuration
   is stored in `AM_SYSTEM_CONFIGS.CONFIGURATION`: `bytea` on PostgreSQL (used by dev, UAT and prod) has room for it.
   On MySQL that column is a `BLOB` (64 KB) and must be changed to `LONGBLOB` first.

8. **Workflows** (per tenant). In the Management Console, open **Main > Registry > Browse**, go to
   `/_system/governance/apimgt/applicationdata/workflow-extensions.xml`, choose **Edit as text** and set the
   executors as in `conf/workflow-extensions.xml`. Version 2 renamed every executor from `*EmailWorkflowExecutor`
   to `*MultiChannelWorkflowExecutor`, so replace the old entries: an old class name can no longer be loaded and
   that workflow would be auto-approved. Requests that were already pending before the upgrade still get their
   approved / rejected notification.

## Email and SMS texts

Every email uses the same ethio telecom layout as the identity emails (header, brand stripe, card, button, notices,
footer, dark mode, mobile layout), in English and in Amharic.

| Notification | Recipient | Texts |
|---|---|---|
| `new_api_version` | subscribers of the previous version | 1 |
| `workflow_pending` | admins (`AdminRoles`, `AdminEmails`, `AdminMobiles`) | generic + 12 workflow types |
| `workflow_approved` | the requester | generic + 12 workflow types |
| `workflow_rejected` | the requester | generic + 12 workflow types |
| `IdentityNotifications` | the user | 23 identity types (Amharic email, English and Amharic SMS) |

The 12 workflow types, each under `Overrides`: `AM_USER_SIGNUP`, `AM_APPLICATION_CREATION`,
`AM_APPLICATION_UPDATE`, `AM_APPLICATION_DELETION`, `AM_APPLICATION_REGISTRATION_PRODUCTION`,
`AM_APPLICATION_REGISTRATION_SANDBOX`, `AM_SUBSCRIPTION_CREATION`, `AM_SUBSCRIPTION_UPDATE`,
`AM_SUBSCRIPTION_DELETION`, `AM_API_STATE`, `AM_API_PRODUCT_STATE`, `AM_REVISION_DEPLOYMENT`. The generic text
is used for any other type. "Approval needed" emails link to the matching task list in the Admin Portal.

Where the texts live, under `Platform-Setup/customizations/email-templates`:

| What | Source | Generated |
|---|---|---|
| API Manager notifications (email subject, body, SMS) | `_build/build-apim-notification-templates.js` | `apim-notifications/english`, `apim-notifications/amharic`, `apim-notifications/manifest.json` |
| Identity emails | `_build/build-english-templates.js`, `_build/build-amharic-templates.js` | `english/`, `amharic/` |
| Identity SMS | `IDENTITY_SMS` in `tools/build-tenant-conf.py` | |
| `${details}` table and Amharic workflow labels | `Localization.java` | |

`apim-notifications/subjects-and-sms.txt` lists every API Manager subject and SMS in both languages, for review.
`node _build/build-apim-notification-templates.js --preview <dir>` writes a browsable gallery with sample values.

SMS texts are kept short. English texts use only the GSM 7-bit alphabet (both build scripts check this), so a text
of up to 160 characters is one message. Amharic is always sent as Unicode (70 characters per message): the workflow
texts take one or two messages. Identity texts that must carry the stock WSO2 confirmation or recovery link are
longer, because the link alone is about 190 characters.

## SMS gateway settings (`[multichannel_notification.sms]`)

| Key | Default | Meaning |
|---|---|---|
| `enable` | `true` | Switch SMS off without removing the settings. |
| `from` | | Sender number or short code, `{{from}}` in the payload. |
| `api_url` | | Gateway endpoint. SMS is off while this is empty. |
| `username`, `password` | | When both are set: `Authorization: Basic base64(username:password)`. |
| `api_key`, `api_key_header` | `apikey` | When `api_key` is set, it is sent in this header. Can be combined with Basic auth. |
| `http_method` | `POST` | |
| `content_type` | `application/json` | Decides how values are escaped in the payload: JSON, form, XML or plain. |
| `payload_template` | `{"from":"{{from}}","to":"{{to}}","text":"{{message}}"}` | `{{to}}` is `+2519...`, `{{to_digits}}` is `2519...`. |
| `default_country_code` | `251` | Turns `0911...` and `911...` into `+251911...`. |
| `connect_timeout_ms`, `read_timeout_ms` | `5000`, `10000` | |
| `max_length` | `0` | Cuts longer texts (0 = no limit). |
| `headers` | | Extra static headers: `"X-A=1;X-B=2"`. |

Any HTTP 2xx response counts as success. Anything else is logged with the status and the start of the response
body. Changes to this table take effect within 30 seconds, without a restart.

## Notifier settings (`Notifications` entries)

| Key | Applies to | Meaning |
|---|---|---|
| `Class` | all | `com.sybyl.apim.notifier.WorkflowMultiChannelNotifier` (workflow_*) or `com.sybyl.apim.notifier.NewApiVersionNotifier` (new_api_version) |
| `ClaimsRetrieverImplClass` | all | Required by API Manager's schema. Not used; keep the stock value. |
| `Title`, `Template` | all | English email subject and HTML body (required by the schema). |
| `SmsTemplate` | all | English SMS text. Without it, users who chose SMS get email. |
| `Languages` | all | `{"am": {"Title": ..., "Template": ..., "SmsTemplate": ...}}` |
| `Overrides` | workflow_* | Per workflow type: `Title`, `Template`, `SmsTemplate` and `Languages`. |
| `NotifyAdmins`, `NotifyRequester` | workflow_* | Defaults: admins for `workflow_pending`, requester for the outcomes. |
| `AdminEmails`, `AdminMobiles` | workflow_* | Fixed recipients. A comma-separated string or a JSON array. |
| `AdminLanguage` | workflow_* | Language of `AdminEmails` and `AdminMobiles`. Default `default_language`. |
| `AdminRoles` | workflow_* | Members of these roles are notified using their own profiles. |
| `SkipWorkflowTypes` | workflow_* | Workflow types this entry stays silent for. |

The text for language L is looked up in this order: `Overrides[type].Languages[L]`, then `Languages[L]`, then the
English text.

### Workflow placeholders (`${name}`)

Values are HTML-escaped in email bodies and inserted as they are in SMS texts. In Amharic, `${workflowLabel}`,
`${outcome}`, `${summary}` and the `${details}` labels are in Amharic. Names of applications, APIs, users and plans
are never translated.

`${summary}`, `${details}`, `${workflowLabel}`, `${workflowType}`, `${requester}`, `${outcome}`, `${comment}`,
`${description}`, `${requestedTime}`, `${externalReference}`, `${tenantDomain}`, `${applicationName}`,
`${applicationTier}`, `${keyType}`, `${apiName}`, `${apiVersion}`, `${apiContext}`, `${apiProvider}`, `${tier}`,
`${requestedTier}`, `${currentState}`, `${action}`, `${revisionId}`, `${environment}`.

### New API version placeholders

`${apiName}`, `${newVersion}`, `${oldVersion}`, `${apiProvider}`, `${subscriberCount}`, `${tenantDomain}`. The stock
`$1` to `$5` still work.

## Identity notifications (`IdentityNotifications`)

```json
"IdentityNotifications": {
  "Enabled": true,
  "EmailOnlyTemplateTypes": ["EmailConfirm"],
  "Templates": {
    "AskPassword": {
      "am": { "Subject": "...", "Body": "<html>...</html>", "Sms": "..." },
      "en": { "Sms": "..." }
    }
  }
}
```

- English email is always the stock registry template; `en` only carries the SMS text.
- Placeholders use the WSO2 syntax and are resolved by the stock code, exactly as in the registry templates:
  `{{user-name}}`, `{{confirmation-code}}`, `{{url:user-name}}`, `{{user.claim.givenname}}`,
  `{{carbon.product-url}}`, `{{otp-password}}`, ...
- `"Enabled": false`, or no `IdentityNotifications` key at all, gives the stock behaviour: English email only.
- Template types are matched without regard to case.

The 23 types covered: `AccountConfirmation`, `ResendAccountConfirmation`, `EmailConfirm`, `AccountDisable`,
`AccountEnable`, `AccountLock`, `AccountUnlock`, `AccountIdRecovery`, `AdminForcedPasswordReset`,
`resendAdminForcedPasswordReset`, `AdminForcedPasswordResetWithOTP`, `resendAdminForcedPasswordResetWithOTP`,
`AskPassword`, `resendAskPassword`, `PasswordReset`, `resendPasswordReset`, `passwordResetSucess`,
`initiateRecovery`, `OneTimePassword`, `TemporaryPassword`, `SelfSignUpSuccess`, `idleAccountReminder`,
`UnseenDeviceLogin`.

## Things to know

- **No approval, no notification.** Only the approval executors notify. API state transitions that are not in
  `stateList` are approved on the spot and send nothing.
- **The publish checklist survives the approval.** Stock API Manager drops "Deprecate old versions after
  publishing the API" and "Requires re-subscription when publishing the API" when `Created:Publish` needs
  approval: old versions are never deprecated and subscriptions are always copied to the new version. The
  `APIStateChange` and `APIProductStateChange` executors store the ticked items with the request (workflow
  metadata key `lifecycleChecklist`) and apply them when the admin approves. Requests raised before this version
  was deployed have no stored checklist and complete the stock way.
- **The Admin Portal sends a fixed note.** `${comment}` is "Approve workflow request." or "Reject workflow request."
  when the decision is made in the portal.
- **Requests raised before deployment.** Their outcome cannot be addressed, except for sign-ups.
- **The requester's profile is read when the decision is made**, before the stock completion runs, because a
  rejected sign-up deletes the user.
- **Logs mask contact details** (`+2519*****344`, `ab***@example.com`).
- **Review the Amharic texts** with a native speaker before go-live: `apim-notifications/subjects-and-sms.txt`
  and the preview gallery, the identity SMS in `tools/build-tenant-conf.py`, and the labels in `Localization.java`
  (see [Email and SMS texts](#email-and-sms-texts)).

## Verification status

- Compiled against the real API Manager 4.7.0 JARs (`build.sh`).
- 37 logic checks passed: claim parsing, channel fallbacks, phone number normalisation, payload escaping, TOML
  reading, template lookup and fallback, Amharic values, and legacy placeholders.
- An end-to-end SMS test against a local stub gateway passed: Basic auth and api key headers, the `+251` number
  and the Amharic UTF-8 body.
- `conf/tenant-conf-notifications.json`, merged into the stock tenant-conf.json, validates against API Manager's
  `tenant-config-schema.json` (checked with the schema library of the 4.7.0 pack).
- Template lookup checked against the generated file with the notifier's own code: for each notification type,
  each of the 12 workflow types (and an unknown one) and both languages, the right text is chosen and renders with no
  placeholder left. The `${details}` markup produced by `Localization.java` matches the generator's card.
- **Not yet run in a live server.** The OSGi wiring, the identity event registration, the `emailSend` override and
  delivery through a real SMS gateway must be checked in a non-production environment (checklist below).

## Test checklist

1. After the restart: no `ClassNotFoundException` and no bundle resolution errors. The log shows
   `Multi-channel notification handler registered`. In the OSGi console (`-DosgiConsole`), `ss com.sybyl` shows the
   bundle as ACTIVE.
2. English user, channel `email`: create a user with Ask Password. Exactly **one** English email arrives.
3. Amharic user, channel `email`: the Amharic email arrives.
4. Channel `sms` with a mobile number: an SMS arrives and no email. Remove the mobile number: the email arrives.
5. Channel `both`: both arrive.
6. Workflows: create an application. Admins are notified on their channels. Approve or reject it, and the owner is
   notified in their language.
7. Create a new version of a subscribed API: the subscribers are notified.

Enable debug logs in `repository/conf/log4j2.properties` and add `multichannel` to the `loggers` line:

```properties
logger.multichannel.name = com.sybyl.apim.notifier
logger.multichannel.level = DEBUG
```

## Layout

```
pom.xml, build.sh
src/main/osgi/MANIFEST.MF              OSGi bundle headers
conf/
  deployment.toml.snippet              SMTP, channel defaults, SMS gateway, identity event handler
  tenant-conf-notifications.json       Advanced configuration keys (generated)
  workflow-extensions.xml              executor mapping
tools/build-tenant-conf.py             generates tenant-conf-notifications.json from the email-templates folder
src/main/java/com/sybyl/apim/notifier/
  WorkflowMultiChannelNotifier.java           workflow_* notifier (email + SMS)
  NewApiVersionNotifier.java           new_api_version notifier (email + SMS)
  MultiChannelDelivery.java            groups recipients by channel and language, picks texts, sends
  Localization.java                    Amharic workflow labels, outcome, summary, details table
  UserProfileResolver.java             email, mobile, preferredChannel, preferredLanguage from the user store
  Recipient.java, NotificationChannel.java
  ChannelSettings.java                 reads [multichannel_notification] from deployment.toml
  EmailSender.java, SmsSender.java
  WorkflowNotificationDispatcher.java  hooks the executors call around execute() / complete()
  WorkflowContext.java, TemplateRenderer.java, WorkflowNotifierConstants.java
  executor/                            the eleven *MultiChannelWorkflowExecutor classes, and LifecycleChecklist
                                       (keeps the publish checklist across an approval)
  identity/                            identity notification handler and its template lookup
  internal/NotifierBundleActivator.java
```
