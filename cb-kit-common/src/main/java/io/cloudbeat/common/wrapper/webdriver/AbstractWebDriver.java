package io.cloudbeat.common.wrapper.webdriver;

import io.cloudbeat.common.har.model.HarEntry;
import io.cloudbeat.common.har.model.HarLog;
import io.cloudbeat.common.model.HttpNetworkEntry;
import io.cloudbeat.common.reporter.model.LogMessage;

import java.util.List;
import java.util.Map;

public interface AbstractWebDriver {
    public Map<String, Object> getCapabilities();
    public boolean isChromeDriverInstance();
    public boolean hasDevTools();
    public boolean isPerformanceLoggingOn();
    public void addNavigationTimingStats(Map<String, Number> stats);
    public void addDevToolsPerformanceStats(Map<String, Number> stats);
    public void addBrowserLogs(final List<LogMessage> logs);
    public void addLogcatLogs(final List<LogMessage> logs);
    public void openDevToolsSession();
    public void closeDevToolsSession();
    public void enableDevToolsPerformance();
    public void disableDevToolsPerformance();
    public void enableDevToolsConsoleLogs();
    public void enableDevToolsNetworkCapturing();
    public void disableDevToolsNetworkCapturing();
    public HarLog getHarLog();
    /** Reads the traffic since the last page load, so that it does not become part of the next one. */
    default void keepNetworkTraffic() { }
    /** The traffic that is in no page load's HAR, and forgets it; null or empty when there is none. */
    default HarLog takeRestOfNetworkTraffic() { return null; }
    public String getScreenshot();
    public String getPageSource();
    /** Whether the page waits for the answer to an alert. */
    default boolean isAlertOpen() { return false; }
    /** Whether the wrapped driver is an Appium driver (AppiumDriver, IOSDriver, AndroidDriver…). */
    default boolean isAppiumDriver() { return false; }
}
