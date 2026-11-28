package org.matsim.prepare.osm;

import java.util.LinkedHashMap;
import java.util.Map;

/** Ordered {@code key=value} lines describing how a generated file was produced. */
public final class Provenance {

    private final Map<String, String> entries = new LinkedHashMap<>();

    public Provenance put(String key, Object value) {
        String v = String.valueOf(value);
        if (key.isEmpty() || key.contains("=") || key.contains("\n") || v.contains("\n")) {
            throw new IllegalArgumentException("Invalid provenance entry: key '" + key + "', value '" + v + "'");
        }
        if (entries.putIfAbsent(key, v) != null) {
            throw new IllegalArgumentException("Duplicate provenance key: " + key);
        }
        return this;
    }

    public String toText() {
        StringBuilder sb = new StringBuilder();
        entries.forEach((k, v) -> sb.append(k).append('=').append(v).append('\n'));
        return sb.toString();
    }

    /** Accepts LF and CRLF line endings (git's core.autocrlf may convert the committed file). */
    public static Map<String, String> parse(String text) {
        Map<String, String> result = new LinkedHashMap<>();
        for (String line : text.split("\\R")) {
            if (line.isBlank()) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                throw new IllegalArgumentException("Malformed provenance line: " + line);
            }
            String key = line.substring(0, eq);
            if (result.putIfAbsent(key, line.substring(eq + 1)) != null) {
                throw new IllegalArgumentException("Duplicate provenance key: " + key);
            }
        }
        return result;
    }
}
