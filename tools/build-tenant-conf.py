#!/usr/bin/env python3
"""
Builds conf/tenant-conf-notifications.json: the keys to merge into the tenant's Advanced configuration
(Admin Portal > Settings > Advanced).

    python tools/build-tenant-conf.py [--templates <email-templates dir>] [--portal-url https://apim.example.et]

It produces:
  * "NotificationsEnabled" and the "Notifications" entries: new_api_version and workflow_pending / approved /
    rejected, each with a generic text and, under "Overrides", one text per approval workflow type (12 types).
    English and Amharic email and SMS texts are read from email-templates/apim-notifications, which
    email-templates/_build/build-apim-notification-templates.js generates;
  * "IdentityNotifications": the Amharic email templates of the WSO2 identity notifications (read from
    email-templates/amharic) and the English and Amharic SMS texts (IDENTITY_SMS below).

English identity emails are NOT included: they stay in the registry email templates (Carbon console).
Re-run this script whenever a template, a subject or an SMS text changes:

    node <email-templates>/_build/build-apim-notification-templates.js    # only when its texts changed
    python tools/build-tenant-conf.py --portal-url https://devportal.ethiotelecom.et
"""
import argparse
import json
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
PROJECT = os.path.dirname(HERE)
DEFAULT_TEMPLATES = os.path.normpath(os.path.join(
    PROJECT, "..", "..", "Platform-Setup", "customizations", "email-templates"))

# WSO2 template type -> file name stem in email-templates/<language>/
IDENTITY_TYPES = {
    "AccountConfirmation": "account-confirmation",
    "ResendAccountConfirmation": "resend-account-confirmation",
    "EmailConfirm": "email-confirm",
    "AccountDisable": "account-disable",
    "AccountEnable": "account-enabled",
    "AccountLock": "account-lock",
    "AccountUnlock": "account-unlock",
    "AccountIdRecovery": "account-id-recovery",
    "AdminForcedPasswordReset": "admin-forced-password-reset",
    "resendAdminForcedPasswordReset": "resend-admin-forced-password-reset",
    "AdminForcedPasswordResetWithOTP": "admin-forced-password-reset-with-otp",
    "resendAdminForcedPasswordResetWithOTP": "resend-admin-forced-password-reset-with-otp",
    "AskPassword": "ask-password",
    "resendAskPassword": "resend-ask-password",
    "PasswordReset": "password-reset",
    "resendPasswordReset": "resend-password-reset",
    "passwordResetSucess": "password-reset-success",
    "initiateRecovery": "initiate-recovery",
    "OneTimePassword": "one-time-password",
    "TemporaryPassword": "temporary-password",
    "SelfSignUpSuccess": "self-signup-success",
    "idleAccountReminder": "idel-account-reminder",
    "UnseenDeviceLogin": "unseen-device-login",
}

PORTAL = "{{carbon.product-url}}/devportal"
REG = ("{{carbon.product-url}}/accountrecoveryendpoint/confirmregistration.do?confirmation={{confirmation-code}}"
       "&userstoredomain={{userstore-domain}}&username={{url:user-name}}&tenantdomain={{tenant-domain}}")
REC = ("{{carbon.product-url}}/accountrecoveryendpoint/confirmrecovery.do?confirmation={{confirmation-code}}"
       "&userstoredomain={{userstore-domain}}&username={{url:user-name}}&tenantdomain={{tenant-domain}}")
CB = "&callback={{callback}}"

# Same prefixes as the API Manager notification SMS texts (build-apim-notification-templates.js).
EN = "Ethio Telecom API: "
AM = "ኢትዮ ቴሌኮም API፦ "

