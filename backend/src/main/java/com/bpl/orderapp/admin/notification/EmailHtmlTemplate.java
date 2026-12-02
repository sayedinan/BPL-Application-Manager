package com.bpl.orderapp.admin.notification;

/**
 * The HTML layout of every email Watchtower sends.
 *
 * <p>Styles are written inline, with no {@code <style>} block, because some mail programs (Gmail when
 * it cuts or forwards a message, for one) drop styles defined at the top of a page.
 *
 * <p>Emails put names typed by users, such as application names, into HTML. Everything passed in is
 * escaped here, so such a name cannot add markup of its own. The one exception is
 * {@code detailRowsHtml}, which must be made with {@link #row}.
 */
final class EmailHtmlTemplate {

    // Red for something that happened outside the dashboard, blue for a deliberate action.
    private static final String COLOR_URGENT = "#d32f2f";
    private static final String COLOR_ROUTINE = "#1565c0";
    private static final String COLOR_TEXT = "#1a1a1a";
    private static final String COLOR_MUTED = "#666666";
    private static final String COLOR_BORDER = "#e0e0e0";

    private EmailHtmlTemplate() {}

    /** One "label: value" line of the details table. Both are escaped. */
    static String row(String label, String value) {
        return "<tr>"
                + "<td style=\"padding:6px 12px 6px 0;color:" + COLOR_MUTED
                + ";white-space:nowrap;vertical-align:top;\">"
                + escape(label) + "</td>"
                + "<td style=\"padding:6px 0;color:" + COLOR_TEXT + ";\">" + escape(value) + "</td>"
                + "</tr>";
    }

    /**
     * Builds a whole email.
     *
     * @param urgent shows the red alert style instead of the blue notification style
     * @param detailRowsHtml rows made with {@link #row}
     * @param flapNote an extra highlighted note, or {@code null}
     * @param callToAction a closing request in the accent colour, or {@code null}
     */
    static String render(boolean urgent, String headline, String detailRowsHtml, String flapNote, String callToAction) {
        return renderWithHtmlHeadline(urgent, escape(headline), detailRowsHtml, flapNote, callToAction);
    }

    /** Like {@link #render}, but {@code headlineHtml} is already safe HTML, made with {@link RichEmailText}. */
    static String renderWithHtmlHeadline(
            boolean urgent, String headlineHtml, String detailRowsHtml, String flapNote, String callToAction) {
        String accent = urgent ? COLOR_URGENT : COLOR_ROUTINE;
        String badge = urgent ? "⚠️ ALERT" : "WATCHTOWER NOTIFICATION";

        StringBuilder html = new StringBuilder();
        html.append("<div style=\"font-family:Arial,Helvetica,sans-serif;max-width:520px;margin:0 auto;\">");
        html.append("<div style=\"background:")
                .append(accent)
                .append(";color:#ffffff;")
                .append("padding:12px 20px;border-radius:6px 6px 0 0;font-size:13px;")
                .append("font-weight:bold;letter-spacing:0.5px;\">")
                .append(badge)
                .append("</div>");
        html.append("<div style=\"border:1px solid ")
                .append(COLOR_BORDER)
                .append(";border-top:none;")
                .append("border-radius:0 0 6px 6px;padding:20px;\">");
        html.append("<p style=\"margin:0 0 16px 0;font-size:16px;color:")
                .append(COLOR_TEXT)
                .append(";font-weight:bold;\">")
                .append(headlineHtml)
                .append("</p>");
        html.append("<table style=\"font-size:14px;border-collapse:collapse;width:100%;\">")
                .append(detailRowsHtml)
                .append("</table>");
        if (flapNote != null) {
            html.append("<p style=\"margin:16px 0 0 0;padding:10px 12px;background:#fff8e1;")
                    .append("border-left:3px solid #f9a825;font-size:13px;color:")
                    .append(COLOR_TEXT)
                    .append(";\">")
                    .append(escape(flapNote))
                    .append("</p>");
        }
        if (callToAction != null) {
            html.append("<p style=\"margin:16px 0 0 0;font-size:14px;color:")
                    .append(accent)
                    .append(";font-weight:bold;\">")
                    .append(escape(callToAction))
                    .append("</p>");
        }
        html.append("</div>");
        html.append("<p style=\"margin:12px 0 0 0;font-size:11px;color:")
                .append(COLOR_MUTED)
                .append(";\">Watchtower — automated notification, please do not reply.</p>");
        html.append("</div>");
        return html.toString();
    }

    static String escape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
