package io.cloudbeat.selenium.har;

import io.cloudbeat.common.har.model.HarLog;
import org.codehaus.jettison.json.JSONObject;
import org.openqa.selenium.logging.LogEntry;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The network traffic of a browser, from its performance log, which can be read only once. A page load has a HAR of its
 * own; everything else is kept here, because it is needed only if the test fails.
 */
public final class NetworkTraffic {
    /** Keeps the memory of a very long test within limits: the last events are the ones close to the failure. */
    private static final int MAX_EVENTS = 20_000;

    private final List<JSONObject> rest = new ArrayList<>();

    /** Traffic outside of page loads, for example the calls a click started. */
    public synchronized void add(final Iterable<LogEntry> perfLogs) {
        keep(PerformanceLogsToHar.readEvents(perfLogs));
    }

    /** The HAR of a page load. Requests that are still waiting for their response stay for {@link #takeRest()}. */
    public synchronized HarLog ofPageLoad(final Iterable<LogEntry> perfLogs) {
        final List<JSONObject> events = PerformanceLogsToHar.readEvents(perfLogs);
        final Set<String> started = new HashSet<>();
        for (final JSONObject event : events) {
            final String method = event.optString("method");
            if (method.equals("Network.requestWillBeSent"))
                started.add(requestId(event));
            else if (method.equals("Network.responseReceived") || method.equals("Network.loadingFailed"))
                started.remove(requestId(event));
        }
        final List<JSONObject> unanswered = new ArrayList<>();
        for (final JSONObject event : events)
            if (started.contains(requestId(event)))
                unanswered.add(event);
        keep(unanswered);
        return PerformanceLogsToHar.parse(events, false);
    }

    /** The HAR of everything {@link #ofPageLoad} did not report, and forgets it. */
    public synchronized HarLog takeRest() {
        final HarLog harLog = PerformanceLogsToHar.parse(rest, true);
        rest.clear();
        return harLog;
    }

    public synchronized void clear() {
        rest.clear();
    }

    private void keep(final List<JSONObject> events) {
        rest.addAll(events);
        if (rest.size() > MAX_EVENTS)
            rest.subList(0, rest.size() - MAX_EVENTS).clear();
    }

    private static String requestId(final JSONObject event) {
        final JSONObject params = event.optJSONObject("params");
        return params == null ? "" : params.optString("requestId");
    }
}
