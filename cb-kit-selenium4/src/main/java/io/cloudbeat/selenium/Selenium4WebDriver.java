package io.cloudbeat.selenium;

import com.google.common.collect.ImmutableMap;
import io.cloudbeat.common.har.HarHelper;
import io.cloudbeat.common.har.model.*;
import io.cloudbeat.common.reporter.model.LogLevel;
import io.cloudbeat.common.reporter.model.LogMessage;
import io.cloudbeat.common.reporter.model.LogSource;
import io.cloudbeat.common.wrapper.webdriver.AbstractWebDriver;
import io.cloudbeat.selenium.har.NetworkTraffic;
import org.openqa.selenium.*;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.devtools.Command;
import org.openqa.selenium.devtools.DevTools;
import org.openqa.selenium.devtools.HasDevTools;
import org.openqa.selenium.devtools.v143.log.Log;
import org.openqa.selenium.devtools.v143.network.Network;
import org.openqa.selenium.devtools.v143.network.model.RequestId;
import org.openqa.selenium.devtools.v143.network.model.ResourceTiming;
import org.openqa.selenium.devtools.v143.performance.Performance;
import org.openqa.selenium.devtools.v143.performance.model.Metric;
import org.openqa.selenium.devtools.v143.runtime.Runtime;
import org.openqa.selenium.logging.LogEntries;
import org.openqa.selenium.logging.LogType;
import org.openqa.selenium.logging.Logs;

import java.util.*;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

@SuppressWarnings({"deprecation"})
public class Selenium4WebDriver implements AbstractWebDriver {
    private final WebDriver driver;
    /** Null when the browser has none, or when Selenium does not support them for its version. */
    private DevTools devTools;
    private final List<LogMessage> browserLogEntries = new ArrayList<>();
    private final List<HarEntry> harEntries = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, HarEntry> harEntriesMap = Collections.synchronizedMap(new HashMap<>());
    private boolean isDevToolsConsoleLogsEnabled = false;
    private boolean isDevToolsNetworkEnabled = false;
    private boolean hasBrowserLog = true;
    private final BrowserLog browserLog;
    private final Lock networkLogsLock = new ReentrantLock();
    private final NetworkTraffic networkTraffic = new NetworkTraffic();
    /** Whether the browser's performance log is turned on; null until it was asked for the first time. */
    private Boolean hasPerformanceLog;
    public Selenium4WebDriver(WebDriver driver) {
        this.driver = driver;
        browserLog = new BrowserLog(driver);
        if (driver instanceof HasDevTools) {
            HasDevTools devtoolsDriver = (HasDevTools) driver;
            devTools = devtoolsDriver.getDevTools();
        }
        else
            devTools = null;
    }
    @Override
    public Map<String, Object> getCapabilities() {
        if (driver != null && driver instanceof HasCapabilities) {
            Capabilities caps = ((HasCapabilities)driver).getCapabilities();
            return caps.asMap();
        }
        return null;
    }

    @Override
    public boolean hasDevTools() { return devTools != null; }

    @Override
    public boolean isAppiumDriver() {
        // the kit does not depend on the Appium client: look at the driver's class hierarchy
        for (Class<?> c = driver != null ? driver.getClass() : null; c != null; c = c.getSuperclass())
            if (c.getName().startsWith("io.appium."))
                return true;
        return false;
    }
    @Override
    public boolean isChromeDriverInstance() {
        return driver != null && driver instanceof ChromeDriver;
    }

    @Override
    public boolean isPerformanceLoggingOn() {
        return false;
    }

