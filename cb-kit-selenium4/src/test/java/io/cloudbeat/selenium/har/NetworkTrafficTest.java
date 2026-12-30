package io.cloudbeat.selenium.har;

import io.cloudbeat.common.har.model.HarEntry;
import io.cloudbeat.common.har.model.HarLog;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.logging.LogEntry;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.logging.Level;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** The events are the ones Chrome writes to its performance log, without the fields the kit does not read. */
class NetworkTrafficTest {
    private static final String TIMING = "\"timing\":{\"requestTime\":1,\"dnsStart\":-1,\"dnsEnd\":-1,\"sslStart\":-1,\"sslEnd\":-1,"
            + "\"connectStart\":-1,\"connectEnd\":-1,\"sendStart\":0,\"sendEnd\":0,\"receiveHeadersStart\":5,"
            + "\"receiveHeadersEnd\":5,\"pushStart\":0}";

    private final NetworkTraffic traffic = new NetworkTraffic();

    private static LogEntry event(final String method, final String params) {
        return new LogEntry(Level.INFO, 0, "{\"message\":{\"method\":\"" + method + "\",\"params\":{" + params + "}},\"webview\":\"1\"}");
    }

    private static LogEntry request(final String id, final String path) {
        return event("Network.requestWillBeSent", "\"requestId\":\"" + id + "\",\"frameId\":\"F\",\"type\":\"Fetch\",\"timestamp\":1,\"wallTime\":1000,"
                + "\"documentURL\":\"http://shop/page\",\"request\":{\"url\":\"http://shop" + path + "\",\"method\":\"GET\",\"headers\":{}}");
    }

    private static LogEntry response(final String id, final int status, final String more) {
        return event("Network.responseReceived", "\"requestId\":\"" + id + "\",\"frameId\":\"F\",\"timestamp\":2,\"response\":{\"status\":" + status
                + ",\"statusText\":\"\",\"mimeType\":\"text/plain\",\"protocol\":\"http/1.1\",\"encodedDataLength\":10,\"headers\":{}" + more + "}");
    }

    private static LogEntry failed(final String id, final String error) {
        return event("Network.loadingFailed", "\"requestId\":\"" + id + "\",\"timestamp\":3,\"errorText\":\"" + error + "\"");
    }

    private static List<LogEntry> log(final LogEntry... entries) {
        return new ArrayList<>(Arrays.asList(entries));
    }

    private static List<String> summary(final HarLog harLog) {
        return harLog.getEntries().stream().map(NetworkTrafficTest::summary).collect(Collectors.toList());
    }

    private static String summary(final HarEntry entry) {
        return entry.getRequest().getUrl().replace("http://shop", "") + " " + entry.getResponse().getStatus()
                + " " + entry.getResponse().getAdditional().getOrDefault("_error", "");
    }

    @Test
    void callsAfterThePageLoadAreKeptWithTheirPage() {
        traffic.ofPageLoad(log(request("1", "/page"), response("1", 200, "," + TIMING)));
        traffic.add(log(request("2", "/api/save"), response("2", 500, "," + TIMING)));

        final HarLog rest = traffic.takeRest();

        assertEquals(Arrays.asList("/api/save 500 "), summary(rest));
        assertEquals("http://shop/page", rest.getPages().get(0).getTitle());
        assertEquals(rest.getPages().get(0).getId(), rest.getEntries().get(0).getPageref());
        assertTrue(traffic.takeRest().getEntries().isEmpty());
    }

    @Test
    void requestsWithoutAResponseSayWhy() {
        traffic.add(log(request("1", "/down"), failed("1", "net::ERR_CONNECTION_REFUSED"),
                request("2", "/canceled"), failed("2", "net::ERR_ABORTED"),
                request("3", "/slow")));

        assertEquals(Arrays.asList("/down 0 net::ERR_CONNECTION_REFUSED", "/slow 0 No response"), summary(traffic.takeRest()));
    }

    @Test
    void theBrowsersErrorPageIsNotPartOfAFailedRequest() {
        final HarLog pageLoad = traffic.ofPageLoad(log(request("1", "/page"), failed("1", "net::ERR_CONNECTION_REFUSED"),
                event("Network.dataReceived", "\"requestId\":\"1\",\"timestamp\":4,\"dataLength\":184895"),
                event("Network.loadingFinished", "\"requestId\":\"1\",\"timestamp\":4,\"encodedDataLength\":184895")));

        assertEquals(Arrays.asList("/page 0 net::ERR_CONNECTION_REFUSED"), summary(pageLoad));
        assertEquals(0, pageLoad.getEntries().get(0).getResponse().getContent().getSize());
    }

    @Test
    void aCallAnsweredAfterThePageLoadIsNotLost() {
        final HarLog pageLoad = traffic.ofPageLoad(log(
                request("1", "/page"), response("1", 200, "," + TIMING), request("2", "/api/cart")));
        traffic.add(log(response("2", 503, "," + TIMING)));

        assertEquals(Arrays.asList("/page 200 "), summary(pageLoad));
        assertEquals(Arrays.asList("/api/cart 503 "), summary(traffic.takeRest()));
    }

    @Test
    void unusualEventsDoNotCostTheWholeHar() {
        final HarLog pageLoad = traffic.ofPageLoad(log(
                failed("unknown", "net::ERR_FAILED"),
                new LogEntry(Level.INFO, 0, "not json"),
                request("1", "/cached"), response("1", 200, ""),        // no timing, no address
                event("Network.dataReceived", "\"requestId\":\"1\",\"timestamp\":2,\"dataLength\":5"),
                request("2", "/proxy"), response("2", 522, "," + TIMING)));

        assertEquals(Arrays.asList("/cached 200 ", "/proxy 522 "), summary(pageLoad));
    }
}
