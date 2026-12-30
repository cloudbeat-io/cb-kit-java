package io.cloudbeat.selenium;

import org.junit.jupiter.api.Test;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.logging.LogEntries;
import org.openqa.selenium.logging.LogEntry;
import org.openqa.selenium.logging.LogType;
import org.openqa.selenium.logging.Logs;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.*;

class BrowserLogTest {
    /** As in a real browser, reading the log empties it. */
    private final List<LogEntry> inBrowser = new ArrayList<>();
    private final Logs logs = new Logs() {
        @Override
        public LogEntries get(final String logType) {
            final LogEntries entries = new LogEntries(new ArrayList<>(inBrowser));
            inBrowser.clear();
            return entries;
        }

        @Override
        public Set<String> getAvailableLogTypes() { return Collections.singleton(LogType.BROWSER); }
    };
    private final WebDriver.Options options = fake(WebDriver.Options.class, logs);
    private final WebDriver driver = fake(WebDriver.class, options);
    private final BrowserLog browserLog = new BrowserLog(driver);

    @Test
    void theTestFindsWhatTheKitHasRead() {
        write("first");
        assertEquals(Collections.singletonList("first"), texts(browserLog.takeForReport()));
        write("second");
        assertEquals(Arrays.asList("first", "second"), texts(browserLog.forTest(logs).get(LogType.BROWSER)));
        assertEquals(Collections.emptyList(), texts(browserLog.forTest(logs).get(LogType.BROWSER)));
    }

    @Test
    void theReportHasWhatTheTestHasRead() {
        write("first");
        browserLog.forTest(logs).get(LogType.BROWSER);
        assertEquals(Collections.singletonList("first"), texts(browserLog.takeForReport()));
        assertEquals(Collections.emptyList(), texts(browserLog.takeForReport()));
    }

    @Test
    void keepsTheNewestWhenTheTestNeverReads() {
        for (int i = 0; i <= BrowserLog.MAX_KEPT; i++)
            write("message " + i);
        browserLog.takeForReport();
        final List<String> texts = texts(browserLog.forTest(logs).get(LogType.BROWSER));
        assertEquals(BrowserLog.MAX_KEPT, texts.size());
        assertEquals("message 1", texts.get(0));
    }

    @Test
    void theWrappedDriverGivesThemToTheTest() {
        final Selenium4WebDriver kitDriver = new Selenium4WebDriver(driver);
        final WebDriver wrapped = new CbDriverDecorator(kitDriver, new CbWebDriverListener(null, null)).decorate(driver);
        write("first");
        assertEquals(Collections.singletonList("first"), texts(wrapped.manage().logs().get(LogType.BROWSER)));
        assertEquals(Collections.singleton(LogType.BROWSER), wrapped.manage().logs().getAvailableLogTypes());
    }

    private void write(final String text) {
        inBrowser.add(new LogEntry(Level.SEVERE, 0, text));
    }

    private static List<String> texts(final Iterable<LogEntry> entries) {
        return StreamSupport.stream(entries.spliterator(), false).map(LogEntry::getMessage).collect(Collectors.toList());
    }

    /** Every method that returns the type of the result returns it. */
    private static <T> T fake(final Class<T> type, final Object result) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (proxy, method, args) ->
                method.getReturnType().isInstance(result) && method.getReturnType() != Object.class ? result : null));
    }
}
