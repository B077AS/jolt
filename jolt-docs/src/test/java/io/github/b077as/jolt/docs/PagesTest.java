package io.github.b077as.jolt.docs;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The pages in {@code jolt-docs/pages}: each has its title and the like, and no link leads nowhere. */
class PagesTest {
    private static final Path PAGES = Path.of("pages");
    private static final Pattern LINK = Pattern.compile("]\\(([^)\\s]+)\\)");
    private static final Pattern CODE = Pattern.compile("(?ms)^\\s*(`{3,})[^\\n]*\\n.*?^\\s*\\1\\s*$");

    private static Map<Path, String> pages() throws IOException {
        Map<Path, String> pages = new HashMap<>();
        try (var files = Files.walk(PAGES)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".md")).toList()) {
                pages.put(file.normalize(), Files.readString(file).replace("\r\n", "\n"));
            }
        }
        assertTrue(!pages.isEmpty(), "there are no pages in " + PAGES.toAbsolutePath());
        return pages;
    }

    /** The addresses of the headings, as GitHub and the website make them. */
    private static Set<String> anchors(String page) {
        Set<String> anchors = new HashSet<>();
        for (String line : CODE.matcher(page).replaceAll("").split("\n")) {
            if (line.matches("<a id=\"[\\w-]+\"></a>")) {
                anchors.add(line.substring(7, line.indexOf('"', 7)));
            } else if (line.matches("#{2,3} .*")) {
                anchors.add(line.replaceFirst("#+ ", "").toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N} _-]", "").replace(' ', '-'));
            }
        }
        return anchors;
    }

    @Test
    void eachPageStartsWithWhatTheWebsiteNeeds() throws IOException {
        Set<String> names = new HashSet<>();
        for (var page : pages().entrySet()) {
            String name = page.getKey().getFileName().toString();
            assertTrue(name.matches("[a-z0-9-]+\\.md") && names.add(name), name);
            assertTrue(page.getValue().matches("(?s)---\ntitle: [^\n]+\ngroup: [^\n]+\nposition: \\d+\ndescription: [^\n]+\nupdated: \\d{4}-\\d\\d-\\d\\d\n---\n\n.+"), name);
        }
    }

    @Test
    void everyLinkLeadsSomewhere() throws IOException {
        Map<Path, String> pages = pages();
        List<String> wrong = new ArrayList<>();
        pages.forEach((file, text) -> LINK.matcher(CODE.matcher(text).replaceAll("").replaceAll("`[^`\n]*`", "")).results().map(m -> m.group(1))
                .filter(link -> !link.matches("https?://.*")).forEach(link -> {
                    String[] parts = link.split("#", 2);
                    Path to = parts[0].isEmpty() ? file : file.resolveSibling(parts[0]).normalize();
                    if (!pages.containsKey(to) || parts.length > 1 && !anchors(pages.get(to)).contains(parts[1])) wrong.add(file.getFileName() + ": " + link);
                }));
        assertEquals(List.of(), wrong);
    }
}