    @Override
    public void openDevToolsSession() {
        if (driver instanceof HasDevTools) {
            HasDevTools devtoolsDriver = (HasDevTools) driver;
            try (DevTools devTools = devtoolsDriver.getDevTools()) {
                devTools.createSessionIfThereIsNotOne();
            }
            catch (Throwable ignore) { }
        }
    }
    public void closeDevToolsSession() {

    }
    public void enableDevToolsPerformance() {
        if (devTools != null) {
            try {
                devTools.createSessionIfThereIsNotOne();
                devTools.send(Performance.enable(Optional.empty()));
            }
            catch (Throwable e) {
                System.err.println("enableDevToolsPerformance: " + e.toString());
            }
        }
    }
    @Override
    public void enableDevToolsConsoleLogs() {
        if (devTools == null)
            return;
        try {
            devTools.createSessionIfThereIsNotOne();
            // what the page writes itself
            devTools.getDomains().events().addConsoleListener(consoleEvent -> {
                LogMessage message = ConsoleMessages.create(DevToolsHelper.getLogLevelForConsoleEvent(consoleEvent),
                        DevToolsHelper.getTextOfConsoleEvent(consoleEvent), consoleEvent.getTimestamp().toEpochMilli());
                message.setArgs(DevToolsHelper.getArgumentListForConsoleEvent(consoleEvent));
                addDevToolsConsoleMessage(message);
            });
            // uncaught errors
            devTools.getDomains().events().addJavascriptExceptionListener(error -> addDevToolsConsoleMessage(
                    ConsoleMessages.create(LogLevel.ERROR, "Uncaught " + error.getRawMessage(), System.currentTimeMillis())));
            // what the browser writes, such as requests that failed
            devTools.addListener(Log.entryAdded(), entry -> addDevToolsConsoleMessage(ConsoleMessages.create(
                    DevToolsHelper.getLogLevelForLogEntry(entry),
                    entry.getUrl().map(url -> url + " - ").orElse("") + entry.getText(),
                    System.currentTimeMillis())));
            devTools.send(Log.enable());
            isDevToolsConsoleLogsEnabled = true;
        } catch (Throwable e) {
            // Selenium has no DevTools commands for this version of the browser, which is common: browsers are updated
            // more often than Selenium. The console is then read from the browser log. Not worth a message, it would
            // be in the logs of every test
            devTools = null;
            browserLogEntries.clear();
        }
    }

    private void addDevToolsConsoleMessage(LogMessage message) {
        synchronized (browserLogEntries) {
            browserLogEntries.add(message);
        }
    }

    public void disableDevToolsPerformance() {
        if (devTools != null) {
            try {
                devTools.createSessionIfThereIsNotOne();
                devTools.send(Performance.disable());
            } catch (Throwable ignore) { }
        }
    }
    public void addDevToolsPerformanceStats(Map<String, Number> stats) {
        if (devTools != null) {
            try {
                devTools.createSessionIfThereIsNotOne();
                List<Metric> metrics = devTools.send(Performance.getMetrics());
                // process Core Web Vitals metrics
                //metrics.stream().forEach(m -> System.out.println(m.getName()));
            }
            catch (Throwable e) {
                System.err.println("addDevToolsStats: " + e.toString());
            }
        }
    }
    @Override
    public void addNavigationTimingStats(Map<String, Number> stats) {
        // retrieve navigation timings from the browser
        ArrayList<Object> navigationEntriesResult = (ArrayList<Object>) ((JavascriptExecutor)driver).executeScript(
                "return window.performance.getEntriesByType('navigation');");
        if (navigationEntriesResult == null || navigationEntriesResult.isEmpty())
            return;
        // retrieve resources list from the browser and calculate total resources size and count
        ArrayList<Object> resourceEntriesResult = (ArrayList<Object>) ((JavascriptExecutor)driver).executeScript(
                "var entries = window.performance.getEntriesByType(\"resource\"); var totalSize = window.performance.getEntriesByType(\"resource\").reduce((accumulator, r) => accumulator + r.transferSize, 0); return [totalSize, entries.length];");

        Optional<Long> resourceCount = resourceEntriesResult.size() == 2 ? Optional.of((Long)resourceEntriesResult.get(1)) : null;
        Optional<Long> transferSize = resourceEntriesResult.size() == 2 ? Optional.of((Long)resourceEntriesResult.get(0)) : null;

        Map<String, Object> entries = (Map<String, Object>)navigationEntriesResult.get(0);
        stats.put("domContentLoadedEvent", ((Double)entries.get("domContentLoadedEventEnd")).longValue());
        stats.put("domInteractive", ((Double)entries.get("domInteractive")).longValue());
        stats.put("loadEvent", ((Double)entries.get("loadEventEnd")).longValue());
        stats.put("domComplete", ((Double)entries.get("domComplete")).longValue());
        if (resourceCount.isPresent())
            stats.put("requests", resourceCount.get());
        if (transferSize.isPresent())
            stats.put("transferSize", transferSize.get());
    }

