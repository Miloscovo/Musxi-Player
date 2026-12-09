package tech.musxi.core.net;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.Map;

/** UTF-8 form encoding that retains the caller's parameter order. */
public final class FormEncoding {
    private FormEncoding() {}

    public static String encode(Map<String, String> parameters) {
        StringBuilder form = new StringBuilder();
        for (Map.Entry<String, String> entry : parameters.entrySet()) {
            if (form.length() > 0) form.append('&');
            form.append(encodeComponent(entry.getKey())).append('=').append(encodeComponent(entry.getValue()));
        }
        return form.toString();
    }

    public static String encodeComponent(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
