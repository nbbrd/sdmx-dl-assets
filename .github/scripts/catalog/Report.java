import picocli.CommandLine;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;

/**
 * Merges a dump with the previous snapshot and writes {@code flows.csv.gz}, {@code sources.csv}, {@code report.md} and
 * {@code manifest.json} in the output directory, then appends the statistics of the day to {@code sources.csv} and
 * {@code runs.csv} in the history directory. Flows of the sources (or databases) that failed are kept from the previous
 * snapshot, so that a temporary outage does not remove them. The catalog is not written if it lost too many flows,
 * unless {@code --force} is given; the run is then recorded as rejected and the exit code is {@value #REJECTED}.
 */
@CommandLine.Command(name = "report", mixinStandardHelpOptions = true, description = "Merges a dump with the previous catalog")
final class Report implements Callable<Integer> {

    static final int REJECTED = 2;
    static final List<String> RUNS_HEADER = List.of("Date", "Version", "Status", "Seconds", "Sources", "Failures", "Flows",
            "Added", "Removed", "Versioned", "Modified", "NewContent", "GzipBytes");

    private static final String PUBLIC = "PUBLIC";
    private static final int FORMAT_VERSION = 1;
    private static final double MIN_FLOW_RATIO = 0.5;

    @CommandLine.Option(names = "--dump", required = true, paramLabel = "<dir>", description = "Dump directory")
    private Path dumpDir;

    @CommandLine.Option(names = "--previous", paramLabel = "<file>", description = "Previous flows.csv.gz, if any")
    private Path previousFile;

    @CommandLine.Option(names = "--out", required = true, paramLabel = "<dir>", description = "Output directory")
    private Path outDir;

    @CommandLine.Option(names = "--history", required = true, paramLabel = "<dir>", description = "History directory")
    private Path historyDir;

    @CommandLine.Option(names = "--sdmxdl-version", required = true, paramLabel = "<text>", description = "Version of sdmx-dl used by the dump")
    private String version;

    @CommandLine.Option(names = "--force", description = "Publish even if the catalog lost too many flows")
    private boolean force;

    @Override
    public Integer call() throws IOException {
        Path sourcesFile = dumpDir.resolve(Dump.SOURCES_FILE);
        Table sourcesTable = Table.read(sourcesFile);
        Set<String> publicSources = new HashSet<>();
        sourcesTable.records().stream()
                .filter(row -> sourcesTable.get(row, "Confidentiality").equals(PUBLIC))
                .forEach(row -> publicSources.add(sourcesTable.get(row, "Name")));

        Flows current = Flows.of(Table.read(dumpDir.resolve(Dump.FLOWS_FILE))).filterSources(publicSources);
        Table failuresTable = Table.read(dumpDir.resolve(Dump.FAILURES_FILE));
        List<Failure> failures = failuresTable.records().stream()
                .map(row -> Failure.of(failuresTable, row))
                .filter(failure -> publicSources.contains(failure.source()))
                .toList();
        Map<String, String> timings = readTimings(dumpDir.resolve(Dump.TIMINGS_FILE), publicSources);
        Path durationFile = dumpDir.resolve(Dump.DURATION_FILE);
        String duration = Files.exists(durationFile) ? Files.readString(durationFile).trim() : "";
        Flows previous = previousFile != null && Files.exists(previousFile) ? Flows.of(Table.read(previousFile)).filterSources(publicSources) : null;
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        String date = now.toString().substring(0, 10);

        Map<String, List<String>> kept = keepFailedRows(current, previous, failures);
        Map<String, List<String>> merged = new LinkedHashMap<>(current.rows());
        merged.putAll(kept);
        Flows output = new Flows(current.header(), merged);
        List<Stats> stats = Stats.compute(output, previous, failures, kept, timings);
        Files.createDirectories(historyDir);

        int previousSize = previous != null ? previous.rows().size() : 0;
        boolean shrunk = output.rows().isEmpty() || output.rows().size() < previousSize * MIN_FLOW_RATIO;
        if (shrunk && !force) {
            appendRun(date, "rejected", duration, output, failures, stats, "");
            System.err.printf("Catalog shrank from %d to %d flows; use --force to publish it anyway%n", previousSize, output.rows().size());
            failures.forEach(failure -> System.err.println(failure.source() + ": " + failure.message()));
            return REJECTED;
        }

        Files.createDirectories(outDir);
        Files.copy(sourcesFile, outDir.resolve(Dump.SOURCES_FILE), StandardCopyOption.REPLACE_EXISTING);
        Path gzip = outDir.resolve("flows.csv.gz");
        Table.write(gzip, Table.RFC4180, output.header(), output.rows().values());
        Files.writeString(outDir.resolve("report.md"), Markdown.report(output, previous, failures, stats, version, now, duration), StandardCharsets.UTF_8);
        Files.writeString(outDir.resolve("manifest.json"), manifest(output, failures, now), StandardCharsets.UTF_8);

        appendHistory(historyDir.resolve("sources.csv"), Stats.HEADER, date, stats.stream().map(s -> s.toRecord(date)).toList());
        appendRun(date, shrunk ? "forced" : "published", duration, output, failures, stats, String.valueOf(Files.size(gzip)));
        return 0;
    }

