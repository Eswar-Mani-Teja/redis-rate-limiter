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
 * The dashboard's "Code tour": short excerpts of the real source, each with a plain-English explanation.
 * {@code code-tour.json} names each excerpt by an anchor line instead of line numbers, and the code is cut
 * from the actual file at startup. So the tour can't drift from the code: if an anchor disappears,
 * startup and {@code CodeTourTest} fail.
 */
@Component
public class CodeTour {

    /** One stop as written in code-tour.json. */
    record StopSpec(String id, String group, Integer step, String title, String sayIt,
                    List<SegmentSpec> segments, List<String> points) {
    }

    record SegmentSpec(String file, String anchor, int lines, List<Integer> highlight) {
    }

    /** What the dashboard receives: real code with real line numbers. */
    public record Stop(String id, String group, Integer step, String title, String sayIt,
                       List<Excerpt> excerpts, List<String> points) {
    }

    /** @param firstLine 1-based line number of {@code code.get(0)} in {@code file} */
    public record Excerpt(String file, String language, int firstLine, List<String> code, List<Integer> highlight) {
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
            out.add(new Stop(s.id(), s.group(), s.step(), s.title(), s.sayIt(), List.copyOf(excerpts), s.points()));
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
        return new Excerpt(seg.file(), language(seg.file()), at + 1, code, highlight);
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