# SMS texts: short, one fact and one action. Links are only sent when the user must open them, and are put last so
# that punctuation never sticks to a URL. English must stay in the GSM 7-bit alphabet (checked in main()); Amharic
# is always sent as Unicode (70 characters per segment), so it is kept as short as possible.
IDENTITY_SMS = {
    "AccountConfirmation": (
        EN + "confirm your account {{user-name}}: " + REG + CB,
        AM + "መለያዎን {{user-name}} ያረጋግጡ፦ " + REG + CB),
    "ResendAccountConfirmation": (
        EN + "new confirmation link for {{user-name}}: " + REG,
        AM + "አዲስ የማረጋገጫ ሊንክ ለ{{user-name}}፦ " + REG),
    "EmailConfirm": (
        EN + "confirm your email address: " + REG,
        AM + "ኢሜይልዎን ያረጋግጡ፦ " + REG),
    "AccountDisable": (
        EN + "your account {{user-name}} is disabled. Not expected? Contact support.",
        AM + "መለያዎ {{user-name}} እንዳይሠራ ተደርጓል። ያልጠበቁት ከሆነ የድጋፍ ቡድኑን ያነጋግሩ።"),
    "AccountEnable": (
        EN + "your account {{user-name}} is enabled. You can sign in again.",
        AM + "መለያዎ {{user-name}} ነቅቷል። አሁን መግባት ይችላሉ።"),
    "AccountLock": (
        EN + "your account {{user-name}} is locked. Not you? Contact support.",
        AM + "መለያዎ {{user-name}} ተቆልፏል። እርስዎ ካልሆኑ የድጋፍ ቡድኑን ያነጋግሩ።"),
    "AccountUnlock": (
        EN + "your account {{user-name}} is unlocked. You can sign in again.",
        AM + "መለያዎ {{user-name}} ተከፍቷል። አሁን መግባት ይችላሉ።"),
    "AccountIdRecovery": (
        EN + "your username is {{user-name}}.",
        AM + "የተጠቃሚ ስምዎ {{user-name}} ነው።"),
    "AdminForcedPasswordReset": (
        EN + "please reset your password: " + REC,
        AM + "እባክዎ የይለፍ ቃልዎን ዳግም ያስጀምሩ፦ " + REC),
    "resendAdminForcedPasswordReset": (
        EN + "new password reset link: " + REC,
        AM + "አዲስ የይለፍ ቃል ማስጀመሪያ ሊንክ፦ " + REC),
    "AdminForcedPasswordResetWithOTP": (
        EN + "your one-time password is {{confirmation-code}}. Sign in with it and set a new password.",
        AM + "የአንድ ጊዜ የይለፍ ቃልዎ {{confirmation-code}} ነው። በእሱ ገብተው አዲስ ያዘጋጁ።"),
    "resendAdminForcedPasswordResetWithOTP": (
        EN + "your new one-time password is {{confirmation-code}}. Sign in with it and set a new password.",
        AM + "አዲሱ የአንድ ጊዜ የይለፍ ቃልዎ {{confirmation-code}} ነው። በእሱ ገብተው አዲስ ያዘጋጁ።"),
    "AskPassword": (
        EN + "set the password for {{user-name}}: " + REC,
        AM + "ለ{{user-name}} የይለፍ ቃል ያዘጋጁ፦ " + REC),
    "resendAskPassword": (
        EN + "new password setup link: " + REC,
        AM + "አዲስ የይለፍ ቃል ማዘጋጃ ሊንክ፦ " + REC),
    "PasswordReset": (
        EN + "reset your password (ignore if you did not ask): " + REC + CB,
        AM + "የይለፍ ቃል ማስጀመሪያ (ካልጠየቁ ችላ ይበሉ)፦ " + REC + CB),
    "resendPasswordReset": (
        EN + "new password reset link: " + REC + CB,
        AM + "አዲስ የይለፍ ቃል ማስጀመሪያ ሊንክ፦ " + REC + CB),
    "passwordResetSucess": (
        EN + "your password was changed. Not you? Contact support now.",
        AM + "የይለፍ ቃልዎ ተቀይሯል። እርስዎ ካልሆኑ የድጋፍ ቡድኑን ያነጋግሩ።"),
    "initiateRecovery": (
        EN + "a password reset was started on your account. Not you? Contact support.",
        AM + "የይለፍ ቃል ዳግም ማስጀመር ተጀምሯል። እርስዎ ካልሆኑ የድጋፍ ቡድኑን ያነጋግሩ።"),
    "OneTimePassword": (
        EN + "your one-time password is {{otp-password}}. Do not share it.",
        AM + "የአንድ ጊዜ የይለፍ ቃልዎ {{otp-password}} ነው። ለማንም አያጋሩ።"),
    "TemporaryPassword": (
        EN + "temporary password for {{user-name}}: {{temporary-password}} Change it after you sign in.",
        AM + "የ{{user-name}} ጊዜያዊ የይለፍ ቃል፦ {{temporary-password}} ከገቡ በኋላ ይቀይሩት።"),
    "SelfSignUpSuccess": (
        EN + "welcome! Your account is active. Sign in: " + PORTAL,
        AM + "እንኳን ደህና መጡ! መለያዎ ነቅቷል። ይግቡ፦ " + PORTAL),
    "idleAccountReminder": (
        EN + "your account is inactive. Sign in to keep it: " + PORTAL,
        AM + "መለያዎ ንቁ አይደለም። እንዲቆይ ይግቡ፦ " + PORTAL),
    "UnseenDeviceLogin": (
        EN + "new sign-in to {{username}} at {{login-time}}. Not you? Change your password.",
        AM + "{{login-time}} ላይ ወደ {{username}} አዲስ መግቢያ ተደርጓል። እርስዎ ካልሆኑ የይለፍ ቃልዎን ይቀይሩ።"),
}