    private static Map<String, List<String>> keepFailedRows(Flows current, Flows previous, List<Failure> failures) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        if (previous == null) return result;
        if (!previous.header().equals(current.header())) {
            System.err.println("Previous catalog has a different header; failed sources are not kept");
            return result;
        }
        previous.rows().forEach((key, row) -> {
            if (!current.rows().containsKey(key) && failures.stream().anyMatch(failure -> failure.matches(previous, row))) {
                result.put(key, row);
            }
        });
        return result;
    }

    private void appendRun(String date, String status, String duration, Flows output, List<Failure> failures, List<Stats> stats, String gzipBytes) throws IOException {
        appendHistory(historyDir.resolve("runs.csv"), RUNS_HEADER, date, List.of(List.of(date, version, status, duration,
                String.valueOf(output.countBySource().size()), String.valueOf(failures.size()), String.valueOf(output.rows().size()),
                String.valueOf(Stats.sum(stats, s -> s.added)), String.valueOf(Stats.sum(stats, s -> s.removed)),
                String.valueOf(Stats.sum(stats, s -> s.versioned)), String.valueOf(Stats.sum(stats, s -> s.modified)),
                String.valueOf(Stats.sum(stats, s -> s.newContent)), gzipBytes)));
    }

    // replaces the rows of the same date, so that a rerun does not duplicate them
    private static void appendHistory(Path file, List<String> header, String date, List<List<String>> rows) throws IOException {
        List<List<String>> records = new ArrayList<>();
        if (Files.exists(file)) {
            Table old = Table.read(file);
            if (!old.header().equals(header)) {
                Files.move(file, file.resolveSibling(file.getFileName() + "." + date + ".old"));
            } else {
                old.records().stream().filter(row -> !row.get(0).equals(date)).forEach(records::add);
            }
        }
        records.addAll(rows);
        Table.write(file, Table.GIT, header, records);
    }

    private static Map<String, String> readTimings(Path file, Set<String> publicSources) throws IOException {
        Map<String, String> result = new HashMap<>();
        if (!Files.exists(file)) return result;
        Table table = Table.read(file);
        table.records().stream()
                .filter(row -> publicSources.contains(table.get(row, "Source")))
                .forEach(row -> result.put(table.get(row, "Source"), table.get(row, "Seconds")));
        return result;
    }

    private String manifest(Flows output, List<Failure> failures, Instant now) throws IOException {
        StringBuilder assets = new StringBuilder();
        for (String name : List.of("flows.csv.gz", Dump.SOURCES_FILE)) {
            Path file = outDir.resolve(name);
            if (!Files.exists(file)) continue;
            if (!assets.isEmpty()) assets.append(",\n");
            assets.append("    ").append(json(name)).append(": { \"size\": ").append(Files.size(file))
                    .append(", \"sha256\": ").append(json(sha256(file))).append(" }");
        }
        return "{\n"
                + "  \"formatVersion\": " + FORMAT_VERSION + ",\n"
                + "  \"date\": " + json(now.toString()) + ",\n"
                + "  \"sdmxdl\": " + json(version) + ",\n"
                + "  \"languages\": [\"en\"],\n"
                + "  \"flows\": " + output.rows().size() + ",\n"
                + "  \"sources\": " + output.countBySource().size() + ",\n"
                + "  \"failures\": " + failures.size() + ",\n"
                + "  \"assets\": {\n" + assets + "\n  }\n"
                + "}\n";
    }

    private static String json(String text) {
        StringBuilder result = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            switch (c) {
                case '"' -> result.append("\\\"");
                case '\\' -> result.append("\\\\");
                case '\n' -> result.append("\\n");
                case '\r' -> result.append("\\r");
                case '\t' -> result.append("\\t");
                default -> {
                    if (c < 0x20) result.append(String.format("\\u%04x", (int) c));
                    else result.append(c);
                }
            }
        }
        return result.append('"').toString();
    }

    private static String sha256(Path file) throws IOException {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IOException(ex);
        }
    }
}
