package com.sybyl.apim.notifier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Sends SMS through the HTTP gateway configured under {@code [multichannel_notification.sms]} in deployment.toml.
 * <p>
 * Messages go out on a small background pool, so a slow gateway never holds up a login, a password reset or a
 * workflow. A failure is logged and never thrown to the caller.
 * <p>
 * Authentication: an {@code Authorization: Basic} header when username and password are set, and the api key
 * header (default {@code apikey}) when api_key is set. Both can be used together.
 */
public final class SmsSender {

    private static final Log log = LogFactory.getLog(SmsSender.class);

    private static final ThreadPoolExecutor POOL = new ThreadPoolExecutor(2, 4, 60L, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1000), new DaemonFactory());

    private static volatile HttpClient client;
    private static volatile int clientTimeout = -1;

    private SmsSender() {
    }

    /** Queues one message. Returns false when SMS is not configured or the number is unusable. */
    public static boolean sendAsync(String mobile, String message, String reference) {
        ChannelSettings settings = ChannelSettings.get();
        if (!settings.smsEnabled()) {
            log.warn("SMS requested for " + reference + " but [multichannel_notification.sms] is not configured "
                    + "(enable = true and api_url) in deployment.toml; SMS skipped.");
            return false;
        }
        String to = normalise(mobile, settings.smsDefaultCountryCode());
        if (to == null) {
            log.warn("Mobile number " + Recipient.mask(mobile) + " is not usable; SMS for " + reference + " skipped.");
            return false;
        }
        String text = message == null ? "" : message.trim();
        if (text.isEmpty()) {
            log.warn("Empty SMS text for " + reference + "; nothing sent.");
            return false;
        }
        if (settings.smsMaxLength() > 0 && text.length() > settings.smsMaxLength()) {
            text = text.substring(0, settings.smsMaxLength());
        }
        String finalText = text;
        try {
            POOL.execute(() -> send(settings, to, finalText, reference));
            return true;
        } catch (RejectedExecutionException e) {
            log.error("SMS queue is full; SMS to " + Recipient.mask(to) + " for " + reference + " dropped.");
            return false;
        }
    }

    private static void send(ChannelSettings settings, String to, String message, String reference) {
        try {
            String contentType = settings.smsContentType();
            String body = payload(settings.smsPayloadTemplate(), contentType, settings.smsFrom(), to, message);
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(settings.smsApiUrl()))
                    .timeout(Duration.ofMillis(settings.smsReadTimeoutMillis()))
                    .header("Content-Type", contentType.contains("charset") ? contentType
                            : contentType + "; charset=UTF-8")
                    .header("Accept", "application/json, text/plain, */*");
            if (!settings.smsUsername().isEmpty() && !settings.smsPassword().isEmpty()) {
                String token = Base64.getEncoder().encodeToString(
                        (settings.smsUsername() + ":" + settings.smsPassword()).getBytes(StandardCharsets.UTF_8));
                request.header("Authorization", "Basic " + token);
            }
            if (!settings.smsApiKey().isEmpty()) {
                request.header(settings.smsApiKeyHeader(), settings.smsApiKey());
            }
            for (Map.Entry<String, String> header : settings.smsExtraHeaders().entrySet()) {
                request.header(header.getKey(), header.getValue());
            }
            request.method(settings.smsHttpMethod(), HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));

            HttpResponse<String> response = client(settings.smsConnectTimeoutMillis())
                    .send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() / 100 == 2) {
                if (log.isDebugEnabled()) {
                    log.debug("SMS for " + reference + " accepted by the gateway for " + Recipient.mask(to)
                            + " (HTTP " + response.statusCode() + ")");
                }
            } else {
                log.error("SMS gateway refused the SMS for " + reference + " to " + Recipient.mask(to) + ": HTTP "
                        + response.statusCode() + " " + abbreviate(response.body()));
            }
        } catch (IOException | RuntimeException e) {
            log.error("Could not send the SMS for " + reference + " to " + Recipient.mask(to) + ": " + e, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("Interrupted while sending the SMS for " + reference);
        }
    }

    /**
     * Turns a stored number into international form: spaces, dashes and brackets are dropped, "00" becomes "+",
     * a leading "0" becomes the default country code, and a bare national number gets the country code.
     *
     * @return e.g. "+251911223344", or null when it is not a phone number
     */
    static String normalise(String mobile, String countryCode) {
        if (mobile == null) {
            return null;
        }
        String digits = mobile.trim().replaceAll("[\\s()\\-.]", "");
        if (digits.startsWith("00")) {
            digits = "+" + digits.substring(2);
        }
        if (!digits.matches("^\\+?[0-9]{6,15}$")) {
            return null;
        }
        if (digits.startsWith("+")) {
            return digits;
        }
        if (!countryCode.isEmpty() && digits.startsWith(countryCode) && digits.length() > 10) {
            return "+" + digits;
        }
        if (digits.startsWith("0")) {
            return "+" + countryCode + digits.substring(1);
        }
        return "+" + countryCode + digits;
    }

    /** Fills the payload template, escaping each value for the content type. */
    static String payload(String template, String contentType, String from, String to, String message) {
        String type = contentType.toLowerCase(Locale.ROOT);
        String toDigits = to.startsWith("+") ? to.substring(1) : to;
        return template.replace("{{from}}", escape(from, type))
                .replace("{{to_digits}}", escape(toDigits, type))
                .replace("{{to}}", escape(to, type))
                .replace("{{message}}", escape(message, type));
    }

    private static String escape(String value, String contentType) {
        if (value == null) {
            return "";
        }
        if (contentType.contains("json")) {
            return jsonEscape(value);
        }
        if (contentType.contains("x-www-form-urlencoded")) {
            return URLEncoder.encode(value, StandardCharsets.UTF_8);
        }
        if (contentType.contains("xml")) {
            return TemplateRenderer.escapeHtml(value);
        }
        return value;
    }

    static String jsonEscape(String value) {
        StringBuilder out = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"': out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
            }
        }
        return out.toString();
    }

    private static HttpClient client(int connectTimeoutMillis) {
        HttpClient current = client;
        if (current == null || clientTimeout != connectTimeoutMillis) {
            synchronized (SmsSender.class) {
                if (client == null || clientTimeout != connectTimeoutMillis) {
                    client = HttpClient.newBuilder()
                            .connectTimeout(Duration.ofMillis(connectTimeoutMillis))
                            .followRedirects(HttpClient.Redirect.NORMAL)
                            .build();
                    clientTimeout = connectTimeoutMillis;
                }
                current = client;
            }
        }
        return current;
    }

    private static String abbreviate(String body) {
        if (body == null) {
            return "";
        }
        return body.length() > 300 ? body.substring(0, 300) + "..." : body;
    }

    private static final class DaemonFactory implements java.util.concurrent.ThreadFactory {
        private final AtomicInteger count = new AtomicInteger();

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "multichannel-sms-" + count.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        }
    }
}