CLAIMS_RETRIEVER = "org.wso2.carbon.apimgt.impl.token.DefaultClaimsRetriever"
NOTIFIER_CLASSES = {
    "new_api_version": "com.sybyl.apim.notifier.NewApiVersionNotifier",
    "workflow_pending": "com.sybyl.apim.notifier.WorkflowMultiChannelNotifier",
    "workflow_approved": "com.sybyl.apim.notifier.WorkflowMultiChannelNotifier",
    "workflow_rejected": "com.sybyl.apim.notifier.WorkflowMultiChannelNotifier",
}
# Who gets workflow_pending besides the admin role members: fixed addresses, set per environment.
PENDING_RECIPIENTS = {
    "AdminEmails": "apim-admins@example.com",
    "AdminMobiles": "",
    "AdminLanguage": "en",
    "AdminRoles": "admin",
}


def minify(html):
    """Drops the indentation and line breaks of a generated template; the markup is unchanged."""
    html = re.sub(r">\s*\n\s*<", "><", html.strip())
    return re.sub(r"\s*\n\s*", " ", html)


def apim_notifications(templates_dir, portal):
    """The "Notifications" entries, from the files written by build-apim-notification-templates.js."""
    root = os.path.join(templates_dir, "apim-notifications")
    manifest_path = os.path.join(root, "manifest.json")
    if not os.path.isfile(manifest_path):
        sys.exit("Missing " + manifest_path + ". Run: node " + os.path.join(templates_dir, "_build",
                                                                             "build-apim-notification-templates.js"))
    with open(manifest_path, encoding="utf-8") as f:
        manifest = json.load(f)

    def texts(entry):
        path = os.path.join(root, entry["file"])
        with open(path, encoding="utf-8") as f:
            body = minify(f.read())
        return {
            "Title": entry["subject"],
            "Template": body.replace("{{portal-url}}", portal),
            "SmsTemplate": entry["sms"].replace("{{portal-url}}", portal),
        }

    notifiers = {}
    for item in manifest:
        notifier = notifiers.setdefault(item["type"], {
            "Class": NOTIFIER_CLASSES[item["type"]],
            "ClaimsRetrieverImplClass": CLAIMS_RETRIEVER,
        })
        en, am = texts(item["en"]), texts(item["am"])
        if item["workflowType"] is None:
            notifier.update(en)
            notifier["Languages"] = {"am": am}
        else:
            override = dict(en)
            override["Languages"] = {"am": am}
            notifier.setdefault("Overrides", {})[item["workflowType"]] = override

    entries = []
    for notification_type in NOTIFIER_CLASSES:
        notifier = notifiers.get(notification_type)
        if notifier is None or "Template" not in notifier:
            sys.exit("No generic " + notification_type + " template in " + manifest_path)
        if notification_type == "workflow_pending":
            notifier.update(PENDING_RECIPIENTS)
        # Keep the generic texts first and the per-workflow Overrides last, for readability in the Admin Portal.
        if "Overrides" in notifier:
            notifier["Overrides"] = notifier.pop("Overrides")
        entries.append({"Type": notification_type, "Notifiers": [notifier]})
    return entries


