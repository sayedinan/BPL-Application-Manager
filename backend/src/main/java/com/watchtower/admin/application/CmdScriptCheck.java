package com.watchtower.admin.application;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.regex.Pattern;

/** Basic text-only checks for cmd scripts. Findings only warn; they never refuse a save. */
final class CmdScriptCheck {

    static final int MAX_FINDINGS_SHOWN = 5;

    // The check wording; forSave turns it into the wording shown after a save.
    private static final String BASE = "cmd scripts get only basic checks.";
    private static final String SAVED_BASE = "cmd scripts get only basic checks: saved.";
    private static final Pattern SELF_PATH = Pattern.compile("(?i)%(~[a-z]*)?0");
    private static final Pattern PAUSE = Pattern.compile("(?i)(^|[&|(])\\s*@?pause(\\s|$)");

    private CmdScriptCheck() {}

    /** Findings for one script, in line order. Lines are 1-based. */
    static List<String> findings(String scriptName, String script) {
        List<String> out = new ArrayList<>();
        if (script == null) {
            return out;
        }
        String prefix = scriptName + " script line ";
        Deque<Integer> open = new ArrayDeque<>();
        // Unclosed "(" findings are only known at the end, so keep line numbers to sort them in.
        List<int[]> order = new ArrayList<>();
        List<String> messages = new ArrayList<>();

        String[] lines = script.split("\r?\n", -1);
        for (int i = 0; i < lines.length; i++) {
            int n = i + 1;
            String line = lines[i].trim();
            if (isRemark(line)) {
                continue;
            }
            boolean quoted = false;
            for (int c = 0; c < line.length(); c++) {
                char ch = line.charAt(c);
                if (ch == '^') {
                    c++;
                } else if (ch == '"') {
                    quoted = !quoted;
                } else if (!quoted && ch == '(') {
                    open.push(n);
                } else if (!quoted && ch == ')') {
                    if (open.isEmpty()) {
                        add(order, messages, n, prefix + n + ": \")\" has no matching \"(\"");
                    } else {
                        open.pop();
                    }
                }
            }
            if (SELF_PATH.matcher(line).find()) {
                add(
                        order,
                        messages,
                        n,
                        prefix + n + ": %~dp0 and %0 point to a temporary copy of the script,"
                                + " not to its usual folder");
            }
            if (PAUSE.matcher(line).find()) {
                add(
                        order,
                        messages,
                        n,
                        prefix + n
                                + ": \"pause\" is not needed: it does not wait here and only adds \"Press any key to continue\" to the output");
            }
        }
        for (int n : open) {
            add(order, messages, n, prefix + n + ": \"(\" is never closed");
        }

        Integer[] idx = new Integer[messages.size()];
        for (int k = 0; k < idx.length; k++) {
            idx[k] = k;
        }
        Arrays.sort(idx, (a, b) -> Integer.compare(order.get(a)[0], order.get(b)[0]));
        for (Integer k : idx) {
            out.add(messages.get(k));
        }
        return out;
    }

    /** The {@link #warning} text as shown after a save. */
    static String forSave(String warning) {
        return warning.startsWith(BASE) ? SAVED_BASE + warning.substring(BASE.length()) : warning;
    }

    /** Never null. */
    static String warning(String startScript, String stopScript, String logScript) {
        List<String> all = new ArrayList<>();
        all.addAll(findings("start", startScript));
        all.addAll(findings("stop", stopScript));
        all.addAll(findings("log", logScript));
        if (all.isEmpty()) {
            return BASE;
        }
        List<String> shown = all.subList(0, Math.min(MAX_FINDINGS_SHOWN, all.size()));
        StringBuilder sb =
                new StringBuilder(BASE).append(" Possible problems: ").append(String.join("; ", shown));
        if (all.size() > MAX_FINDINGS_SHOWN) {
            sb.append("; and ").append(all.size() - MAX_FINDINGS_SHOWN).append(" more");
        }
        return sb.append('.').toString();
    }

    private static void add(List<int[]> order, List<String> messages, int line, String message) {
        order.add(new int[] {line});
        messages.add(message);
    }

    // "rem" ends at a space, the end of the line, or "(" (REM( is still a remark in cmd).
    private static boolean isRemark(String trimmed) {
        String command = trimmed.startsWith("@") ? trimmed.substring(1).stripLeading() : trimmed;
        if (command.startsWith("::")) {
            return true;
        }
        if (command.length() >= 3 && command.substring(0, 3).equalsIgnoreCase("rem")) {
            return command.length() == 3 || Character.isWhitespace(command.charAt(3)) || command.charAt(3) == '(';
        }
        return false;
    }
}
