import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Human-readable report of a catalog, used as release notes and job summary.
 */
final class Markdown {

    private static final int MAX_LISTED_FLOWS = 50;

    private Markdown() {
    }

    static String report(Flows output, Flows previous, List<Failure> failures, List<Stats> stats, String version, Instant now, String duration) {
        StringBuilder md = new StringBuilder();
        md.append("Flows of all the public sources bundled in [sdmx-dl](https://github.com/nbbrd/sdmx-dl), refreshed daily.\n\n");
        md.append("| | |\n|---|---|\n");
        md.append("| Date | ").append(now).append(" |\n");
        md.append("| sdmx-dl | ").append(cell(version)).append(" |\n");
        md.append("| Duration | ").append(duration.isEmpty() ? "?" : duration + " s").append(" |\n");
        md.append("| Flows | ").append(output.rows().size()).append(previous != null ? " " + delta(output.rows().size() - previous.rows().size()) : "").append(" |\n");
        md.append("| Sources | ").append(output.countBySource().size()).append(" |\n");
        md.append("| Failures | ").append(failures.size()).append(" |\n");
        md.append("| New content (to embed) | ").append(Stats.sum(stats, s -> s.newContent)).append(" |\n\n");

        md.append("## Sources\n\n| Source | Flows | Seconds | Added | Removed | Versioned | Modified | New content | Status |\n|---|---:|---:|---:|---:|---:|---:|---:|---|\n");
        for (Stats s : stats) {
            md.append("| ").append(cell(s.source)).append(" | ").append(s.flows).append(" | ").append(s.seconds)
                    .append(" | ").append(s.added).append(" | ").append(s.removed).append(" | ").append(s.versioned)
                    .append(" | ").append(s.modified).append(" | ").append(s.newContent)
                    .append(" | ").append(statusLabel(s.status)).append(s.error.isEmpty() ? "" : " (" + s.error + ")").append(" |\n");
        }

        md.append("\n## Quality\n\n| Source | No description | Name is id | Duplicate names | Non-English names |\n|---|---:|---:|---:|---:|\n");
        for (Stats s : stats) {
            if (s.noDescription + s.nameIsId + s.duplicateNames + s.nonEnglishNames == 0) continue;
            md.append("| ").append(cell(s.source)).append(" | ").append(s.noDescription).append(" | ").append(s.nameIsId)
                    .append(" | ").append(s.duplicateNames).append(" | ").append(s.nonEnglishNames).append(" |\n");
        }

        if (previous != null) {
            appendFlows(md, "Added or versioned flows", output.rows().entrySet().stream().filter(entry -> !previous.rows().containsKey(entry.getKey())).map(Map.Entry::getValue).toList(), output);
            appendFlows(md, "Removed or versioned flows", previous.rows().entrySet().stream().filter(entry -> !output.rows().containsKey(entry.getKey())).map(Map.Entry::getValue).toList(), previous);
        }

        if (!failures.isEmpty()) {
            md.append("\n## Failures\n\n");
            failures.forEach(failure -> md.append("- `").append(failure.source()).append(failure.database().isEmpty() ? "" : "/" + failure.database())
                    .append("` (").append(failure.error()).append("): ").append(cell(failure.message())).append('\n'));
        }
        return md.toString();
    }

    private static String statusLabel(String status) {
        return switch (status) {
            case "ok" -> "✅ ok";
            case "empty" -> "⚪ empty or removed";
            case "kept" -> "⚠️ failed, flows kept from previous snapshot";
            case "partial" -> "⚠️ partially failed";
            default -> "❌ failed";
        };
    }

    private static void appendFlows(StringBuilder md, String title, List<List<String>> rows, Flows flows) {
        if (rows.isEmpty()) return;
        md.append("\n## ").append(title).append("\n\n");
        rows.stream().limit(MAX_LISTED_FLOWS).forEach(row -> md.append("- `").append(flows.key(row)).append("` ").append(cell(truncate(flows.get(row, "Name"), 100))).append('\n'));
        if (rows.size() > MAX_LISTED_FLOWS) md.append("- … and ").append(rows.size() - MAX_LISTED_FLOWS).append(" more\n");
    }

    private static String delta(int diff) {
        return diff == 0 ? "(=)" : String.format("(%+d)", diff);
    }

    private static String truncate(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }

    private static String cell(String text) {
        return text.replace("|", "\\|").replace("\r", " ").replace("\n", " ");
    }
}
