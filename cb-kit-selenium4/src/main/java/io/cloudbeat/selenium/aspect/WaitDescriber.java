package io.cloudbeat.selenium.aspect;

import org.openqa.selenium.support.ui.FluentWait;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Names wait steps. The name must be the same in every run, because runs are compared step by step. */
final class WaitDescriber {
    private static final int MAX_LENGTH = 250;
    // toString() of a condition that has no description of its own: "com.acme.LoginPage$$Lambda$12/0x0001@1f2e3d"
    private static final Pattern DEFAULT_TO_STRING = Pattern.compile("^([\\w.]+)[\\w.$/]*@[0-9a-f]+$");
    // "[[ChromeDriver: chrome on linux (<session id>)] -> id: name]"; an element found in another element is
    // "[[[[ChromeDriver: ...] -> id: box]] -> id: name]"
    private static final Pattern ELEMENT_START = Pattern.compile("\\[+\\w+: [^\\[\\]]*\\([^()\\[\\]]*\\)\\] -> ");
    // the same inside a longer description, e.g. of ExpectedConditions.and(...)
    private static final Pattern OBJECT_ID_OF_ELEMENT = Pattern.compile("(?<=\\bof )(?:\\w+\\.)+(\\w+)[\\w.$/]*@[0-9a-f]+\\b(?!\\.)");
    private static final Pattern OBJECT_ID = Pattern.compile("\\b(?:\\w+\\.)+(\\w+)[\\w.$/]*@[0-9a-f]+\\b(?!\\.)");
    // "DefaultElementLocator 'By.id: name'"
    private static final Pattern LOCATOR = Pattern.compile("^\\w+ '(.*)'$", Pattern.DOTALL);
    private static final Pattern DECORATED = Pattern.compile("Decorated \\{([^{}]*)\\}");
    // the state seen by the last attempt: 'title to be "Home". Current title: "Login"'
    private static final Pattern CURRENT_STATE = Pattern.compile("\\.?\\s+Current \\w+: .*$", Pattern.DOTALL);

    private WaitDescriber() { }

    static String getStepName(final Object condition) {
        final List<String> locators = new ArrayList<>();
        findLazyElements(condition, locators, 0);
        if (!locators.isEmpty())
            return "Wait for " + limit(getKind(condition) + " " + clean(String.join(", ", locators)));
        final String description = condition != null ? String.valueOf(condition) : "";
        final Matcher unnamed = DEFAULT_TO_STRING.matcher(description);
        if (description.isEmpty())
            return "Wait for condition";
        if (unnamed.matches()) {
            final String className = unnamed.group(1);
            return "Wait for condition in " + className.substring(className.lastIndexOf('.') + 1);
        }
        String name = removeSessions(CURRENT_STATE.matcher(description).replaceFirst(""));
        name = OBJECT_ID_OF_ELEMENT.matcher(name).replaceAll("$1");
        name = OBJECT_ID.matcher(name).replaceAll("condition in $1");
        for (String previous = null; !name.equals(previous); ) {    // more than one when the driver is wrapped twice
            previous = name;
            name = DECORATED.matcher(name).replaceAll("$1");
        }
        return "Wait for " + limit(clean(name));
    }

    private static String clean(final String name) {
        return name.replace("by: By.", "by ").replace("by By.", "by ").replace("By.", "").replaceAll("\\s+", " ").trim();
    }

    private static String limit(final String name) {
        return name.length() > MAX_LENGTH ? name.substring(0, MAX_LENGTH) + "..." : name;
    }

    /** "visibility of" for ExpectedConditions.visibilityOf(...). */
    private static String getKind(final Object condition) {
        final Method method = condition.getClass().getEnclosingMethod();
        if (method != null)
            return method.getName().replaceAll("([A-Z])", " $1").toLowerCase();
        final String className = condition.getClass().getName().replaceFirst("[$/].*$", "");
        return "condition in " + className.substring(className.lastIndexOf('.') + 1);
    }

    /**
     * Finds the page factory elements (@FindBy) a condition waits for. The description of such a condition must not be
     * asked for: toString() of the element looks it up in the browser, which takes the whole implicit wait when the
     * element is not there.
     */
    private static void findLazyElements(final Object value, final List<String> locators, final int depth) {
        if (value == null || depth > 4)
            return;
        if (Proxy.isProxyClass(value.getClass())) {
            locators.add(getLocator(value));
            return;
        }
        if (value instanceof Object[]) {
            for (final Object item : Arrays.asList((Object[]) value))
                findLazyElements(item, locators, depth + 1);
            return;
        }
        if (value instanceof Collection) {
            if (value.getClass().getName().startsWith("java.util."))
                for (final Object item : new ArrayList<>((Collection<?>) value))
                    findLazyElements(item, locators, depth + 1);
            return;
        }
        if (!(value instanceof Function))   // conditions are functions
            return;
        for (Class<?> type = value.getClass(); type != null && type != Object.class; type = type.getSuperclass())
            for (final Field field : type.getDeclaredFields())
                if (!Modifier.isStatic(field.getModifiers()) && !field.getType().isPrimitive())
                    findLazyElements(read(field, value), locators, depth + 1);
    }

    private static String getLocator(final Object element) {
        try {
            final Object handler = Proxy.getInvocationHandler(element);
            final String locator = String.valueOf(read(handler.getClass().getDeclaredField("locator"), handler));
            final Matcher matcher = LOCATOR.matcher(locator);
            if (matcher.matches())
                return matcher.group(1);
        }
        catch (Throwable ignore) { }    // not an element of Selenium's own page factory
        return "element";
    }

    private static Object read(final Field field, final Object owner) {
        try {
            field.setAccessible(true);
            return field.get(owner);
        }
        catch (Throwable e) {
            return null;
        }
    }

    /** Reduces the description of an element to its locators: the session id in it is another one in every run. */
    private static String removeSessions(final String text) {
        final StringBuilder result = new StringBuilder();
        int pos = 0;
        final Matcher start = ELEMENT_START.matcher(text);
        while (start.find(pos)) {
            int depth = 0;
            int end = start.start();
            for (; end < text.length(); end++) {
                final char c = text.charAt(end);
                if (c == '[')
                    depth++;
                else if (c == ']' && --depth == 0)
                    break;
            }
            if (end == text.length())   // not the expected form: leave the rest as it is
                break;
            result.append(text, pos, start.start())
                    .append(text.substring(start.end(), end).replace("]] -> ", " -> "));
            pos = end + 1;
        }
        return result.append(text.substring(pos)).toString();
    }

    /** "timeout 30 s", or null when it is not known. */
    static String getTimeout(final Object wait) {
        if (!(wait instanceof FluentWait))
            return null;
        try {
            final Field field = FluentWait.class.getDeclaredField("timeout");   // there is no getter
            field.setAccessible(true);
            final Object value = field.get(wait);
            if (!(value instanceof Duration))
                return null;
            final long ms = ((Duration) value).toMillis();
            return ms % 1000 == 0 ? "timeout " + ms / 1000 + " s" : "timeout " + ms + " ms";
        }
        catch (Throwable e) {
            return null;
        }
    }
}
