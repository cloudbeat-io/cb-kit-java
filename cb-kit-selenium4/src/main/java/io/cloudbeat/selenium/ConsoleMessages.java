package io.cloudbeat.selenium;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.cloudbeat.common.har.HarSecrets;
import io.cloudbeat.common.reporter.model.LogLevel;
import io.cloudbeat.common.reporter.model.LogMessage;
import io.cloudbeat.common.reporter.model.LogSource;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Messages of the browser's console, in the form CloudBeat shows them. */
final class ConsoleMessages {
    /** What the page wrote itself: the script and its position, then the arguments, with texts in quotes. */
    private static final Pattern WRITTEN_BY_PAGE = Pattern.compile("^\\S+ \\d+:\\d+ (\".*)$", Pattern.DOTALL);
    private static final Pattern QUOTED = Pattern.compile("\"(?:[^\"\\\\]|\\\\.)*+\"", Pattern.DOTALL);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ConsoleMessages() { }

    static LogMessage create(final LogLevel level, final String text, final long time) {
        final LogMessage message = new LogMessage();
        message.setLevel(level);
        message.setMessage(HarSecrets.maskText(text));
        message.setSrc(LogSource.BROWSER);
        message.setTime(time);
        return message;
    }

    /**
     * The text of an entry of Chrome's browser log. What the page wrote is shown without the position in the script;
     * for errors of the browser itself, such as an uncaught error, the position is part of the message.
     */
    static String textOf(final String logEntry) {
        if (logEntry == null)
            return null;
        final Matcher written = WRITTEN_BY_PAGE.matcher(logEntry);
        if (!written.matches())
            return logEntry;
        final Matcher quoted = QUOTED.matcher(written.group(1));
        final StringBuffer text = new StringBuffer();
        while (quoted.find())
            quoted.appendReplacement(text, Matcher.quoteReplacement(unquote(quoted.group())));
        return quoted.appendTail(text).toString();
    }

    private static String unquote(final String quoted) {
        try {
            return MAPPER.readValue(quoted, String.class);
        }
        catch (JsonProcessingException e) {
            return quoted;
        }
    }
}
