package io.cloudbeat.selenium;

import io.cloudbeat.common.config.CbConfig;
import io.cloudbeat.common.reporter.CbTestReporter;
import io.cloudbeat.common.reporter.model.CaseResult;
import io.cloudbeat.common.reporter.model.StepResult;
import io.cloudbeat.common.reporter.model.TestStatus;
import io.cloudbeat.common.wrapper.webdriver.AbstractWebDriver;
import io.cloudbeat.common.wrapper.webdriver.WebDriverEventHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.ElementClickInterceptedException;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.*;

/** A test may expect a WebDriver command to fail and catch the error: that alone does not make the test failed. */
class CaughtWebDriverErrorTest {
    private static final RuntimeException COVERED = new ElementClickInterceptedException("covered by the dialog");

    private CbTestReporter reporter;
    private WebDriverEventHandler driver;
    private CaseResult test;

    @BeforeEach
    void startTest() {
        reporter = new CbTestReporter(new CbConfig());
        reporter.startInstance();
        reporter.startSuite("Suite", "Suite");
        test = reporter.startCase("test", "Suite#test");
        driver = new WebDriverEventHandler(reporter, (AbstractWebDriver) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class[] { AbstractWebDriver.class },
                (proxy, method, args) -> method.getReturnType() == boolean.class ? false : null));
    }

    private void failingClick() {
        driver.beforeClickOn(null);
        driver.onException(COVERED, false, false);
    }

    @Test
    void caughtErrorDoesNotFailTheTest() {
        failingClick();
        reporter.endCase(test, null, null);

        assertEquals(TestStatus.PASSED, test.getStatus());
        assertNotNull(test.getSteps().get(0).getFailure());     // still shown on the step
    }

    @Test
    void caughtErrorDoesNotFailTheStepAroundIt() {
        reporter.step("Dialog covers the button", this::failingClick);
        reporter.endCase(test, null, null);

        // a failed step around it would fail the test
        assertEquals(TestStatus.PASSED, test.getStatus());
    }

    @Test
    void errorThatIsNotCaughtFailsTheStepAndTheTest() {
        final RuntimeException thrown = assertThrows(RuntimeException.class, () -> reporter.step("Save", () -> {
            failingClick();
            throw COVERED;
        }));
        reporter.endCase(test, TestStatus.FAILED, thrown);

        assertNotNull(test.getSteps().get(0).getFailure());
        assertEquals(TestStatus.FAILED, test.getStatus());
    }

    @Test
    void stepTheTestItselfMarksAsFailedStillFailsTheTest() {
        final StepResult step = reporter.startStep("Check the total");
        reporter.failStep(step.getId(), new AssertionError("wrong total"));
        reporter.endCase(test, null, null);

        assertEquals(TestStatus.FAILED, test.getStatus());
    }
}
