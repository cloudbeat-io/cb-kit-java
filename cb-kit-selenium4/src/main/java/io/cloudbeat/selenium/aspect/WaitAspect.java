package io.cloudbeat.selenium.aspect;

import io.cloudbeat.common.CbTestContext;
import io.cloudbeat.common.reporter.model.StepResult;
import io.cloudbeat.common.wrapper.webdriver.WaitScope;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.annotation.*;

import java.util.Collections;

/** Reports explicit waits (WebDriverWait / FluentWait) of a running test as steps, with their timeout. */
@Aspect
public class WaitAspect {
    static CbTestContext ctx = CbTestContext.getInstance();

    private final ThreadLocal<StepResult> currentStep = new ThreadLocal<>();

    // The call is woven, not the method, so that it also works when only the project's own classes are woven.
    // The waits inside Selenium and Appium (page factories) are not the test's own.
    // No @Around here: it makes the weaver define classes at run time, which Java 16+ only allows with --add-opens.
    // The wildcard is on purpose, see SleepAspect.
    @Pointcut("call(* org.openqa.selenium.support.ui.Wait*+.until(..))"
            + " && !within(org.openqa.selenium..*) && !within(io.appium..*) && !within(io.cloudbeat.selenium..*)")
    public void waitCall() {
        //pointcut body, should be empty
    }

    @Before("waitCall()")
    public void waitStart(final JoinPoint joinPoint) {
        // a wait inside the condition of another wait is part of that wait
        if (!WaitScope.enter())
            return;
        currentStep.remove();
        try {
            if (!ctx.isActive() || ctx.getReporter() == null)
                return;
            final Object[] args = joinPoint.getArgs();
            final StepResult step = ctx.getReporter().startStep(
                    WaitDescriber.getStepName(args != null && args.length > 0 ? args[0] : null));
            if (step == null)
                return;
            step.doNotFailParent();
            currentStep.set(step);
            final String timeout = WaitDescriber.getTimeout(joinPoint.getTarget());
            if (timeout != null)
                step.setArgs(Collections.singletonList(timeout));
        }
        catch (Throwable ignore) { }    // reporting must never break the test
    }

    @AfterReturning("waitCall()")
    public void waitEnd() {
        endStep(null);
    }

    @AfterThrowing(value = "waitCall()", throwing = "throwable")
    public void waitFailed(final Throwable throwable) {
        endStep(throwable);
    }

    private void endStep(final Throwable throwable) {
        if (!WaitScope.exit())
            return;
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
}
