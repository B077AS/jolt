package io.github.b077as.jolt.internal;

import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a {@code Content-Disposition} header, for a backend whose web view does not do it itself. The header comes from the
 * server, so what is returned is only a suggestion: {@link FileNames#safe} still has to be applied to a name.
 */
public final class ContentDisposition {

    /** One {@code ; name=value} parameter, the value either quoted (with backslash escapes) or a bare token. */
    private static final Pattern PARAMETER = Pattern.compile(";\\s*([^\\s;=]+)\\s*=\\s*(?:\"((?:[^\"\\\\]|\\\\.)*)\"|([^;]*))");

    private ContentDisposition() {}

    /** Whether the answer is to be saved rather than shown. {@code header} may be null. */
    public static boolean isAttachment(String header) {
        return header != null && header.strip().toLowerCase(Locale.ROOT).startsWith("attachment");
    }

    /** The suggested file name, preferring the encoded {@code filename*} form; null if there is none. */
    public static String fileName(String header) {
        if (header == null) {
            return null;
        }
        String plain = null;
        Matcher parameter = PARAMETER.matcher(header);
        while (parameter.find()) {
            String name = parameter.group(1).toLowerCase(Locale.ROOT);
            String value = parameter.group(2) != null ? parameter.group(2).replaceAll("\\\\(.)", "$1") : parameter.group(3).strip();
            if (name.equals("filename*")) {
                String decoded = decodeExtended(value);
                if (decoded != null && !decoded.isEmpty()) {
                    return decoded;
                }
            } else if (name.equals("filename") && !value.isEmpty()) {
                plain = value;
            }
        }
        return plain;
    }

    /** {@code charset'language'percent-encoded} (RFC 5987), or null if it is not that. */
    private static String decodeExtended(String value) {
        String[] parts = value.split("'", 3);
        if (parts.length != 3) {
            return null;
        }
        try {
            // a plus stands for itself here, unlike in a form
            return URLDecoder.decode(parts[2].replace("+", "%2B"), Charset.forName(parts[0]));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
