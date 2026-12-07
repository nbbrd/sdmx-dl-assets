import picocli.CommandLine;
import sdmxdl.Confidentiality;
import sdmxdl.DatabaseRef;
import sdmxdl.FlowRef;
import sdmxdl.HasSearch;
import sdmxdl.Languages;
import sdmxdl.web.FlowEntry;
import sdmxdl.web.SdmxWebManager;
import sdmxdl.web.SourceFailure;
import sdmxdl.web.WebFlowsRequest;
import sdmxdl.web.WebFlowsResult;
import sdmxdl.web.WebSource;
import sdmxdl.web.WebSourcesRequest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Loads the flows of every PUBLIC source with the sdmx-dl API and writes, in the dump directory, the public sources
 * ({@code sources.csv}), their flows ({@code raw.csv}), the failures ({@code failures.csv}), the time spent per source
 * ({@code timings.csv}) and the total time ({@code duration.txt}). Other sources are never queried nor published.
 */
@CommandLine.Command(name = "dump", mixinStandardHelpOptions = true, description = "Loads the flows of every PUBLIC source")
final class Dump implements Callable<Integer> {

    static final String SOURCES_FILE = "sources.csv";
    static final String FLOWS_FILE = "raw.csv";
    static final String FAILURES_FILE = "failures.csv";
    static final String TIMINGS_FILE = "timings.csv";
    static final String DURATION_FILE = "duration.txt";

    static final List<String> SOURCES_HEADER = List.of("Name", "Description", "Aliases", "Driver", "Confidentiality", "Endpoint",
            "Properties", "Website", "Monitor", "MonitorWebsite", "Languages");
    static final List<String> TIMINGS_HEADER = List.of("Source", "Seconds", "Flows");

    private static final Languages ENGLISH = Languages.parse("en");

    @CommandLine.Option(names = "--out", required = true, paramLabel = "<dir>", description = "Dump directory")
    private Path dumpDir;

    @CommandLine.Option(names = "--parallelism", defaultValue = "4", description = "Number of sources loaded at once (default: ${DEFAULT-VALUE})")
    private int parallelism;

    @CommandLine.Option(names = "--timeout", defaultValue = "PT10M", description = "Maximum time to load a source (default: ${DEFAULT-VALUE})")
    private Duration timeout;

    private record SourceDump(WebSource source, double seconds, List<FlowEntry> entries, List<SourceFailure> failures) {
    }

    @Override
    public Integer call() throws Exception {
        quietLogging();
        Files.createDirectories(dumpDir);
        SdmxWebManager manager = SdmxWebManager.ofServiceLoader();

        List<WebSource> sources = manager.listSources(WebSourcesRequest.builder()
                        .confidentialityThreshold(Confidentiality.PUBLIC)
                        .maxResults(HasSearch.NO_LIMIT)
                        .build())
                .getItems();
        Table.write(dumpDir.resolve(SOURCES_FILE), Table.RFC4180, SOURCES_HEADER, sources.stream().map(Dump::toRecord).toList());

        long start = System.nanoTime();
        ExecutorService executor = Executors.newFixedThreadPool(parallelism, Dump::newDaemonThread);
        List<Future<SourceDump>> futures = sources.stream().map(source -> executor.submit(() -> dump(manager, source))).toList();
        executor.shutdown();

        List<List<String>> flows = new ArrayList<>();
        List<List<String>> failures = new ArrayList<>();
        List<List<String>> timings = new ArrayList<>();
        for (Future<SourceDump> future : futures) {
            SourceDump dump = future.get();
            dump.entries().forEach(entry -> flows.add(toRecord(entry)));
            dump.failures().stream().map(Failure::of).forEach(failure -> {
                failures.add(failure.toRecord());
                System.err.printf("Failed to load '%s'%s: %s%n", failure.source(), failure.database().isEmpty() ? "" : " (database '" + failure.database() + "')", failure.message());
            });
            timings.add(List.of(dump.source().getId(), seconds(dump.seconds()), String.valueOf(dump.entries().size())));
        }

        Table.write(dumpDir.resolve(FLOWS_FILE), Table.RFC4180, Flows.HEADER, flows);
        Table.write(dumpDir.resolve(FAILURES_FILE), Table.RFC4180, Failure.HEADER, failures);
        Table.write(dumpDir.resolve(TIMINGS_FILE), Table.RFC4180, TIMINGS_HEADER, timings);
        Files.writeString(dumpDir.resolve(DURATION_FILE), seconds((System.nanoTime() - start) / 1e9) + "\n", StandardCharsets.UTF_8);
        System.err.printf("Dumped %d flows of %d sources with %d failures%n", flows.size(), sources.size(), failures.size());
        return 0;
    }

    private SourceDump dump(SdmxWebManager manager, WebSource source) {
        long start = System.nanoTime();
        List<FlowEntry> entries = List.of();
        List<SourceFailure> failures;
        try {
            WebFlowsResult result = manager.searchFlows(WebFlowsRequest.builder()
                    .source(source.getId())
                    .confidentialityThreshold(Confidentiality.PUBLIC)
                    .languages(ENGLISH)
                    .maxResults(HasSearch.NO_LIMIT)
                    .plainText(true)
                    .timeout(timeout)
                    .build());
            entries = result.getItems().stream().filter(entry -> entry.getSource().getId().equals(source.getId())).toList();
            failures = result.getFailures();
        } catch (IOException | RuntimeException ex) {
            failures = List.of(new SourceFailure(source.getId(), DatabaseRef.NO_DATABASE, ex));
        }
        return new SourceDump(source, (System.nanoTime() - start) / 1e9, entries, failures);
    }

    // same columns and formats as "sdmx-dl list sources"
    private static List<String> toRecord(WebSource source) {
        return List.of(
                source.getId(),
                Objects.toString(source.getName(ENGLISH), ""),
                Table.formatList(source.getAliases()),
                source.getDriver(),
                source.getConfidentiality().name(),
                Objects.toString(source.getEndpoint(), ""),
                Table.formatMap(source.getProperties()),
                Objects.toString(source.getWebsite(), ""),
                Objects.toString(source.getMonitor(), ""),
                Objects.toString(source.getMonitorWebsite(), ""),
                Table.formatList(source.getNames().keySet()));
    }

    // same columns and formats as "sdmx-dl search flows"
    private static List<String> toRecord(FlowEntry entry) {
        FlowRef ref = entry.getFlow().getRef();
        return List.of(
                entry.getSource().getId(),
                entry.getDatabase().getId(),
                ref.getAgency() + ":" + ref.getId() + "(" + ref.getVersion() + ")",
                entry.getFlow().getName(),
                Objects.toString(entry.getFlow().getDescription(), ""));
    }

    private static String seconds(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private static Thread newDaemonThread(Runnable task) {
        Thread result = new Thread(task);
        result.setDaemon(true);
        return result;
    }

    private static void quietLogging() {
        Logger root = Logger.getLogger("");
        root.setLevel(Level.WARNING);
        for (Handler handler : root.getHandlers()) handler.setLevel(Level.WARNING);
    }
}
