///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 21+
//REPOS mavencentral,central-snapshots=https://central.sonatype.com/repository/maven-snapshots/
//DEPS info.picocli:picocli:4.7.7
//DEPS com.github.nbbrd.picocsv:picocsv:2.6.1
//DEPS com.github.nbbrd.sdmx-dl:sdmx-dl-standalone:${sdmxdl.version:3.2.1-SNAPSHOT}
//SOURCES Dump.java Report.java Table.java Flows.java Failure.java Stats.java Markdown.java

import picocli.CommandLine;

/**
 * Builds the flow catalog of the public sdmx-dl sources.
 * <p>
 * {@code jbang -Dsdmxdl.version=<version> Catalog.java dump --out <dumpDir>} loads the flows of every PUBLIC source with
 * the sdmx-dl API (a few sources in parallel). {@code report} merges the dump with the previous snapshot, writes the
 * published assets and appends the statistics of the day to the history. See {@link Dump} and {@link Report}.
 */
@CommandLine.Command(
        name = "catalog",
        mixinStandardHelpOptions = true,
        subcommands = {Dump.class, Report.class},
        description = "Builds the flow catalog of the public sdmx-dl sources")
public class Catalog {

    public static void main(String[] args) {
        // System.exit also stops the late answers of the sources that timed out
        System.exit(new CommandLine(new Catalog()).execute(args));
    }
}