    @Override
    public boolean isAlertOpen() {
        if (isAppiumDriver())
            return false;
        try {
            driver.switchTo().alert();
            return true;
        }
        catch (NoAlertPresentException e) {
            return false;
        }
    }

    /** With DevTools the kit does not read the browser log, so the test finds all of it there. */
    Logs logsForTest(Logs logs) {
        return isDevToolsConsoleLogsEnabled ? logs : browserLog.forTest(logs);
    }

    @Override
    public void addBrowserLogs(List<LogMessage> logs) {
        if (logs == null || !hasBrowserLog)
            return;
        if (isDevToolsConsoleLogsEnabled) {
            synchronized (browserLogEntries) {
                // the events can arrive in a different order
                browserLogEntries.sort(Comparator.comparingLong(LogMessage::getTime));
                logs.addAll(browserLogEntries);
                browserLogEntries.clear();
            }
            return;
        }
        if (isSessionClosed(driver))
            return;
        // DevTools are not supported for this browser: read its log through the webdriver
        try {
            browserLog.takeForReport().forEach(logEntry -> logs.add(ConsoleMessages.create(
                    DevToolsHelper.getLogLevelForJavaLevel(logEntry.getLevel()),
                    ConsoleMessages.textOf(logEntry.getMessage()),
                    logEntry.getTimestamp())));
        }
        catch (UnsupportedCommandException e) {
            hasBrowserLog = false;      // for example Firefox: do not ask again after every click
        }
    }

    @Override
    public void addLogcatLogs(List<LogMessage> logs) {
        if (isSessionClosed(driver))
            return;
        if (logs == null) return;
        LogEntries logcatLogs = driver.manage().logs().get("logcat");
        if (logcatLogs == null)
            return;
        logcatLogs.forEach(logEntry -> {
            LogMessage cbLogEntry = new LogMessage();
            cbLogEntry.setLevel(DevToolsHelper.getLogLevelForJavaLevel(logEntry.getLevel()));
            cbLogEntry.setMessage(logEntry.getMessage());
            cbLogEntry.setSrc(LogSource.DEVICE);
            cbLogEntry.setTime(logEntry.getTimestamp());
            logs.add(cbLogEntry);
        });
    }

    @Override
    public String getScreenshot() {
        try {
            if (isSessionClosed(driver))
                return null;
            String screenshotBase64 = ((TakesScreenshot) driver).getScreenshotAs(OutputType.BASE64);
            return screenshotBase64;
        }
        catch (Throwable e) {
            System.err.println("Selenium4WebDriver - failed to take a screenshot: " + e.toString());
        }
        return  null;
    }

