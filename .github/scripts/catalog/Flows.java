import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Flows of the catalog, keyed by {@code Source/Database/Ref}.
 */
record Flows(List<String> header, Map<String, List<String>> rows) {

    static final List<String> HEADER = List.of("Source", "Database", "Ref", "Name", "Description");

    private static final Pattern REF = Pattern.compile("(.*)\\(([^()]*)\\)");

    static Flows of(Table table) {
        Flows result = new Flows(table.header(), new LinkedHashMap<>());
        table.records().forEach(row -> result.rows().put(result.key(row), row));
        return result;
    }

    Flows filterSources(Set<String> sources) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        rows.forEach((key, row) -> {
            if (sources.contains(source(row))) result.put(key, row);
        });
        return new Flows(header, result);
    }

    String get(List<String> row, String column) {
        return row.get(header.indexOf(column));
    }

    String source(List<String> row) {
        return get(row, "Source");
    }

    String key(List<String> row) {
        return source(row) + "/" + get(row, "Database") + "/" + get(row, "Ref");
    }

    /** Same flow in another version. */
    String versionlessKey(List<String> row) {
        return source(row) + "/" + get(row, "Database") + "/" + refWithoutVersion(get(row, "Ref"));
    }

    /** Text that would be embedded by a semantic search, version excluded. */
    String contentKey(List<String> row) {
        return String.join("\u0000", source(row), get(row, "Database"), flowId(get(row, "Ref")), get(row, "Name"), get(row, "Description"));
    }

    Map<String, Integer> countBySource() {
        Map<String, Integer> result = new TreeMap<>();
        rows.values().forEach(row -> result.merge(source(row), 1, Integer::sum));
        return result;
    }

    static String refWithoutVersion(String ref) {
        Matcher m = REF.matcher(ref);
        return m.matches() ? m.group(1) : ref;
    }

    static String flowId(String ref) {
        String result = refWithoutVersion(ref);
        int colon = result.indexOf(':');
        return colon == -1 ? result : result.substring(colon + 1);
    }
}
