import sdmxdl.web.SourceFailure;

import javax.net.ssl.SSLException;
import javax.xml.stream.XMLStreamException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.security.cert.CertificateException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A source, or one of its databases, that could not be loaded.
 *
 * @param database empty if the whole source failed
 * @param error    class of error: {@code timeout}, {@code http-NNN}, {@code ssl}, {@code connection}, {@code parse} or {@code other}
 */
record Failure(String source, String database, String error, String message) {

    static final List<String> HEADER = List.of("Source", "Database", "Error", "Message");

    private static final Pattern HTTP_CODE = Pattern.compile("(?im)(?:^|\\b(?:http|status|code|response)\\D{0,12})([1-5]\\d\\d)\\b");

    static Failure of(SourceFailure failure) {
        return new Failure(failure.getSource(), failure.getDatabase().getId(), classify(failure.getCause()), describe(failure.getCause()));
    }

    static Failure of(Table table, List<String> record) {
        return new Failure(table.get(record, "Source"), table.get(record, "Database"), table.get(record, "Error"), table.get(record, "Message"));
    }

    List<String> toRecord() {
        return List.of(source, database, error, message);
    }

    boolean matches(Flows flows, List<String> row) {
        return source.equals(flows.source(row)) && (database.isEmpty() || database.equals(flows.get(row, "Database")));
    }

    static String classify(Throwable error) {
        for (Throwable x = error; x != null; x = x.getCause()) {
            if (x instanceof TimeoutException || x instanceof InterruptedIOException) return "timeout";
            if (x instanceof SSLException || x instanceof CertificateException) return "ssl";
            if (x instanceof UnknownHostException || x instanceof ConnectException || x instanceof NoRouteToHostException || x instanceof SocketException) return "connection";
            if (x instanceof XMLStreamException) return "parse";
        }
        StringBuilder messages = new StringBuilder();
        for (Throwable x = error; x != null; x = x.getCause()) messages.append(x.getClass().getSimpleName()).append('\n').append(x.getMessage()).append('\n');
        return classify(messages.toString());
    }

    // the HTTP errors of sdmx-dl are relocated in the standalone jar, so their type cannot be checked
    static String classify(String message) {
        String lower = message.toLowerCase(Locale.ROOT);
        if (lower.contains("timeout") || lower.contains("timed out")) return "timeout";
        Matcher http = HTTP_CODE.matcher(message);
        if (http.find()) return "http-" + http.group(1);
        if (lower.contains("ssl") || lower.contains("certificate") || lower.contains("pkix") || lower.contains("handshake")) return "ssl";
        if (lower.contains("unknownhost") || lower.contains("unknown host") || lower.contains("connect") || lower.contains("unreachable") || lower.contains("reset")) return "connection";
        if (lower.contains("pars") || lower.contains("xml") || lower.contains("unexpected") || lower.contains("invalid") || lower.contains("malformed")) return "parse";
        return "other";
    }

    private static String describe(Throwable error) {
        Throwable root = error;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        String result = message(error);
        return root == error || message(root).equals(result) ? result : result + " [" + root.getClass().getSimpleName() + ": " + message(root) + "]";
    }

    private static String message(Throwable error) {
        return error.getMessage() != null ? error.getMessage().replace('\r', ' ').replace('\n', ' ') : error.getClass().getSimpleName();
    }
}