    public void enableDevToolsNetworkCapturing() {
        if (devTools != null) {
            try {
                devTools.createSessionIfThereIsNotOne();
                devTools.send(Network.enable(
                        Optional.empty(),
                        Optional.empty(),
                        Optional.empty(),
                        Optional.empty(),
                        Optional.empty()));
                devTools.addListener(Network.requestWillBeSent(),
                    cdpNetEntry -> {
                        try {
                            HarEntry harEntry = new HarEntry();
                            String reqId = cdpNetEntry.getRequestId().toString();
                            networkLogsLock.lock();
                            harEntriesMap.put(reqId, harEntry);
                            harEntries.add(harEntry);
                            // assign various request properties
                            long startTimeInMs = (long) (cdpNetEntry.getWallTime().toJson().doubleValue() * 1000);
                            harEntry.getRequest().setUrl(cdpNetEntry.getRequest().getUrl());
                            harEntry.getRequest().setMethod(HttpMethod.valueOf(cdpNetEntry.getRequest().getMethod().toUpperCase()));
                            harEntry.setStartedDateTime(new Date(startTimeInMs));
                            harEntry.setAdditionalField("startTimestamp", cdpNetEntry.getTimestamp().toJson());
                            if (cdpNetEntry.getRequest().getHasPostData().orElse(false) && cdpNetEntry.getRequest().getPostData().isPresent()) {
                                if (harEntry.getRequest().getPostData() == null)
                                    harEntry.getRequest().setPostData(new HarPostData());
                                harEntry.getRequest().getPostData().setText(cdpNetEntry.getRequest().getPostData().orElse(null));
                            }
                            harEntry.getRequest().setQueryString(HarHelper.getHarQueryParamList(cdpNetEntry.getRequest().getUrl()));
                            harEntry.getRequest().setHeaders(HarHelper.getHarHeaderList(cdpNetEntry.getRequest().getHeaders().toJson()));
                            System.out.println("Request URI : " + cdpNetEntry.getRequest().getUrl() + "\n"
                                    + " With method : " + cdpNetEntry.getRequest().getMethod() + "\n");
                            networkLogsLock.unlock();
                        }
                        catch (Throwable e) {
                            System.err.println("Request URI : " + cdpNetEntry.getRequest().getUrl() + ", exception: " + e.getMessage());
                        }
                    });
                devTools.addListener(Network.loadingFinished(),
                    cdpEntry -> {
                        String reqId = cdpEntry.getRequestId().toString();
                        HarEntry harEntry = harEntriesMap.getOrDefault(reqId, null);
                        if (harEntry == null)
                            return;
                        harEntry.setAdditionalField("_loadingFinished", cdpEntry.getTimestamp().toJson());
                    });
                devTools.addListener(Network.responseReceivedExtraInfo(),
                    cdpEntry -> {
                    });
                devTools.addListener(Runtime.exceptionThrown(),
                    cdpEntry -> {
                        System.out.println("CDP exception: " + cdpEntry.getExceptionDetails().getText());
                    });
                devTools.addListener(Network.dataReceived(),
                    cdpEntry -> {
                        String reqId = cdpEntry.getRequestId().toString();
                        HarEntry harEntry = harEntriesMap.getOrDefault(reqId, null);
                        if (harEntry == null)
                            return;
                        double dataReceivedTs = cdpEntry.getTimestamp().toJson().doubleValue();
                        // calculate data "receive" time
                        if (harEntry.getAdditional().containsKey("_ts_responseReceived") &&
                                harEntry.getTimings().getReceive() != null) {
                            double responseReceivedTs = (double) harEntry.getAdditional().get("_ts_responseReceived");
                            double dataReceiveTime = (dataReceivedTs - responseReceivedTs) * 1000;
                            harEntry.getTimings().setReceive(harEntry.getTimings().getReceive() + dataReceiveTime);
                            harEntry.setTime(harEntry.getTime() + harEntry.getTimings().getReceive());
                        }
                        else
                            System.out.println("receive time is null");
                        harEntry.setAdditionalField("_ts_dataReceived", dataReceivedTs);
                        harEntry.getResponse().getContent().setSize(cdpEntry.getDataLength().longValue());
                        harEntry.getResponse().getContent().setCompression(cdpEntry.getEncodedDataLength().longValue());
                    });

                devTools.addListener(Network.responseReceived(),
                    cdpNetEntry -> {
                        try {
                            networkLogsLock.lock();
                            String reqId = cdpNetEntry.getRequestId().toString();
                            HarEntry harEntry = harEntriesMap.getOrDefault(reqId, null);
                            if (harEntry == null) {
                                networkLogsLock.unlock();
                                return;
                            }
                            // store responseReceived event timestamp for later "receive" time calculation
                            harEntry.setAdditionalField("_ts_responseReceived", cdpNetEntry.getTimestamp().toJson().doubleValue());
                            // set various HarResponse properties
                            harEntry.getResponse().setRedirectURL(cdpNetEntry.getResponse().getUrl());
                            harEntry.getResponse().setStatus(cdpNetEntry.getResponse().getStatus());
                            harEntry.getResponse().setStatusText(cdpNetEntry.getResponse().getStatusText());
                            harEntry.getResponse().setHeaders(HarHelper.getHarHeaderList(cdpNetEntry.getResponse().getHeaders().toJson()));
                            harEntry.getResponse().getContent().setMimeType(cdpNetEntry.getResponse().getMimeType());
                            harEntry.getResponse().setHttpVersion(cdpNetEntry.getResponse().getProtocol().orElse(null));
                            setHarTimingFromCdp(
                                    harEntry,
                                    cdpNetEntry.getResponse().getTiming());
                            harEntry.setServerIPAddress(
                                    cdpNetEntry.getResponse().getRemoteIPAddress().orElse(null));
                            networkLogsLock.unlock();
                            // Network.getResponseBody()
                        }
                        catch (Throwable e) {
                            System.err.println("Request URI : " + cdpNetEntry.getResponse().getUrl() + ", exception: " + e.getMessage());
                        }
                    });
            } catch (Throwable e) {
                System.err.println("enableDevToolsNetworkCapturing: " + e.toString());
            }
        }
    }

