import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Statistics of a source between the previous and the current catalog.
 */
final class Stats {

    static final List<String> HEADER = List.of("Date", "Source", "Status", "Error", "Seconds", "Flows", "Added", "Removed",
            "Versioned", "Modified", "NameChanged", "DescriptionChanged", "NewContent", "NoDescription", "NameIsId",
            "DuplicateNames", "NonEnglishNames");

    private static final Pattern WORD = Pattern.compile("\\p{L}+");
    private static final Pattern NON_LATIN = Pattern.compile("[\\p{L}&&[^\\p{IsLatin}]]");
    private static final Set<String> ENGLISH_WORDS = Set.of("the", "of", "and", "by", "for", "in", "on", "to", "with", "from", "at", "per");
    private static final Set<String> FOREIGN_WORDS = Set.of(
            "de", "des", "du", "la", "le", "les", "et", "par", "selon", "der", "die", "das", "und", "von", "nach", "im", "zur", "zum",
            "van", "het", "een", "voor", "naar", "del", "los", "las", "y", "por", "según", "e", "di", "della", "dei", "och", "av", "og", "til", "za", "dla");

    final String source;
    String status = "ok";
    String error = "";
    String seconds = "";
    int flows, added, removed, versioned, modified, nameChanged, descriptionChanged, newContent;
    int noDescription, nameIsId, duplicateNames, nonEnglishNames;

    private Stats(String source) {
        this.source = source;
    }

    List<String> toRecord(String date) {
        return List.of(date, source, status, error, seconds,
                String.valueOf(flows), String.valueOf(added), String.valueOf(removed), String.valueOf(versioned),
                String.valueOf(modified), String.valueOf(nameChanged), String.valueOf(descriptionChanged), String.valueOf(newContent),
                String.valueOf(noDescription), String.valueOf(nameIsId), String.valueOf(duplicateNames), String.valueOf(nonEnglishNames));
    }

    static int sum(List<Stats> stats, ToIntFunction<Stats> field) {
        return stats.stream().mapToInt(field).sum();
    }

    static List<Stats> compute(Flows output, Flows previous, List<Failure> failures, Map<String, List<String>> kept, Map<String, String> timings) {
        Map<String, Stats> result = new TreeMap<>();
        Function<String, Stats> of = source -> result.computeIfAbsent(source, Stats::new);

        Map<String, Map<String, Integer>> namesBySource = new HashMap<>();
        for (List<String> row : output.rows().values()) {
            Stats s = of.apply(output.source(row));
            s.flows++;
            String name = output.get(row, "Name");
            if (output.get(row, "Description").isBlank()) s.noDescription++;
            if (name.equalsIgnoreCase(Flows.flowId(output.get(row, "Ref")))) s.nameIsId++;
            if (isNonEnglish(name)) s.nonEnglishNames++;
            namesBySource.computeIfAbsent(s.source, k -> new HashMap<>()).merge(name.toLowerCase(Locale.ROOT), 1, Integer::sum);
        }
        namesBySource.forEach((source, names) -> of.apply(source).duplicateNames = names.values().stream().filter(n -> n > 1).mapToInt(Integer::intValue).sum());

        if (previous != null) {
            compareWithPrevious(output, previous, of);
        } else {
            result.values().forEach(s -> s.newContent = s.flows);
        }

        failures.forEach(failure -> of.apply(failure.source()));
        timings.keySet().forEach(of::apply);
        Set<String> keptSources = new TreeSet<>();
        kept.values().forEach(row -> keptSources.add(output.source(row)));
        for (Stats s : result.values()) {
            s.seconds = timings.getOrDefault(s.source, "");
            List<Failure> sourceFailures = failures.stream().filter(failure -> failure.source().equals(s.source)).toList();
            if (!sourceFailures.isEmpty()) {
                s.status = keptSources.contains(s.source) ? "kept" : s.flows > 0 ? "partial" : "failed";
                s.error = String.join(" ", new TreeSet<>(sourceFailures.stream().map(Failure::error).toList()));
            } else if (s.flows == 0) {
                s.status = "empty";
            }
        }
        return new ArrayList<>(result.values());
    }

    private static void compareWithPrevious(Flows output, Flows previous, Function<String, Stats> of) {
        boolean sameHeader = output.header().equals(previous.header());
        Map<String, Integer> addedByBase = new HashMap<>();
        Map<String, Integer> removedByBase = new HashMap<>();
        output.rows().forEach((key, row) -> {
            List<String> old = previous.rows().get(key);
            if (old == null) {
                addedByBase.merge(output.versionlessKey(row), 1, Integer::sum);
            } else if (sameHeader && !Objects.equals(old, row)) {
                Stats s = of.apply(output.source(row));
                s.modified++;
                if (!output.get(row, "Name").equals(previous.get(old, "Name"))) s.nameChanged++;
                if (!output.get(row, "Description").equals(previous.get(old, "Description"))) s.descriptionChanged++;
            }
        });
        previous.rows().forEach((key, row) -> {
            of.apply(previous.source(row));
            if (!output.rows().containsKey(key)) removedByBase.merge(previous.versionlessKey(row), 1, Integer::sum);
        });
        Set<String> bases = new HashSet<>(addedByBase.keySet());
        bases.addAll(removedByBase.keySet());
        for (String base : bases) {
            int added = addedByBase.getOrDefault(base, 0);
            int removed = removedByBase.getOrDefault(base, 0);
            int versioned = Math.min(added, removed);
            Stats s = of.apply(base.substring(0, base.indexOf('/')));
            s.versioned += versioned;
            s.added += added - versioned;
            s.removed += removed - versioned;
        }
        Set<String> previousContent = new HashSet<>();
        previous.rows().values().forEach(row -> previousContent.add(previous.contentKey(row)));
        output.rows().values().forEach(row -> {
            if (!previousContent.contains(output.contentKey(row))) of.apply(output.source(row)).newContent++;
        });
    }

    static boolean isNonEnglish(String name) {
        if (NON_LATIN.matcher(name).find()) return true;
        int english = 0;
        int foreign = 0;
        Matcher m = WORD.matcher(name.toLowerCase(Locale.ROOT));
        while (m.find()) {
            if (ENGLISH_WORDS.contains(m.group())) english++;
            else if (FOREIGN_WORDS.contains(m.group())) foreign++;
        }
        return foreign > english;
    }
}
