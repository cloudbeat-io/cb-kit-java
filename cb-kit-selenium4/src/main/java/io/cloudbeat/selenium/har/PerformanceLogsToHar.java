package io.cloudbeat.selenium.har;

import io.cloudbeat.common.har.HarSecrets;
import io.cloudbeat.common.har.model.*;
import org.codehaus.jettison.json.JSONException;
import org.codehaus.jettison.json.JSONObject;
import org.openqa.selenium.logging.LogEntries;
import org.openqa.selenium.logging.LogEntry;

import java.util.*;
import java.util.stream.Collectors;

public final class PerformanceLogsToHar {
    public static HarLog parse(LogEntries perfLogs) {
        return parse(readEvents(perfLogs), false);
    }

    /** The page and network events of Chrome's performance log. */
    static List<JSONObject> readEvents(final Iterable<LogEntry> perfLogs) {
        final List<JSONObject> events = new ArrayList<>();
        for (final LogEntry entry : perfLogs) {
            try {
                final JSONObject event = new JSONObject(entry.getMessage()).getJSONObject("message");
                final String method = event.getString("method");
                if (method.startsWith("Page.") || method.startsWith("Network."))
                    events.add(event);
            }
            catch (JSONException ignore) { }    // not an event we know
        }
        return events;
    }

