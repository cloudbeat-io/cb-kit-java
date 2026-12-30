package io.cloudbeat.common.har;

import io.cloudbeat.common.har.model.*;

import java.util.List;
import java.util.regex.Pattern;

/** Replaces passwords, tokens and cookies in a HAR, which is stored with the test result. */
public final class HarSecrets {
    static final String MASK = "***";
    private static final String NAME = "[\\w.:$\\-\\[\\]]*"
            + "(?:passw|passcode|pwd|secret|token|credential|authorization|api[-_]?key|session[-_]?id)"
            + "[\\w.:$\\-\\[\\]]*";
    private static final Pattern SECRET_NAME = Pattern.compile("(?i)" + NAME + "|cookie|set-cookie");
    /** name=value in a URL or a form */
    private static final Pattern SECRET_PARAM = Pattern.compile("(?i)((?:^|[?&#;])" + NAME + "=)[^&#;\\s]*");
    /** "name": "value" in JSON */
    private static final Pattern SECRET_JSON = Pattern.compile(
            "(?i)(\"" + NAME + "\"\\s*:\\s*)(?:\"(?:[^\"\\\\]|\\\\.)*+\"|-?\\d[\\w.+-]*)");

    private HarSecrets() { }

    public static void mask(final HarLog harLog) {
        for (final HarPage page : harLog.getPages())
            page.setTitle(maskText(page.getTitle()));
        for (final HarEntry entry : harLog.getEntries()) {
            final HarRequest request = entry.getRequest();
            request.setUrl(maskText(request.getUrl()));
            maskHeaders(request.getHeaders());
            maskCookies(request.getCookies());
            for (final HarQueryParam param : request.getQueryString())
                if (isSecret(param.getName()))
                    param.setValue(MASK);
            maskPostData(request.getPostData());
            final HarResponse response = entry.getResponse();
            response.setRedirectURL(maskText(response.getRedirectURL()));
            maskHeaders(response.getHeaders());
            maskCookies(response.getCookies());
            // the recorder's own copy of the response headers
            entry.getAdditional().remove("_extraResponseInfo_headers");
        }
    }

    /** Replaces the secrets in a text that may be a URL, a form or JSON. */
    public static String maskText(final String text) {
        if (text == null || text.isEmpty())
            return text;
        final String masked = SECRET_PARAM.matcher(text).replaceAll("$1" + MASK);
        return SECRET_JSON.matcher(masked).replaceAll("$1\"" + MASK + "\"");
    }

    private static boolean isSecret(final String name) {
        return name != null && SECRET_NAME.matcher(name).matches();
    }

    private static void maskHeaders(final List<HarHeader> headers) {
        for (final HarHeader header : headers)
            header.setValue(isSecret(header.getName()) ? MASK : maskText(header.getValue()));
    }

    private static void maskCookies(final List<HarCookie> cookies) {
        for (final HarCookie cookie : cookies)
            cookie.setValue(MASK);
    }

    private static void maskPostData(final HarPostData postData) {
        if (postData == null)
            return;
        if (postData.getParams() != null)
            for (final HarPostDataParam param : postData.getParams())
                if (isSecret(param.getName()))
                    param.setValue(MASK);
        postData.setText(maskText(postData.getText()));
    }
}
