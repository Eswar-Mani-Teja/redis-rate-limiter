package com.portfolio.ratelimiter.codetour;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * The dashboard's "Code tour": short excerpts of the real source, each with a plain-English explanation of what it does.
 * {@code code-tour.json} names each excerpt by an anchor line instead of line numbers, and the code is cut
 * from the actual file at startup. So the tour can't drift from the code: if an anchor disappears,
 * startup and {@code CodeTourTest} fail.
 */
@Component
public class CodeTour {

    /** One stop as written in code-tour.json. */
    record StopSpec(String id, String group, Integer step, String title, String explanation,
                    List<SegmentSpec> segments, List<String> points) {
    }

    /**
     * @param component the class or script this excerpt comes from
     * @param partOf    which box or arrow of the System design diagram it implements
     * @param runsIn    where the code executes: app (the JVM), redis (inside Redis), browser, or test
     * @param when      how often it runs, e.g. "every request"
     */
    record SegmentSpec(String file, String component, String partOf, String runsIn, String when,
                       String anchor, int lines, List<Integer> highlight) {
    }

    static final java.util.Set<String> PLACES = java.util.Set.of("app", "redis", "browser", "test");

    /** What the dashboard receives: real code with real line numbers. */
    public record Stop(String id, String group, Integer step, String title, String explanation,
                       List<Excerpt> excerpts, List<String> points) {
    }

    /** @param firstLine 1-based line number of {@code code.get(0)} in {@code file} */
    public record Excerpt(String file, String component, String partOf, String runsIn, String when,
                          String language, int firstLine, List<String> code, List<Integer> highlight) {
    }

    private final List<Stop> stops;

    public CodeTour(ObjectMapper json) throws IOException {
        StopSpec[] specs;
        try (InputStream in = new ClassPathResource("code-tour.json").getInputStream()) {
            specs = json.readValue(in, StopSpec[].class);
        }
        List<Stop> out = new ArrayList<>();
        for (StopSpec s : specs) {
            List<Excerpt> excerpts = new ArrayList<>();
            for (SegmentSpec seg : s.segments()) {
                excerpts.add(cut(seg));
            }
            out.add(new Stop(s.id(), s.group(), s.step(), s.title(), s.explanation(), List.copyOf(excerpts), s.points()));
        }
        this.stops = List.copyOf(out);
    }

    public List<Stop> stops() {
        return stops;
    }

    private static Excerpt cut(SegmentSpec seg) throws IOException {
        List<String> lines = read(seg.file());
        int at = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains(seg.anchor())) {
                if (at >= 0) {
                    throw new IllegalStateException("Code tour anchor is ambiguous in " + seg.file() + ": " + seg.anchor());
                }
                at = i;
            }
        }
        if (at < 0) {
            throw new IllegalStateException("Code tour anchor not found in " + seg.file() + ": " + seg.anchor());
        }
        int end = Math.min(lines.size(), at + seg.lines());
        List<String> code = stripCommonIndent(lines.subList(at, end));
        List<Integer> highlight = seg.highlight() == null ? List.of() : List.copyOf(seg.highlight());
        if (end - at < seg.lines() || highlight.stream().anyMatch(h -> h < 0 || h >= code.size())) {
            throw new IllegalStateException("Code tour excerpt runs past the end of " + seg.file() + ": " + seg.anchor());
        }
        if (seg.component() == null || seg.partOf() == null || seg.when() == null || !PLACES.contains(seg.runsIn())) {
            throw new IllegalStateException("Code tour excerpt needs component, partOf, when and runsIn "
                    + PLACES + ": " + seg.file() + " / " + seg.anchor());
        }
        return new Excerpt(seg.file(), seg.component(), seg.partOf(), seg.runsIn(), seg.when(),
                language(seg.file()), at + 1, code, highlight);
    }

    /** Source paths map to the classpath: resources as they are, Java sources under {@code code/} (see pom.xml). */
    private static List<String> read(String file) throws IOException {
        String path = file.startsWith("src/main/resources/") ? file.substring("src/main/resources/".length())
                : "code/" + file;
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r", "").lines().toList();
        }
    }

    private static List<String> stripCommonIndent(List<String> lines) {
        int indent = lines.stream().filter(l -> !l.isBlank())
                .mapToInt(l -> l.length() - l.stripLeading().length()).min().orElse(0);
        return lines.stream().map(l -> l.isBlank() ? "" : l.substring(indent)).toList();
    }

    private static String language(String file) {
        if (file.endsWith(".lua")) return "lua";
        if (file.endsWith(".js")) return "js";
        return "java";
    }
}
