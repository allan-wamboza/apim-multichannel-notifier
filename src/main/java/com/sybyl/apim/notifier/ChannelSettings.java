package com.sybyl.apim.notifier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Server-wide notification settings, read from {@code <API-M_HOME>/repository/conf/deployment.toml}:
 * <pre>
 * [multichannel_notification]
 * default_channel = "email"          # used when a user has no preferredChannel
 * default_language = "en"            # used when a user has no preferredLanguage
 *
 * [multichannel_notification.sms]
 * enable = true
 * from = "8xxx"
 * api_url = "https://sms-gateway.example.et/send"
 * username = "..."                   # with password: adds an Authorization: Basic header
 * password = "$env{SMS_PASSWORD}"
 * api_key = "..."                    # adds the api key header
 * </pre>
 * API Manager ignores tables it does not know, so these keys do not disturb the server's own configuration. The file
 * is re-read when it changes on disk (checked at most every 30 seconds), so no restart is needed for SMS changes.
 * <p>
 * Values may reference {@code $env{NAME}} (environment variable) or {@code $sys{name}} (system property) to keep
 * secrets out of the file.
 */
public final class ChannelSettings {

    private static final Log log = LogFactory.getLog(ChannelSettings.class);

    static final String ROOT_TABLE = "multichannel_notification";
    static final String SMS_TABLE = ROOT_TABLE + ".sms";

    public static final String DEFAULT_CHANNEL_CLAIM = "http://wso2.org/claims/identity/preferredChannel";
    public static final String DEFAULT_LANGUAGE_CLAIM = "http://wso2.org/claims/preferredLanguage";
    public static final String DEFAULT_MOBILE_CLAIM = "http://wso2.org/claims/mobile";
    public static final String DEFAULT_EMAIL_CLAIM = "http://wso2.org/claims/emailaddress";

    private static final long RECHECK_MILLIS = 30_000L;
    private static final Pattern ENV_REF = Pattern.compile("\\$(env|sys)\\{([^}]+)}");

    private static volatile ChannelSettings current;
    private static volatile long lastChecked;
    private static volatile long loadedModified = -1L;

    private final Map<String, String> root;
    private final Map<String, String> sms;

    private ChannelSettings(Map<String, String> root, Map<String, String> sms) {
        this.root = root;
        this.sms = sms;
    }

    /** The current settings. Never null: when the file or the tables are missing, the defaults apply. */
    public static ChannelSettings get() {
        long now = System.currentTimeMillis();
        ChannelSettings settings = current;
        if (settings != null && now - lastChecked < RECHECK_MILLIS) {
            return settings;
        }
        synchronized (ChannelSettings.class) {
            if (current != null && now - lastChecked < RECHECK_MILLIS) {
                return current;
            }
            lastChecked = now;
            File file = deploymentToml();
            long modified = file == null ? 0L : file.lastModified();
            if (current == null || modified != loadedModified) {
                current = load(file);
                loadedModified = modified;
            }
            return current;
        }
    }

    // ---- Channel and language defaults ----

    public NotificationChannel defaultChannel() {
        return NotificationChannel.parse(root.get("default_channel"), NotificationChannel.EMAIL);
    }

    public String defaultLanguage() {
        return Recipient.parseLanguage(root.get("default_language"), WorkflowNotifierConstants.LANG_ENGLISH);
    }

    public String channelClaim() {
        return valueOr(root, "preferred_channel_claim", DEFAULT_CHANNEL_CLAIM);
    }

    public String languageClaim() {
        return valueOr(root, "preferred_language_claim", DEFAULT_LANGUAGE_CLAIM);
    }

    public String mobileClaim() {
        return valueOr(root, "mobile_claim", DEFAULT_MOBILE_CLAIM);
    }

    public String emailClaim() {
        return valueOr(root, "email_claim", DEFAULT_EMAIL_CLAIM);
    }

    // ---- SMS gateway ----

    /** True when SMS is switched on and an API URL is configured. */
    public boolean smsEnabled() {
        return bool(sms.get("enable"), true) && !isBlank(sms.get("api_url"));
    }

    public String smsFrom() {
        return valueOr(sms, "from", "");
    }

    public String smsApiUrl() {
        return valueOr(sms, "api_url", "");
    }

    public String smsUsername() {
        return valueOr(sms, "username", "");
    }

    public String smsPassword() {
        return valueOr(sms, "password", "");
    }

    public String smsApiKey() {
        return valueOr(sms, "api_key", "");
    }

    public String smsApiKeyHeader() {
        return valueOr(sms, "api_key_header", "apikey");
    }

    public String smsHttpMethod() {
        return valueOr(sms, "http_method", "POST").toUpperCase(Locale.ROOT);
    }

    public String smsContentType() {
        return valueOr(sms, "content_type", "application/json");
    }

    /**
     * Request body. {{from}}, {{to}}, {{to_digits}} and {{message}} are replaced, escaped for the content type
     * (JSON, form or plain).
     */
    public String smsPayloadTemplate() {
        return valueOr(sms, "payload_template", "{\"from\":\"{{from}}\",\"to\":\"{{to}}\",\"text\":\"{{message}}\"}");
    }

    /** Country code without "+", used to turn a local number such as 0911223344 into +251911223344. */
    public String smsDefaultCountryCode() {
        return valueOr(sms, "default_country_code", "251").replace("+", "");
    }

    public int smsConnectTimeoutMillis() {
        return integer(sms.get("connect_timeout_ms"), 5000);
    }

    public int smsReadTimeoutMillis() {
        return integer(sms.get("read_timeout_ms"), 10000);
    }

