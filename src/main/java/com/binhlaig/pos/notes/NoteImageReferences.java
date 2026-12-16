package com.binhlaig.pos.notes;

import java.util.*;
import java.util.regex.Pattern;

/** Conservative checks also cover reference-style Markdown, HTML and code-block URLs. */
public final class NoteImageReferences {
    private static final Pattern URL = Pattern.compile(
            "/api/notes/([0-9a-f-]{36})/images/([0-9a-f-]{36})", Pattern.CASE_INSENSITIVE);
    private NoteImageReferences() {}

    public static String normalized(String content) {
        String value = content.toLowerCase(Locale.ROOT);
        // Decode valid escapes independently: an unrelated literal '%' must not hide a URL.
        var percent = Pattern.compile("%([0-9a-f]{2})");
        var entity = Pattern.compile("&#(x[0-9a-f]+|[0-9]+);");
        for (int i = 0; i < 3; i++) {
            String decoded = percent.matcher(value).replaceAll(match ->
                    java.util.regex.Matcher.quoteReplacement(Character.toString(Integer.parseInt(match.group(1), 16))));
            decoded = entity.matcher(decoded).replaceAll(match -> {
                try {
                    String number = match.group(1);
                    int code = number.startsWith("x") ? Integer.parseInt(number.substring(1), 16) : Integer.parseInt(number);
                    return java.util.regex.Matcher.quoteReplacement(code > 0 && code < 128 ? Character.toString(code) : match.group());
                } catch (NumberFormatException ex) { return java.util.regex.Matcher.quoteReplacement(match.group()); }
            }).toLowerCase(Locale.ROOT);
            if (decoded.equals(value)) break;
            value = decoded;
        }
        return value;
    }

    static boolean contains(String content, UUID imageId) {
        return normalized(content).contains(imageId.toString());
    }

    static Set<UUID> localIds(UUID noteId, String content) {
        Set<UUID> result = new HashSet<>();
        var matcher = URL.matcher(normalized(content));
        while (matcher.find()) {
            if (matcher.group(1).equals(noteId.toString())) {
                try { result.add(UUID.fromString(matcher.group(2))); }
                catch (IllegalArgumentException ignored) { /* Not a route accepted by the controller. */ }
            }
        }
        return result;
    }
}
