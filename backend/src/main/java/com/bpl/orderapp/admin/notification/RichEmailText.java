package com.bpl.orderapp.admin.notification;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns an admin-written custom email message into safe HTML.
 *
 * <p>Only these are kept as markup: {@code <b> <i> <u> <br>}, {@code <span style="color:#hex">},
 * {@code <font color="#hex" size="1-7">} and {@code <a href="https://...">} (http, https or mailto only),
 * with their closing tags. Any other text, including any other tag or attribute, is escaped and shows as
 * plain text, so a message cannot add scripts, other styles or {@code javascript:} links.
 */
final class RichEmailText {

    private static final String HEX = "#[0-9a-fA-F]{3,8}";
    private static final Pattern ALLOWED_TAG = Pattern.compile(
            "<(?:"
                    + "/?(?:b|i|u)"
                    + "|br\s*/?"
                    + "|/(?:span|font|a)"
                    + "|span\s+style\s*=\s*\"\s*color\s*:\s*" + HEX + "\s*;?\s*\""
                    + "|font(?:\s+color\s*=\s*\"" + HEX + "\"|\s+size\s*=\s*\"[1-7]\")+"
                    + "|a\s+href\s*=\s*\"(?:https?://|mailto:)[^\"<>\s]+\""
                    + ")\s*>",
            Pattern.CASE_INSENSITIVE);

    private RichEmailText() {}

    /** Substitutes the placeholders (values escaped, so they cannot add markup), then keeps allowed tags. */
    static String render(String template, String appName, String actor, String role, String timestamp) {
        String html = sanitize(template);
        return NotificationMessageTemplates.substitute(
                html, escape(appName), escape(actor), escape(role), escape(timestamp));
    }

    static String sanitize(String template) {
        StringBuilder out = new StringBuilder();
        Matcher m = ALLOWED_TAG.matcher(template);
        int last = 0;
        while (m.find()) {
            out.append(escape(template.substring(last, m.start())));
            out.append(m.group());
            last = m.end();
        }
        out.append(escape(template.substring(last)));
        return out.toString();
    }

    private static String escape(String value) {
        if (value == null) {
            return null;
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
