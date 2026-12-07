import nbbrd.picocsv.Csv;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * A CSV file read in memory; files ending with {@code .gz} are (de)compressed on the fly.
 */
record Table(List<String> header, List<List<String>> records) {

    /** Same format as the sdmx-dl CLI. */
    static final Csv.Format RFC4180 = Csv.Format.RFC4180;

    /** Line feeds only, for the files committed to git. */
    static final Csv.Format GIT = Csv.Format.RFC4180.toBuilder().separator("\n").build();

    private static final Csv.ReaderOptions LENIENT = Csv.ReaderOptions.DEFAULT.toBuilder().lenientSeparator(true).build();

    static Table read(Path file) throws IOException {
        List<List<String>> records = new ArrayList<>();
        try (InputStream stream = open(file);
             Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8);
             Csv.Reader csv = Csv.Reader.of(RFC4180, LENIENT, reader, Csv.DEFAULT_CHAR_BUFFER_SIZE)) {
            while (csv.readLine()) {
                List<String> record = new ArrayList<>();
                while (csv.readField()) record.add(csv.toString());
                if (!record.isEmpty()) records.add(record);
            }
        }
        if (records.isEmpty()) throw new IOException("Empty table: " + file);
        return new Table(records.get(0), records.subList(1, records.size()));
    }

    static void write(Path file, Csv.Format format, List<String> header, Collection<List<String>> records) throws IOException {
        try (OutputStream stream = create(file);
             Writer writer = new OutputStreamWriter(stream, StandardCharsets.UTF_8);
             Csv.Writer csv = Csv.Writer.of(format, Csv.WriterOptions.DEFAULT, writer, Csv.DEFAULT_CHAR_BUFFER_SIZE)) {
            writeRecord(csv, header);
            for (List<String> record : records) writeRecord(csv, record);
        }
    }

    int col(String name) {
        int result = header.indexOf(name);
        if (result == -1) throw new IllegalArgumentException("Missing column '" + name + "'");
        return result;
    }

    String get(List<String> record, String column) {
        return record.get(col(column));
    }

    /** Same as the list formatter of the sdmx-dl CLI: {@code a,b,"c,d"}. */
    static String formatList(Collection<String> items) {
        return format(RFC4180, csv -> {
            for (String item : items) csv.writeField(item);
        });
    }

    /** Same as the map formatter of the sdmx-dl CLI: {@code k1=v1,k2=v2}. */
    static String formatMap(Map<String, String> map) {
        return format(RFC4180.toBuilder().delimiter('=').separator(",").build(), csv -> {
            boolean first = true;
            for (Map.Entry<String, String> entry : map.entrySet()) {
                if (!first) csv.writeEndOfLine();
                csv.writeField(entry.getKey());
                csv.writeField(entry.getValue());
                first = false;
            }
        });
    }

    private interface CsvConsumer {
        void accept(Csv.Writer csv) throws IOException;
    }

    private static String format(Csv.Format format, CsvConsumer content) {
        StringWriter result = new StringWriter();
        try (Csv.Writer csv = Csv.Writer.of(format, Csv.WriterOptions.DEFAULT, result, Csv.DEFAULT_CHAR_BUFFER_SIZE)) {
            content.accept(csv);
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
        return result.toString();
    }

    private static void writeRecord(Csv.Writer csv, List<String> record) throws IOException {
        for (String field : record) csv.writeField(field);
        csv.writeEndOfLine();
    }

    private static InputStream open(Path file) throws IOException {
        InputStream result = Files.newInputStream(file);
        return file.toString().endsWith(".gz") ? new GZIPInputStream(result) : result;
    }

    // GZIPOutputStream writes a zero modification time, so that the same content gives the same bytes
    private static OutputStream create(Path file) throws IOException {
        OutputStream result = Files.newOutputStream(file);
        return file.toString().endsWith(".gz") ? new GZIPOutputStream(result) : result;
    }
}