    private static HarTiming setHarTimingFromCdp(
            HarEntry harEntry,
            Optional<ResourceTiming> cdpTiming) {
        if (!cdpTiming.isPresent()) return null;
        try {
            double queueing = cdpTiming.get().getDnsStart().doubleValue();
            double blocked = cdpTiming.get().getDnsEnd().doubleValue()
                    - cdpTiming.get().getConnectStart().doubleValue();
            double connect = cdpTiming.get().getConnectEnd().doubleValue()
                    - cdpTiming.get().getConnectStart().doubleValue();
            double dns = cdpTiming.get().getDnsEnd().doubleValue()
                    - cdpTiming.get().getDnsStart().doubleValue();
            double send = cdpTiming.get().getSendEnd().doubleValue()
                    - cdpTiming.get().getSendStart().doubleValue();
            double ssl = cdpTiming.get().getSslEnd().doubleValue()
                    - cdpTiming.get().getSslStart().doubleValue();
            double wait = cdpTiming.get().getReceiveHeadersStart().doubleValue()
                    - cdpTiming.get().getSendEnd().doubleValue();
            // The "receive" time below includes only time of receiving response header
            // and does not include the time it takes to receive the entire response data
            double receive = cdpTiming.get().getReceiveHeadersEnd().doubleValue()
                    - cdpTiming.get().getReceiveHeadersStart().doubleValue();
            HarTiming harTiming = new HarTiming();
            harTiming.setBlocked(queueing);
            harTiming.setConnect(connect);
            harTiming.setDns(dns);
            harTiming.setSend(send);
            harTiming.setSsl(ssl);
            harTiming.setWait(wait);
            harTiming.setReceive(receive);
            harTiming.setAdditionalField("_blocked_queueing", blocked);
            harEntry.setTimings(harTiming);
            // set "time" which is a sum of all "timing" metrics
            harEntry.setTime(
                    queueing
                            + blocked
                            + connect
                            + dns
                            + send
                            + ssl
                            + wait
                            + receive
            );
            return harTiming;
        }
        catch (Throwable e) {

        }
        return null;

    }

    public void disableDevToolsNetworkCapturing() {
        if (devTools != null) {
            try {
                devTools.createSessionIfThereIsNotOne();
                devTools.send(Network.disable());
            } catch (Throwable e) {
                System.err.println("disableDevToolsNetworkCapturing: " + e.toString());
            }
        }
    }
    /** The HAR of the page load that has just finished. */
    @Override
    public HarLog getHarLog() {
        try {
            final LogEntries perfLogs = readPerformanceLog();
            return perfLogs == null ? null : networkTraffic.ofPageLoad(perfLogs);
        }
        catch (Throwable e) {
            System.err.println("getHarLog: " + e.toString());
            return null;
        }
    }

    @Override
    public void keepNetworkTraffic() {
        final LogEntries perfLogs = readPerformanceLog();
        if (perfLogs != null)
            networkTraffic.add(perfLogs);
    }

    @Override
    public HarLog takeRestOfNetworkTraffic() {
        try {
            keepNetworkTraffic();
        }
        catch (Throwable ignore) { }    // the browser may be gone: what was read before is still useful
        return networkTraffic.takeRest();
    }

    /** What the browser logged since the last call; null when its performance log is not turned on. */
    private LogEntries readPerformanceLog() {
        if (isSessionClosed(driver))
            return null;
        if (hasPerformanceLog == null)
            hasPerformanceLog = driver.manage().logs().getAvailableLogTypes().contains(LogType.PERFORMANCE);
        return hasPerformanceLog ? driver.manage().logs().get(LogType.PERFORMANCE) : null;
    }
    public String getPageSource() {
        if (isSessionClosed(driver))
            return null;
        return driver.getPageSource();
    }
    private static boolean isSessionClosed(WebDriver driver) {
        return driver instanceof org.openqa.selenium.remote.RemoteWebDriver &&
                ((org.openqa.selenium.remote.RemoteWebDriver) driver).getSessionId() == null;
    }
}