    /** Messages longer than this are cut (0 = no limit). Most gateways split long texts themselves. */
    public int smsMaxLength() {
        return integer(sms.get("max_length"), 0);
    }

    /** Extra static headers: {@code headers = "X-Client=apim;X-Channel=portal"}. */
    public Map<String, String> smsExtraHeaders() {
        String raw = sms.get("headers");
        if (isBlank(raw)) {
            return Collections.emptyMap();
        }
        Map<String, String> headers = new HashMap<>();
        for (String pair : raw.split(";")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                headers.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
            }
        }
        return headers;
    }

    // ---- Loading ----

    private static File deploymentToml() {
        String carbonHome = System.getProperty("carbon.home");
        if (isBlank(carbonHome)) {
            return null;
        }
        File file = new File(carbonHome, "repository" + File.separator + "conf" + File.separator + "deployment.toml");
        return file.isFile() ? file : null;
    }

    private static ChannelSettings load(File file) {
        Map<String, Map<String, String>> tables = Collections.emptyMap();
        if (file != null) {
            try {
                tables = parse(Files.readAllLines(file.toPath(), StandardCharsets.UTF_8));
            } catch (IOException | RuntimeException e) {
                log.error("Could not read " + file + "; multi-channel notification settings fall back to defaults.", e);
            }
        }
        Map<String, String> root = tables.getOrDefault(ROOT_TABLE, Collections.emptyMap());
        Map<String, String> sms = tables.getOrDefault(SMS_TABLE, Collections.emptyMap());
        if (log.isDebugEnabled()) {
            log.debug("Loaded [" + ROOT_TABLE + "] keys " + root.keySet() + " and [" + SMS_TABLE + "] keys "
                    + sms.keySet());
        }
        return new ChannelSettings(root, sms);
    }

    /**
     * Minimal TOML reader for the two tables this extension owns: plain key = value pairs holding strings
     * (basic, literal and multi-line), booleans and numbers. Everything outside those tables is skipped.
     */
    static Map<String, Map<String, String>> parse(List<String> lines) {
        Map<String, Map<String, String>> tables = new HashMap<>();
        String table = null;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (line.startsWith("[")) {
                table = line.startsWith("[[") ? null : stripComment(line).replaceAll("[\\[\\]\\s\"']", "");
                continue;
            }
            if (table == null || !table.startsWith(ROOT_TABLE)) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq).trim().replaceAll("^[\"']|[\"']$", "");
            String rest = line.substring(eq + 1).trim();
            String value;
            if (rest.startsWith("'''") || rest.startsWith("\"\"\"")) {
                String quote = rest.substring(0, 3);
                StringBuilder text = new StringBuilder(rest.substring(3));
                while (text.indexOf(quote) < 0 && i + 1 < lines.size()) {
                    text.append('\n').append(lines.get(++i));
                }
                int end = text.indexOf(quote);
                String raw = end < 0 ? text.toString() : text.substring(0, end);
                if (raw.startsWith("\n")) {
                    raw = raw.substring(1);
                }
                value = "\"\"\"".equals(quote) ? unescape(raw) : raw;
            } else if (rest.startsWith("\"")) {
                value = unescape(readQuoted(rest, '"'));
            } else if (rest.startsWith("'")) {
                value = readQuoted(rest, '\'');
            } else {
                value = stripComment(rest).trim();
            }
            tables.computeIfAbsent(table, t -> new HashMap<>()).put(key, resolveReferences(value));
        }
        return tables;
    }

    private static String readQuoted(String text, char quote) {
        StringBuilder out = new StringBuilder();
        for (int i = 1; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quote == '"' && c == '\\' && i + 1 < text.length()) {
                out.append(c).append(text.charAt(++i));
                continue;
            }
            if (c == quote) {
                break;
            }
            out.append(c);
        }
        return out.toString();
    }

    private static String unescape(String value) {
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != '\\' || i + 1 >= value.length()) {
                out.append(c);
                continue;
            }
            char next = value.charAt(++i);
            switch (next) {
                case 'n': out.append('\n'); break;
                case 't': out.append('\t'); break;
                case 'r': out.append('\r'); break;
                case '"': out.append('"'); break;
                case '\\': out.append('\\'); break;
                case 'u':
                    if (i + 4 < value.length()) {
                        out.append((char) Integer.parseInt(value.substring(i + 1, i + 5), 16));
                        i += 4;
                        break;
                    }
                    out.append("\\u");
                    break;
                default: out.append('\\').append(next);
            }
        }
        return out.toString();
    }

    private static String stripComment(String value) {
        int hash = value.indexOf('#');
        return hash < 0 ? value : value.substring(0, hash);
    }

    private static String resolveReferences(String value) {
        Matcher matcher = ENV_REF.matcher(value);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String resolved = "env".equals(matcher.group(1)) ? System.getenv(matcher.group(2))
                    : System.getProperty(matcher.group(2));
            if (resolved == null) {
                log.warn("deployment.toml [" + ROOT_TABLE + "] refers to " + matcher.group() + ", which is not set.");
                resolved = "";
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(resolved));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String valueOr(Map<String, String> table, String key, String defaultValue) {
        String value = table.get(key);
        return isBlank(value) ? defaultValue : value.trim();
    }

    private static boolean bool(String value, boolean defaultValue) {
        return isBlank(value) ? defaultValue : Boolean.parseBoolean(value.trim());
    }

    private static int integer(String value, int defaultValue) {
        try {
            return isBlank(value) ? defaultValue : Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
