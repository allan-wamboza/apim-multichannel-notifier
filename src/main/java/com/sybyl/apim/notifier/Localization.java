package com.sybyl.apim.notifier;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.sybyl.apim.notifier.WorkflowNotifierConstants.LANG_AMHARIC;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.TYPE_APPROVED;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.TYPE_REJECTED;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_API_PRODUCT_STATE;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_API_STATE;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_APPLICATION_CREATION;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_APPLICATION_DELETION;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_APPLICATION_REGISTRATION_PRODUCTION;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_APPLICATION_REGISTRATION_SANDBOX;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_APPLICATION_UPDATE;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_REVISION_DEPLOYMENT;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_SUBSCRIPTION_CREATION;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_SUBSCRIPTION_DELETION;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_SUBSCRIPTION_UPDATE;
import static com.sybyl.apim.notifier.WorkflowNotifierConstants.WF_USER_SIGNUP;

/**
 * Language-dependent values of the workflow placeholders: ${workflowLabel}, ${outcome}, ${summary} and the labels
 * of the ${details} table. English comes from {@link WorkflowContext}; Amharic is provided here.
 * <p>
 * Names (applications, APIs, users, plans) are never translated.
 */
public final class Localization {

    /** Rows of the ${details} table: context key, English label, Amharic label. */
    private static final String[][] DETAIL_ROWS = {
            {WorkflowContext.WORKFLOW_LABEL, "Request type", "የጥያቄ ዓይነት"},
            {WorkflowContext.REQUESTER, "Requested by", "ጠያቂ"},
            {WorkflowContext.APPLICATION_NAME, "Application", "አፕሊኬሽን"},
            {WorkflowContext.APPLICATION_TIER, "Application quota", "የአፕሊኬሽን ኮታ"},
            {WorkflowContext.KEY_TYPE, "Key type", "የቁልፍ ዓይነት"},
            {WorkflowContext.API_NAME, "API", "API"},
            {WorkflowContext.API_VERSION, "API version", "የAPI ስሪት"},
            {WorkflowContext.API_PROVIDER, "API provider", "የAPI አቅራቢ"},
            {WorkflowContext.TIER, "Business plan", "የአገልግሎት ዕቅድ"},
            {WorkflowContext.REQUESTED_TIER, "Requested business plan", "የተጠየቀ የአገልግሎት ዕቅድ"},
            {WorkflowContext.CURRENT_STATE, "Current state", "የአሁኑ ሁኔታ"},
            {WorkflowContext.ACTION, "Lifecycle action", "የሕይወት ዑደት እርምጃ"},
            {WorkflowContext.REVISION_ID, "Revision", "ክለሳ"},
            {WorkflowContext.ENVIRONMENT, "Gateway environment", "የጌትዌይ አካባቢ"},
            {WorkflowContext.REQUESTED_TIME, "Requested on", "የተጠየቀበት ጊዜ"},
            {WorkflowContext.COMMENT, "Reviewer note", "የገምጋሚ ማስታወሻ"},
    };

    private static final Map<String, String> AMHARIC_LABELS = new HashMap<>();

    static {
        AMHARIC_LABELS.put(WF_USER_SIGNUP, "የተጠቃሚ ምዝገባ");
        AMHARIC_LABELS.put(WF_APPLICATION_CREATION, "አፕሊኬሽን መፍጠር");
        AMHARIC_LABELS.put(WF_APPLICATION_UPDATE, "የአፕሊኬሽን ማሻሻያ");
        AMHARIC_LABELS.put(WF_APPLICATION_DELETION, "አፕሊኬሽን መሰረዝ");
        AMHARIC_LABELS.put(WF_APPLICATION_REGISTRATION_PRODUCTION, "የፕሮዳክሽን ቁልፎች ማመንጨት");
        AMHARIC_LABELS.put(WF_APPLICATION_REGISTRATION_SANDBOX, "የሳንድቦክስ ቁልፎች ማመንጨት");
        AMHARIC_LABELS.put(WF_SUBSCRIPTION_CREATION, "ሰብስክሪፕሽን");
        AMHARIC_LABELS.put(WF_SUBSCRIPTION_UPDATE, "የሰብስክሪፕሽን ዕቅድ ለውጥ");
        AMHARIC_LABELS.put(WF_SUBSCRIPTION_DELETION, "ሰብስክሪፕሽን መሰረዝ");
        AMHARIC_LABELS.put(WF_API_STATE, "የAPI የሕይወት ዑደት ለውጥ");
        AMHARIC_LABELS.put(WF_API_PRODUCT_STATE, "የAPI ምርት የሕይወት ዑደት ለውጥ");
        AMHARIC_LABELS.put(WF_REVISION_DEPLOYMENT, "የAPI ክለሳ ማሰማራት");
    }

    private Localization() {
    }

    /**
     * The workflow values for one language. For English they are returned as they are (plus ${outcome}); for Amharic
     * ${workflowLabel}, ${outcome} and ${summary} are replaced by their Amharic form.
     */
    public static Map<String, String> workflowValues(Map<String, String> context, String notificationType,
                                                     String language) {
        Map<String, String> values = new LinkedHashMap<>(context);
        boolean amharic = LANG_AMHARIC.equals(language);
        values.put(WorkflowContext.OUTCOME, outcome(notificationType, amharic));
        if (amharic) {
            String type = context.get(WorkflowContext.WORKFLOW_TYPE);
            String label = AMHARIC_LABELS.getOrDefault(type, context.get(WorkflowContext.WORKFLOW_LABEL));
            if (label != null) {
                values.put(WorkflowContext.WORKFLOW_LABEL, label);
            }
            values.put(WorkflowContext.SUMMARY, amharicSummary(label, context));
        }
        return values;
    }