def read_subjects(path):
    subjects = {}
    current = None
    with open(path, encoding="utf-8") as f:
        for line in f:
            if not line.strip():
                continue
            if line[0].isspace():
                if current:
                    subjects[current] = line.strip()
            else:
                current = line.strip()
    return subjects


def identity_notifications(templates_dir):
    am_dir = os.path.join(templates_dir, "amharic")
    subjects = read_subjects(os.path.join(am_dir, "subjects.txt"))
    templates = {}
    for template_type, stem in IDENTITY_TYPES.items():
        file_name = stem + "-amharic-template.html"
        path = os.path.join(am_dir, file_name)
        if not os.path.isfile(path):
            sys.exit("Missing Amharic template " + path)
        if file_name not in subjects:
            sys.exit("No subject for " + file_name + " in " + os.path.join(am_dir, "subjects.txt"))
        with open(path, encoding="utf-8") as f:
            body = minify(f.read())
        en_sms, am_sms = IDENTITY_SMS[template_type]
        templates[template_type] = {
            "am": {"Subject": subjects[file_name], "Body": body, "Sms": am_sms},
            "en": {"Sms": en_sms},
        }
    return {
        "Enabled": True,
        "EmailOnlyTemplateTypes": ["EmailConfirm"],
        "Templates": templates,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--templates", default=DEFAULT_TEMPLATES, help="email-templates directory")
    parser.add_argument("--portal-url", default="https://localhost:9443", help="public base URL of the portals")
    parser.add_argument("--out", default=os.path.join(PROJECT, "conf", "tenant-conf-notifications.json"))
    args = parser.parse_args()

    config = {
        "NotificationsEnabled": "true",
        "Notifications": apim_notifications(args.templates, args.portal_url.rstrip("/")),
        "IdentityNotifications": identity_notifications(args.templates),
    }
    text = json.dumps(config, ensure_ascii=False, indent=2)
    # Every placeholder must be closed; catches typos in the texts above.
    for bad in re.findall(r"\{\{[^}]*$|\$\{[^}]*$", text, flags=re.M):
        sys.exit("Unclosed placeholder: " + bad)
    # English SMS texts must stay in the GSM 7-bit alphabet, or every message is sent as Unicode.
    for en_sms, _ in IDENTITY_SMS.values():
        if re.search(r"[^A-Za-z0-9 @$_!\"#%&'()*+,\-./:;<=>?{}\[\]|~^\\]", en_sms):
            sys.exit("English SMS text is not GSM 7-bit: " + en_sms)
    with open(args.out, "w", encoding="utf-8", newline="\n") as f:
        f.write(text + "\n")
    overrides = sum(len(n["Notifiers"][0].get("Overrides", {})) for n in config["Notifications"])
    print("Wrote " + args.out + " (" + str(len(config["Notifications"]) ) + " notification types with "
          + str(overrides) + " per-workflow texts, " + str(len(config["IdentityNotifications"]["Templates"]))
          + " identity templates, " + str(len(text.encode("utf-8")) // 1024) + " KiB)")


if __name__ == "__main__":
    main()
