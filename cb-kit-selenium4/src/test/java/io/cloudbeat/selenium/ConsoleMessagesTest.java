package io.cloudbeat.selenium;

import org.junit.jupiter.api.Test;
import org.openqa.selenium.logging.LogType;
import org.openqa.selenium.logging.LoggingPreferences;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Level;

import static org.junit.jupiter.api.Assertions.*;

class ConsoleMessagesTest {
    /** The entries are copied from Chrome's browser log. */
    @Test
    void showsTheTextThePageWrote() {
        assertEquals("saved 5", ConsoleMessages.textOf("http://shop/app.js 10:12 \"saved\" 5"));
        assertEquals("price \"5\" is\nwrong", ConsoleMessages.textOf("http://shop/app.js 10:12 \"price \\\"5\\\" is\\nwrong\""));
        assertEquals("from a script tool", ConsoleMessages.textOf("console-api 2:32 \"from a script tool\""));
    }

    @Test
    void keepsTheErrorsOfTheBrowserComplete() {
        for (final String entry : new String[] {
                "http://shop/ 0:289 Uncaught TypeError: Cannot read properties of null (reading 'foo')",
                "http://shop/ 0:398 Uncaught SyntaxError: Unexpected token '<', \"<html>\" is not valid JSON",
                "http://shop/api/save - Failed to load resource: the server responded with a status of 500 (Internal Server Error)" })
            assertEquals(entry, ConsoleMessages.textOf(entry));
        assertNull(ConsoleMessages.textOf(null));
    }

    @Test
    void masksSecrets() {
        assertEquals("http://shop/api/save?token=*** - Failed to load resource",
                ConsoleMessages.create(null, "http://shop/api/save?token=topsecret - Failed to load resource", 0).getMessage());
    }

    @Test
    void keepsTheLogSettingsOfTheUser() {
        final Map<String, Object> capabilities = new HashMap<>();
        final LoggingPreferences own = new LoggingPreferences();
        own.enable(LogType.BROWSER, Level.SEVERE);
        own.enable(LogType.DRIVER, Level.WARNING);
        capabilities.put("goog:loggingPrefs", own);

        new WebDriverWrapperImpl(null).addLogPerformancePrefs(capabilities);

        final LoggingPreferences result = (LoggingPreferences) capabilities.get("goog:loggingPrefs");
        assertEquals(Level.SEVERE, result.getLevel(LogType.BROWSER));
        assertEquals(Level.WARNING, result.getLevel(LogType.DRIVER));
        assertEquals(Level.ALL, result.getLevel(LogType.PERFORMANCE));

        capabilities.put("goog:loggingPrefs", Collections.singletonMap("browser", "ALL"));
        new WebDriverWrapperImpl(null).addLogPerformancePrefs(capabilities);
        final Map<?, ?> map = (Map<?, ?>) capabilities.get("goog:loggingPrefs");
        assertEquals("ALL", map.get("browser"));
        assertEquals("ALL", map.get("performance"));
    }
}
