package io.github.b077as.jolt.internal;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Edits one directive of a Content-Security-Policy, keeping what the policy meant for everything else.
 *
 * <p>A fetch directive that a policy does not name falls back to another one ({@code img-src} to {@code default-src}), so
 * editing it starts from the sources it would have had. A directive that nothing restricts stays that way: adding a source
 * to it would take away every other one.
 */
public final class Csp {

    private static final String NONE = "'none'";
    /** The source in Jolt's default policy that lets a page connect to its channels, whose port is not known when it is written. */
    private static final String ANY_LOCAL_PORT = "ws://127.0.0.1:*";
    private static final Pattern DIRECTIVE = Pattern.compile("[A-Za-z][A-Za-z-]*");
    /** What a source may not hold: it would end the source, the directive or the policy. */
    private static final Pattern BAD_SOURCE = Pattern.compile("[^\\x21-\\x7E]|[;,]");

    /** Where a directive that is not named takes its sources from, nearest first (CSP Level 3). */
    private static final Map<String, List<String>> FALLBACKS = Map.ofEntries(
            Map.entry("script-src-elem", List.of("script-src", "default-src")),
            Map.entry("script-src-attr", List.of("script-src", "default-src")),
            Map.entry("style-src-elem", List.of("style-src", "default-src")),
            Map.entry("style-src-attr", List.of("style-src", "default-src")),
            Map.entry("worker-src", List.of("child-src", "script-src", "default-src")),
            Map.entry("frame-src", List.of("child-src", "default-src")),
            Map.entry("child-src", List.of("default-src")),
            Map.entry("connect-src", List.of("default-src")),
            Map.entry("font-src", List.of("default-src")),
            Map.entry("img-src", List.of("default-src")),
            Map.entry("manifest-src", List.of("default-src")),
            Map.entry("media-src", List.of("default-src")),
            Map.entry("object-src", List.of("default-src")),
            Map.entry("script-src", List.of("default-src")),
            Map.entry("style-src", List.of("default-src")));

    private Csp() {
    }

    /** {@code policy} with {@code sources} also allowed by {@code directive}; {@code null} stays {@code null}. */
    public static String with(String policy, String directive, String... sources) {
        String name = checkDirective(directive);
        List<String> added = checkSources(sources);
        if (policy == null) {
            return null;
        }
        Map<String, List<String>> directives = parse(policy);
        List<String> current = effective(directives, name);
        if (current == null) {
            return policy; // nothing restricts it, so the sources are allowed already
        }
        List<String> result = new ArrayList<>(current);
        result.remove(NONE);
        boolean changed = false;
        for (String source : added) {
            if (!result.contains(source)) {
                result.add(source);
                changed = true;
            }
        }
        if (!changed) {
            return policy;
        }
        directives.put(name, result);
        return write(directives);
    }

    /** {@code policy} with {@code sources} no longer allowed by {@code directive}; {@code null} stays {@code null}. */
    public static String without(String policy, String directive, String... sources) {
        String name = checkDirective(directive);
        List<String> removed = checkSources(sources);
        if (policy == null) {
            return null;
        }
        Map<String, List<String>> directives = parse(policy);
        List<String> current = effective(directives, name);
        if (current == null) {
            return policy;
        }
        List<String> result = new ArrayList<>(current);
        if (!result.removeAll(removed)) {
            return policy;
        }
        if (result.isEmpty()) {
            result.add(NONE);
        }
        directives.put(name, result);
        return write(directives);
    }

    /**
     * {@code policy} with the source for every port of this machine narrowed to {@code port}, the one a window's channels are
     * on. {@code null} stays {@code null}, and a policy without that source stays as it is.
     */
    public static String narrowedTo(String policy, int port) {
        if (policy == null || !policy.contains(ANY_LOCAL_PORT)) {
            return policy;
        }
        Map<String, List<String>> directives = parse(policy);
        boolean changed = false;
        for (List<String> sources : directives.values()) {
            for (int i = 0; i < sources.size(); i++) {
                if (sources.get(i).equals(ANY_LOCAL_PORT)) {
                    sources.set(i, "ws://127.0.0.1:" + port);
                    changed = true;
                }
            }
        }
        return changed ? write(directives) : policy;
    }

    /** Whether a page under {@code policy} may connect to a {@link io.github.b077as.jolt.BinaryChannel}. */
    public static boolean allowsChannel(String policy) {
        if (policy == null) {
            return true;
        }
        List<String> sources = effective(parse(policy), "connect-src");
        return sources == null || sources.stream().map(s -> s.toLowerCase(Locale.ROOT))
                .anyMatch(s -> s.equals("*") || s.equals("ws:") || s.startsWith("ws://127.0.0.1") || s.startsWith("ws://*"));
    }

    private static List<String> effective(Map<String, List<String>> directives, String name) {
        List<String> own = directives.get(name);
        if (own != null) {
            return own;
        }
        for (String fallback : FALLBACKS.getOrDefault(name, List.of())) {
            List<String> inherited = directives.get(fallback);
            if (inherited != null) {
                return inherited;
            }
        }
        return null;
    }

    /** The directives in order, names in lower case. As in a browser, a directive named twice counts the first time only. */
    private static Map<String, List<String>> parse(String policy) {
        Map<String, List<String>> directives = new LinkedHashMap<>();
        for (String part : policy.split(";")) {
            String[] words = part.strip().split("\\s+");
            if (!words[0].isEmpty()) {
                directives.putIfAbsent(words[0].toLowerCase(Locale.ROOT), new ArrayList<>(List.of(words).subList(1, words.length)));
            }
        }
        return directives;
    }

    private static String write(Map<String, List<String>> directives) {
        StringBuilder out = new StringBuilder();
        directives.forEach((name, sources) -> {
            out.append(out.isEmpty() ? "" : "; ").append(name);
            sources.forEach(source -> out.append(' ').append(source));
        });
        return out.toString();
    }

    private static String checkDirective(String directive) {
        if (directive == null || !DIRECTIVE.matcher(directive).matches()) {
            throw new IllegalArgumentException("not a Content-Security-Policy directive: " + directive);
        }
        return directive.toLowerCase(Locale.ROOT);
    }

    private static List<String> checkSources(String[] sources) {
        if (sources == null || sources.length == 0) {
            throw new IllegalArgumentException("name at least one source");
        }
        for (String source : sources) {
            if (source == null || source.isEmpty() || BAD_SOURCE.matcher(source).find()) {
                throw new IllegalArgumentException("not a Content-Security-Policy source (one word of printable ASCII, without ';' or ','): "
                        + source);
            }
        }
        return List.of(sources);
    }
}