    /*
     * The ${details} table is styled like the key/value card of the ethio telecom email templates
     * (Platform-Setup/customizations/email-templates/_build/build-apim-notification-templates.js, card()), including
     * the class names the templates' dark-mode and mobile CSS uses. Keep the two in step.
     */
    private static final String FONT_EN = "'Open Sans', 'Segoe UI', 'Helvetica Neue', Helvetica, Arial, sans-serif";
    private static final String FONT_AM =
            "'Noto Sans Ethiopic', Nyala, Ebrima, Kefa, 'Abyssinica SIL', 'Open Sans', 'Segoe UI', Arial, sans-serif";

    /**
     * Builds the HTML table behind the ${details} placeholder, with labels in the given language. Rows without a
     * value are left out; with no rows at all the placeholder renders as nothing.
     */
    public static String detailsTable(Map<String, String> values, String language) {
        boolean amharic = LANG_AMHARIC.equals(language);
        boolean product = WF_API_PRODUCT_STATE.equals(values.get(WorkflowContext.WORKFLOW_TYPE));
        List<String[]> rows = new ArrayList<>();
        for (String[] row : DETAIL_ROWS) {
            String value = values.get(row[0]);
            if (WorkflowContext.isBlank(value)) {
                continue;
            }
            String label;
            if (amharic) {
                label = product && row[2].contains("API") ? row[2].replaceFirst("API", "API ምርት") : row[2];
            } else {
                label = product && row[1].startsWith("API") ? row[1].replaceFirst("API", "API product") : row[1];
            }
            rows.add(new String[]{label, value});
        }
        if (rows.isEmpty()) {
            return "";
        }
        String font = amharic ? FONT_AM : FONT_EN;
        int lineHeight = amharic ? 22 : 20;
        StringBuilder html = new StringBuilder(512 + rows.size() * 600);
        html.append("<table role=\"presentation\" class=\"et-panel\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" "
                + "border=\"0\" style=\"margin:8px 0 24px 0;background-color:#F7F9F3;border:1px solid #E2E7DA;"
                + "border-left:4px solid #8CC63F;border-radius:6px;\">");
        for (int i = 0; i < rows.size(); i++) {
            int top = i == 0 ? 16 : 0;
            int bottom = i == rows.size() - 1 ? 16 : 10;
            html.append("<tr><td class=\"et-stack et-k et-muted\" valign=\"top\" style=\"padding:").append(top)
                    .append("px 8px ").append(bottom).append("px 20px;width:150px;font-family:").append(font)
                    .append(";font-size:13px;line-height:").append(lineHeight).append("px;color:#5B6B7C;\">")
                    .append(TemplateRenderer.escapeHtml(rows.get(i)[0]))
                    .append("</td><td class=\"et-stack et-v et-strong\" valign=\"top\" style=\"padding:").append(top)
                    .append("px 20px ").append(bottom).append("px 8px;font-family:").append(font)
                    .append(";font-size:14px;line-height:").append(lineHeight)
                    .append("px;color:#0B1F33;font-weight:600;word-break:break-word;\">")
                    .append(TemplateRenderer.escapeHtml(rows.get(i)[1]))
                    .append("</td></tr>");
        }
        return html.append("</table>").toString();
    }

    private static String outcome(String notificationType, boolean amharic) {
        if (TYPE_APPROVED.equals(notificationType)) {
            return amharic ? "ጸድቋል" : "approved";
        }
        if (TYPE_REJECTED.equals(notificationType)) {
            return amharic ? "ውድቅ ተደርጓል" : "rejected";
        }
        return amharic ? "ይሁንታ በመጠባበቅ ላይ" : "pending approval";
    }

    /** "<label>፦ <what it is about>", e.g. "ሰብስክሪፕሽን፦ 'TestApp' → PizzaShackAPI 1.0.0 (Gold)". */
    private static String amharicSummary(String label, Map<String, String> c) {
        StringBuilder about = new StringBuilder();
        String app = c.get(WorkflowContext.APPLICATION_NAME);
        String api = (nvl(c.get(WorkflowContext.API_NAME)) + " " + nvl(c.get(WorkflowContext.API_VERSION))).trim();
        if (!WorkflowContext.isBlank(app)) {
            about.append('\'').append(app).append('\'');
        }
        if (!api.isEmpty()) {
            about.append(about.length() > 0 ? " → " : "").append(api);
        }
        if (WF_USER_SIGNUP.equals(c.get(WorkflowContext.WORKFLOW_TYPE)) && c.get(WorkflowContext.REQUESTER) != null) {
            about.append(c.get(WorkflowContext.REQUESTER));
        }
        String tier = c.get(WorkflowContext.REQUESTED_TIER) != null ? c.get(WorkflowContext.REQUESTED_TIER)
                : c.get(WorkflowContext.TIER);
        if (tier != null) {
            about.append(" (").append(tier).append(')');
        }
        if (c.get(WorkflowContext.ACTION) != null) {
            about.append(" — ").append(c.get(WorkflowContext.ACTION));
        }
        if (c.get(WorkflowContext.ENVIRONMENT) != null) {
            about.append(" — ").append(c.get(WorkflowContext.ENVIRONMENT));
        }
        String head = label == null ? "" : label;
        return about.length() == 0 ? head : head + "፦ " + about;
    }

    private static String nvl(String value) {
        return value == null ? "" : value;
    }
}
