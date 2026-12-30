package io.cloudbeat.common.aspect;

import io.cloudbeat.common.CbTestContext;
import io.cloudbeat.common.reporter.model.StepResult;
import io.cloudbeat.common.wrapper.webdriver.WaitScope;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.annotation.*;

import java.time.Duration;
import java.util.Collections;
import java.util.concurrent.TimeUnit;

/** Reports explicit sleeps (Thread.sleep, TimeUnit.sleep) of a running test as steps. */
@Aspect
public class SleepAspect {
    /** Shorter sleeps are not reported: they would fill the step list, e.g. in hand-written polling loops. */
    static final long MIN_REPORTED_MS = 500;

    static CbTestContext ctx = CbTestContext.getInstance();

    private final ThreadLocal<StepResult> currentStep = new ThreadLocal<>();

    // The call is woven, not the method: JDK classes cannot be woven. Selenium's own sleeps are part of its waits.
    // No @Around here: it makes the weaver define classes at run time, which Java 16+ only allows with --add-opens.
    // The wildcards are on purpose: with an exact type the weaver compares the type of every call it sees with it, and
    // prints an error for each class that is not on the class path (optional dependencies of the project's libraries).
    @Pointcut("(call(void java.lang.Thread*.sleep(..)) || call(void java.util.concurrent.TimeUnit*.sleep(long)))"
            + " && !within(org.openqa.selenium..*) && !within(io.appium..*)"
            + " && !within(io.cloudbeat.common..*) && !within(io.cloudbeat.selenium..*)")
    public void sleepCall() {
        //pointcut body, should be empty
    }

    @Before("sleepCall()")
    public void sleepStart(final JoinPoint joinPoint) {
        currentStep.remove();
        try {
            if (!ctx.isActive() || ctx.getReporter() == null || WaitScope.isReported())
                return;
            final long ms = getSleepMs(joinPoint.getTarget(), joinPoint.getArgs());
            if (ms < MIN_REPORTED_MS)
                return;
            // the length is an argument and not part of the name, so that the step is the same one in every run
            final StepResult step = ctx.getReporter().startStep(
                    joinPoint.getTarget() instanceof TimeUnit ? "TimeUnit.sleep" : "Thread.sleep");
            if (step == null)
                return;
            step.doNotFailParent();
            step.setArgs(Collections.singletonList(ms + " ms"));
            currentStep.set(step);
        }
        catch (Throwable ignore) { }    // reporting must never break the test
    }

    @AfterReturning("sleepCall()")
    public void sleepEnd() {
        endStep(null);
    }

    @AfterThrowing(value = "sleepCall()", throwing = "throwable")
    public void sleepInterrupted(final Throwable throwable) {
        endStep(throwable);
    }

    private void endStep(final Throwable throwable) {
        final StepResult step = currentStep.get();
        if (step == null)
            return;
        currentStep.remove();
        try {
            if (throwable == null)
                ctx.getReporter().passStep(step.getId());
            else
                ctx.getReporter().failStep(step.getId(), throwable);
        }
        catch (Throwable ignore) { }
    }

    static long getSleepMs(final Object target, final Object[] args) {
        if (args == null || args.length == 0)
            return 0;
        if (args[0] instanceof Duration)    // Thread.sleep(Duration), Java 19+
            return ((Duration) args[0]).toMillis();
        if (!(args[0] instanceof Number))
            return 0;
        final long value = ((Number) args[0]).longValue();
        return target instanceof TimeUnit ? ((TimeUnit) target).toMillis(value) : value;
    }
}
