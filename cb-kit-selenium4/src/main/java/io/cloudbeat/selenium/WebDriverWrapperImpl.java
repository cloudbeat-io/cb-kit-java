package io.cloudbeat.selenium;

import io.cloudbeat.common.reporter.CbTestReporter;
import io.cloudbeat.common.wrapper.webdriver.AbstractWebDriver;
import io.cloudbeat.common.wrapper.webdriver.WebDriverEventHandler;
import io.cloudbeat.common.wrapper.webdriver.WebDriverWrapper;
import io.cloudbeat.common.wrapper.webdriver.WrapperOptions;
import org.apache.commons.lang3.tuple.Pair;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.logging.LogType;
import org.openqa.selenium.logging.LoggingPreferences;

import java.util.HashMap;
import java.util.Map;
import java.util.logging.Level;

public class WebDriverWrapperImpl implements WebDriverWrapper {
    private CbTestReporter reporter;
    private WebDriverEventHandler eventHandler;
    private org.openqa.selenium.WebDriver webDriver;

    public WebDriverWrapperImpl(CbTestReporter reporter) {
        init(reporter);
    }

    private boolean init(CbTestReporter reporter) {
        if (reporter == null || !reporter.isStarted())
            return false;   // CB plugin is not active
        if (this.reporter != null && this.eventHandler != null)
            return true;    // already initialized
        this.reporter = reporter;
        return true;
    }

    @Override
    public <D> Pair<D, AbstractWebDriver> wrap(D driver, WrapperOptions options) {
        if (!(driver instanceof org.openqa.selenium.WebDriver) || reporter == null)
            return Pair.of(driver, null);
        final Selenium4WebDriver abstractDriver = new Selenium4WebDriver((WebDriver) driver);
        CbWebDriverListener listener = new CbWebDriverListener(new WebDriverEventHandler(reporter, abstractDriver), options);
        org.openqa.selenium.WebDriver decorated = new CbDriverDecorator(abstractDriver, listener).decorate((org.openqa.selenium.WebDriver) driver);
        return Pair.of((D)decorated, abstractDriver);
    }
    @Override
    public <D, L> Pair<L, AbstractWebDriver> getListener(D driver, WrapperOptions options) {
        if (!(driver instanceof org.openqa.selenium.WebDriver) || reporter == null)
            return Pair.of(null, null);
        final AbstractWebDriver abstractDriver;
        CbWebDriverListener listener = new CbWebDriverListener(
                new WebDriverEventHandler(reporter, abstractDriver = new Selenium4WebDriver((WebDriver) driver)),
                options
        );
        return Pair.of((L)listener, abstractDriver);
    }
    @Override
    public void addLogPerformancePrefs(Map<String, Object> capabilities) {
        if (capabilities == null)
            return;
        // the network traffic and the console; what the user has set stays
        final Object userPrefs = capabilities.get("goog:loggingPrefs");
        if (userPrefs instanceof Map) {
            final Map<Object, Object> logPrefs = new HashMap<>((Map<?, ?>) userPrefs);
            logPrefs.putIfAbsent(LogType.PERFORMANCE, "ALL");
            logPrefs.putIfAbsent(LogType.BROWSER, "INFO");
            capabilities.put("goog:loggingPrefs", logPrefs);
            return;
        }
        final LoggingPreferences logPrefs = new LoggingPreferences();
        logPrefs.enable(LogType.PERFORMANCE, Level.ALL);
        logPrefs.enable(LogType.BROWSER, Level.INFO);
        if (userPrefs instanceof LoggingPreferences)
            logPrefs.addPreferences((LoggingPreferences) userPrefs);
        capabilities.put("goog:loggingPrefs", logPrefs);
    }
    @Override
    public void addSelenoidOptions(Map<String, Object> capabilities, boolean enableVideo, String videoName, boolean enableVNC) {
        if (capabilities == null)
            return;
        Map<String, Object> selenoidOpts = new HashMap<>();
        selenoidOpts.put("enableVideo", enableVideo);
        selenoidOpts.put("videoName", videoName);
        selenoidOpts.put("enableVNC", enableVNC);
        selenoidOpts.put("videoFrameRate", 4);
        capabilities.put("selenoid:options", selenoidOpts);
    }

}