    /**
     * @param keepUnanswered whether to keep the requests that have no response yet. They are left out of a page load,
     *                       but a request that is never answered may be the reason why a test failed.
     */
    static HarLog parse(final List<JSONObject> events, final boolean keepUnanswered) {
        Map<String, String> rootFrameMappings = new HashMap<>();
        List<String> ignoredRequests = new ArrayList<>();
        HarLog harLog = new HarLog();
        List<HarPage> harPages = harLog.getPages();

        for (JSONObject message : events) {
            try {
                String method = message.getString("method");
                JSONObject params = message.getJSONObject("params");
                String requestId = params.has("requestId") ?
                        params.getString("requestId") : null;
                String frameId = params.has("frameId") ?
                        params.getString("frameId") : null;
                Optional<HarEntry> harEntryByRequestId;

                switch (method) {
                    case "Page.frameStartedLoading":
                    case "Page.frameRequestedNavigation":
                    case "Page.navigatedWithinDocument":
                    case "Page.navigationRequested":
                    case "Page.frameScheduledNavigation":
                        String rootFrameId = rootFrameMappings.getOrDefault(frameId, frameId);
                        if (harPages.stream().anyMatch(page -> page.getAdditional().getOrDefault("__frameId", "").equals(rootFrameId)))
                            continue;
                        String currentPageId = UUID.randomUUID().toString();
                        String title =
                                method.equals("Page.navigatedWithinDocument") ? params.getString("url") : "";
                        HarPage harPage = new HarPage();
                        harPage.setId(currentPageId);
                        harPage.setTitle(title);
                        harPage.setAdditionalField("__frameId", rootFrameId);
                        harLog.getPages().add(harPage);
                        break;
                    case "Network.requestWillBeSent":
                        JSONObject request = params.getJSONObject("request");
                        String reqUrl = request.getString("url");
                        if (!HarHelper.isSupportedProtocol(reqUrl)) {
                            ignoredRequests.add(requestId);
                            continue;
                        }
                        // the first request comes before the events of its page, and the page itself may have been
                        // loaded long ago
                        if (harPages.isEmpty())
                            harPages.add(PopulateDataHelper.createPageOfRequest(params));
                        HarPage lastPage = harPages.get(harPages.size() - 1);
                        HarEntry harEntry = new HarEntry();
                        PopulateDataHelper.populateFromRequestWillBeSent(harEntry, request, params, lastPage);
                        PopulateDataHelper.populateFromRedirectResponse(harLog, lastPage, params);
                        harLog.getEntries().add(harEntry);
                        // this is the first request for this page, so set timestamp of page.
                        PopulateDataHelper.populatePageFromFirstRequest(lastPage, params);
                        /*long startedTime =
                            lastPage.getAdditional().get("__wallTime") + (timestamp - page.__timestamp);
                        entry.startedDateTime = dayjs.unix(entrySecs).toISOString();
                         */
                        break;
                    case "Network.responseReceived":
                        if (harLog.getPages().size() == 0)
                            // we haven't loaded any pages yet.
                            continue;
                        if (ignoredRequests.contains(requestId))
                            continue;
                        // retrieve requestId related har entry
                        harEntryByRequestId =
                                getHarEntryByRequestId(requestId, harLog);
                        if (!harEntryByRequestId.isPresent())
                            continue;
                        // retrieve current frame related parent page
                        Optional<HarPage> parentPage =
                                getParentPageByFrameId(frameId, harLog, rootFrameMappings);
                        if (!parentPage.isPresent())
                            continue;
                        JSONObject response = params.getJSONObject("response");
                        PopulateDataHelper.populateFromResponseReceived(
                                harEntryByRequestId.get(), response, parentPage.get());
                        break;
                    case "Network.requestWillBeSentExtraInfo":
                        if (ignoredRequests.contains(requestId)) {
                            continue;
                        }
                        harEntryByRequestId =
                                getHarEntryByRequestId(requestId, harLog);
                        if (!harEntryByRequestId.isPresent())
                            continue;
                        PopulateDataHelper.populateFromRequestWillBeSentExtraInfo(
                                harEntryByRequestId.get(), params);
                        break;
                    case "Network.responseReceivedExtraInfo":
                        if (harLog.getPages().size() == 0)
                            // we haven't loaded any pages yet.
                            continue;
                        if (ignoredRequests.contains(requestId))
                            continue;
                        PopulateDataHelper.populateFromResponseReceivedExtraInfo(
                                harLog, params);
                        break;
                    case "Network.dataReceived":
                        if (harLog.getPages().size() == 0)
                            // we haven't loaded any pages yet.
                            continue;
                        if (ignoredRequests.contains(requestId))
                            continue;
                        harEntryByRequestId =
                                getHarEntryByRequestId(requestId, harLog);
                        if (!harEntryByRequestId.isPresent())
                            continue;
                        PopulateDataHelper.populateFromDataReceived(
                                harEntryByRequestId.get(), params);
                        break;
                    case "Network.loadingFinished":
                        if (harLog.getPages().size() == 0)
                            // we haven't loaded any pages yet.
                            continue;
                        if (ignoredRequests.contains(requestId)) {
                            ignoredRequests.remove(requestId);
                            continue;
                        }
                        harEntryByRequestId =
                                getHarEntryByRequestId(requestId, harLog);
                        if (!harEntryByRequestId.isPresent())
                            continue;
                        PopulateDataHelper.populateOnLoadingFinished(
                                harEntryByRequestId.get(), params);
                        break;
                    case "Page.loadEventFired":
                        if (harLog.getPages().size() == 0)
                            // we haven't loaded any pages yet.
                            continue;
                        lastPage = harPages.size() > 0 ? harPages.get(harPages.size() - 1) : null;
                        PopulateDataHelper.populateFromLoadEventFired(lastPage, params);
                        break;
                    case "Page.domContentEventFired":
                        if (harLog.getPages().size() == 0)
                            // we haven't loaded any pages yet.
                            continue;
                        lastPage = harPages.size() > 0 ? harPages.get(harPages.size() - 1) : null;
                        PopulateDataHelper.populateFromDomContentEventFired(lastPage, params);
                        break;
                    case "Network.loadingFailed":
                        if (ignoredRequests.contains(requestId)) {
                            ignoredRequests.remove(requestId);
                            continue;
                        }
                        harEntryByRequestId =
                                getHarEntryByRequestId(requestId, harLog);
                        if (harEntryByRequestId.isPresent())
                            PopulateDataHelper.populateFromLoadingFailed(
                                    harEntryByRequestId.get(), harLog, params);
                        break;
                }
            }
            catch (JSONException | RuntimeException ignore) {
                // one event that differs from what we expect must not cost the whole HAR
            }
        }
        if (keepUnanswered)
            for (HarEntry entry : harLog.getEntries())
                PopulateDataHelper.markUnanswered(entry);
        // filter out all entries that are missing the required data
        harLog.setEntries(
                harLog.getEntries().stream()
                .filter(e -> e.getRequest().getHttpVersion() != null)
                .collect(Collectors.toList())
        );
        HarSecrets.mask(harLog);
        return harLog;
    }
    private static Optional<HarPage> getParentPageByFrameId(
            String frameId,
            HarLog harLog,
            Map<String, String> rootFrameMappings
    ) {
        String parentFrameId =
                rootFrameMappings.getOrDefault(frameId, frameId);
        Optional<HarPage> parentPage =
                harLog.getPages()
                        .stream()
                        .filter(p ->
                                p.getAdditional().getOrDefault("__frameId", "").equals(parentFrameId))
                        .findFirst();
        if (!parentPage.isPresent())
            return harLog.getPages().size() > 0 ?
                    Optional.of(harLog.getPages().get(0)) : Optional.empty();
        return parentPage;
    }

    private static Optional<HarEntry> getHarEntryByRequestId(
            String requestId,
            HarLog harLog
    ) {
        return harLog.getEntries()
                .stream()
                .filter(e ->
                        e.getAdditional().getOrDefault("_requestId", "").equals(requestId))
                .findFirst();
    }
}
