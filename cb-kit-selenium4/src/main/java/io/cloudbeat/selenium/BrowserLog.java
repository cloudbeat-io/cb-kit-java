package io.cloudbeat.selenium;

import org.openqa.selenium.WebDriver;
import org.openqa.selenium.logging.LogEntries;
import org.openqa.selenium.logging.LogEntry;
import org.openqa.selenium.logging.LogType;
import org.openqa.selenium.logging.Logs;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The browser log, for the report and for the test. Reading the log empties it: without this, a test that checks the
 * console for errors itself would not find those that the kit has read before, and would pass.
 */
final class BrowserLog {
    /** Most tests never read the log, so what is kept for them has to be limited. */
    static final int MAX_KEPT = 10_000;

    private final WebDriver driver;
    private final List<LogEntry> forReport = new ArrayList<>();
    private final List<LogEntry> forTest = new ArrayList<>();

    BrowserLog(final WebDriver driver) {
        this.driver = driver;
    }

    /** Everything since the last call. */
    synchronized List<LogEntry> takeForReport() {
        read(driver.manage().logs());
        return take(forReport);
    }

    /** The logs as the test would see them without the kit. */
    Logs forTest(final Logs logs) {
        return new Logs() {
            @Override
            public LogEntries get(final String logType) {
                if (!LogType.BROWSER.equals(logType))
                    return logs.get(logType);
                synchronized (BrowserLog.this) {
                    read(logs);
                    return new LogEntries(take(forTest));
                }
            }

            @Override
            public Set<String> getAvailableLogTypes() {
                return logs.getAvailableLogTypes();
            }
        };
    }

    private void read(final Logs logs) {
        final List<LogEntry> entries = logs.get(LogType.BROWSER).getAll();
        keep(forReport, entries);
        keep(forTest, entries);
    }

    private static void keep(final List<LogEntry> kept, final List<LogEntry> entries) {
        kept.addAll(entries);
        if (kept.size() > MAX_KEPT)
            kept.subList(0, kept.size() - MAX_KEPT).clear();
    }

    private static List<LogEntry> take(final List<LogEntry> kept) {
        final List<LogEntry> taken = new ArrayList<>(kept);
        kept.clear();
        return taken;
    }
}
