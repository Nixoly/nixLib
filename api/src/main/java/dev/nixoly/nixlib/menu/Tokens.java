package dev.nixoly.nixlib.menu;

import java.util.Map;

final class Tokens {

    private Tokens() {
    }

    static String fill(String text, Map<String, String> values) {
        int open = text.indexOf('{');
        if (open < 0 || values.isEmpty()) {
            return text;
        }
        StringBuilder out = null;
        int copied = 0;
        while (open >= 0) {
            int close = text.indexOf('}', open + 1);
            if (close < 0) {
                break;
            }
            int nested = text.indexOf('{', open + 1);
            if (nested >= 0 && nested < close) {
                return fillInOrder(text, values);
            }
            String value = values.get(text.substring(open + 1, close));
            if (value != null) {
                if (value.indexOf('{') >= 0 || value.indexOf('}') >= 0) {
                    return fillInOrder(text, values);
                }
                if (out == null) {
                    out = new StringBuilder(text.length() + 16);
                }
                out.append(text, copied, open).append(value);
                copied = close + 1;
            }
            open = nested;
        }
        return out == null ? text : out.append(text, copied, text.length()).toString();
    }

    private static String fillInOrder(String text, Map<String, String> values) {
        String out = text;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            out = out.replace("{" + entry.getKey() + "}", entry.getValue());
        }
        return out;
    }
}
