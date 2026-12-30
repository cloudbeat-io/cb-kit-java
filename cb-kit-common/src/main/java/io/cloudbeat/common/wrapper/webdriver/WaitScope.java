package io.cloudbeat.common.wrapper.webdriver;

/**
 * Tells whether the current thread is inside an explicit wait (WebDriverWait / FluentWait). A wait asks the browser
 * the same thing again and again, and errors such as "no such element" are a normal part of it.
 */
public final class WaitScope {
    private static final String FLUENT_WAIT_CLASS = "org.openqa.selenium.support.ui.FluentWait";
    /** How many waits that are reported as steps are open; more than one when a condition waits itself. */
    private static final ThreadLocal<Integer> DEPTH = new ThreadLocal<>();

    private WaitScope() { }

    /** Returns true for the outermost wait. Every call needs a matching {@link #exit()}. */
    public static boolean enter() {
        final Integer depth = DEPTH.get();
        DEPTH.set(depth == null ? 1 : depth + 1);
        return depth == null;
    }

    /** Returns true when this ended the outermost wait. */
    public static boolean exit() {
        final Integer depth = DEPTH.get();
        if (depth != null && depth > 1) {
            DEPTH.set(depth - 1);
            return false;
        }
        DEPTH.remove();
        return true;
    }

    /** Inside a wait that has its own step. Only the case when AspectJ is active. */
    public static boolean isReported() {
        return DEPTH.get() != null;
    }

    /** Inside any wait, also when AspectJ is not active and the wait has no step. */
    public static boolean isActive() {
        if (isReported())
            return true;
        for (final StackTraceElement frame : Thread.currentThread().getStackTrace())
            if (FLUENT_WAIT_CLASS.equals(frame.getClassName()) && "until".equals(frame.getMethodName()))
                return true;
        return false;
    }
}
