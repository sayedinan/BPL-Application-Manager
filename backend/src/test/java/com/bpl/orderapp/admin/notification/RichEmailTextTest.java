package com.bpl.orderapp.admin.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class RichEmailTextTest {

    @Test
    void keepsAllowedFormattingAndSubstitutesPlaceholders() {
        String t = "<span style=\"color:#dc2626;\"><b>🔴 {appName} was stopped</b></span><br>by {actor}";
        assertEquals(
                "<span style=\"color:#dc2626;\"><b>🔴 APP was stopped</b></span><br>by bob",
                RichEmailText.render(t, "APP", "bob", "ADMIN", "now"));
    }

    @Test
    void escapesOtherMarkupAndPlaceholderValues() {
        String t = "<script>x</script><a href=\"u\">{appName}</a><span style=\"background:url(x)\">";
        assertEquals(
                "&lt;script&gt;x&lt;/script&gt;&lt;a href=\"u\"&gt;&lt;b&gt;</a>"
                        + "&lt;span style=\"background:url(x)\"&gt;",
                RichEmailText.render(t, "<b>", "a", "r", "t"));
    }

    @Test
    void keepsItalicUnderlineFontAndSafeLinks() {
        String t = "<i>a</i><u>b</u><font color=\"#d97706\" size=\"3\">c</font><a href=\"https://x.io/p?a=1\">d</a>";
        assertEquals(t, RichEmailText.render(t, "A", "a", "r", "t"));
    }

    @Test
    void escapesUnsafeLinksAndAttributes() {
        String t = "<a href=\"javascript:alert(1)\">x</a><a href=\"https://x\" onclick=\"y\"><font face=\"z\">";
        assertEquals(
                "&lt;a href=\"javascript:alert(1)\"&gt;x</a>&lt;a href=\"https://x\" onclick=\"y\"&gt;&lt;font face=\"z\"&gt;",
                RichEmailText.render(t, "A", "a", "r", "t"));
    }
}
