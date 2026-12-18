package com.sybyl.apim.notifier;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Replaces <code>${name}</code> placeholders. Unknown placeholders render as an empty string.
 */
public final class TemplateRenderer {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([A-Za-z0-9_.-]+)}");

    private TemplateRenderer() {
    }

    /**
     * Renders an HTML body. Values are HTML-escaped because they come from users (application names, comments ...).
     *
     * @param template  HTML with placeholders
     * @param values    plain-text values, escaped on insertion
     * @param rawValues ready-made HTML fragments, inserted as they are; these win over {@code values}
     */
    public static String html(String template, Map<String, String> values, Map<String, String> rawValues) {
        return render(template, values, rawValues, true);
    }

    /** Renders a subject line: no escaping, and line breaks are removed so a value cannot add mail headers. */
    public static String subject(String template, Map<String, String> values) {
        return render(template, values, null, false).replaceAll("[\\r\\n]+", " ").trim();
    }

    /** Renders a plain-text message (SMS): no escaping, line breaks kept, runs of blanks collapsed. */
    public static String text(String template, Map<String, String> values) {
        return render(template, values, null, false).replaceAll("[ \\t]{2,}", " ").trim();
    }

    private static String render(String template, Map<String, String> values, Map<String, String> rawValues,
                                 boolean escape) {
        if (template == null) {
            return "";
        }
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuffer out = new StringBuffer(template.length() + 256);
        while (matcher.find()) {
            String key = matcher.group(1);
            String replacement;
            if (rawValues != null && rawValues.containsKey(key)) {
                replacement = rawValues.get(key);
            } else {
                String value = values == null ? null : values.get(key);
                replacement = value == null ? "" : (escape ? escapeHtml(value) : value);
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement == null ? "" : replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    public static String escapeHtml(String value) {
        StringBuilder sb = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '&':
                    sb.append("&amp;");
                    break;
                case '<':
                    sb.append("&lt;");
                    break;
                case '>':
                    sb.append("&gt;");
                    break;
                case '"':
                    sb.append("&quot;");
                    break;
                case '\'':
                    sb.append("&#39;");
                    break;
                default:
                    sb.append(c);
            }
        }
        return sb.toString();
    }
}
