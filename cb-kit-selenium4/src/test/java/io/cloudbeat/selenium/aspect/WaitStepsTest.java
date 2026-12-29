package io.cloudbeat.selenium.aspect;

import io.cloudbeat.common.reporter.model.CaseResult;
import io.cloudbeat.common.reporter.model.StepResult;
import io.cloudbeat.common.reporter.model.TestStatus;
import io.cloudbeat.common.wrapper.webdriver.WaitScope;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
import org.openqa.selenium.SearchContext;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.FindBy;
import org.openqa.selenium.support.PageFactory;
import org.openqa.selenium.support.pagefactory.DefaultElementLocatorFactory;
import org.openqa.selenium.support.ui.ExpectedCondition;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.FluentWait;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WaitStepsTest {
    private static Object described(final String text) {
        return new Object() {
            @Override
            public String toString() { return text; }
        };
    }

    @Test
    void namesConditionsByTheirLocator() {
        assertEquals("Wait for visibility of element located by id: welcome",
                WaitDescriber.getStepName(ExpectedConditions.visibilityOfElementLocated(By.id("welcome"))));
        assertEquals("Wait for presence of element located by cssSelector: a[href='x']",
                WaitDescriber.getStepName(ExpectedConditions.presenceOfElementLocated(By.cssSelector("a[href='x']"))));
    }

    @Test
    void leavesOutTheStateOfTheLastAttempt() {
        assertEquals("Wait for title to be \"Home\"", WaitDescriber.getStepName(ExpectedConditions.titleIs("Home")));
    }

    @Test
    void leavesOutSessionIds() {
        assertEquals("Wait for visibility of id: go", WaitDescriber.getStepName(described(
                "visibility of [[ChromeDriver: chrome on linux (5c5c9387)] -> id: go]")));
        assertEquals("Wait for visibility of id: box -> css selector: a[href='x']", WaitDescriber.getStepName(described(
                "visibility of Decorated {[[[[RemoteWebDriver: chrome on linux (5c5c9387)] -> id: box]] -> css selector: a[href='x']]}")));
        assertEquals("Wait for text ('5') to be present in element css selector: a[x='1'] -> id: b", WaitDescriber.getStepName(described(
                "text ('5') to be present in element [[[[ChromeDriver: chrome on mac (ab)] -> css selector: a[x='1']]] -> id: b]")));
    }

    @Test
    void namesLambdasByTheirClass() {
        final ExpectedCondition<Boolean> lambda = driver -> true;
        assertEquals("Wait for condition in WaitStepsTest", WaitDescriber.getStepName(lambda));
        assertEquals("Wait for condition", WaitDescriber.getStepName(null));
    }

    @Test
    void leavesOutObjectIds() {
        final ExpectedCondition<Boolean> lambda = driver -> true;
        final String name = WaitDescriber.getStepName(ExpectedConditions.and(lambda, ExpectedConditions.titleIs("Home")));
        assertTrue(name.contains("condition in WaitStepsTest"), name);
        assertFalse(name.contains("@") || name.contains("Lambda"), name);
        assertEquals("Wait for visibility of Dialog", WaitDescriber.getStepName(described("visibility of org.acme.Dialog$x@1f2e3d")));
        assertEquals("Wait for text ('a.b@cafe.com') to be present", WaitDescriber.getStepName(described("text ('a.b@cafe.com') to be present")));
        assertEquals("Wait for visibility of id: go", WaitDescriber.getStepName(described("visibility of Decorated {Decorated {id: go}}")));
    }

    static class Page {
        @FindBy(id = "go") WebElement go;
        @FindBy(css = "li") List<WebElement> items;
    }

    @Test
    void doesNotLookUpPageFactoryElements() {
        final Page page = new Page();
        PageFactory.initElements(new DefaultElementLocatorFactory(new SearchContext() {
            @Override
            public List<WebElement> findElements(final By by) { throw new AssertionError("lookup of " + by); }
            @Override
            public WebElement findElement(final By by) { throw new AssertionError("lookup of " + by); }
        }), page);
        assertEquals("Wait for visibility of id: go", WaitDescriber.getStepName(ExpectedConditions.visibilityOf(page.go)));
        assertEquals("Wait for element to be clickable id: go", WaitDescriber.getStepName(ExpectedConditions.elementToBeClickable(page.go)));
        assertEquals("Wait for visibility of all elements css selector: li".replace("css selector", "cssSelector"),
                WaitDescriber.getStepName(ExpectedConditions.visibilityOfAllElements(page.items)));
        assertEquals("Wait for not id: go", WaitDescriber.getStepName(ExpectedConditions.not(ExpectedConditions.visibilityOf(page.go))));
        final ExpectedCondition<Boolean> lambda = driver -> page.go.isDisplayed();
        assertEquals("Wait for condition in WaitStepsTest", WaitDescriber.getStepName(lambda));
        final WebElement go = page.go;
        final ExpectedCondition<Boolean> capturing = driver -> go.isDisplayed();
        assertEquals("Wait for condition in WaitStepsTest id: go", WaitDescriber.getStepName(capturing));
    }

    @Test
    void readsTheTimeout() {
        assertEquals("timeout 30 s", WaitDescriber.getTimeout(new FluentWait<>("").withTimeout(Duration.ofSeconds(30))));
        assertEquals("timeout 1500 ms", WaitDescriber.getTimeout(new FluentWait<>("").withTimeout(Duration.ofMillis(1500))));
        assertNull(WaitDescriber.getTimeout("not a wait"));
    }

    @Test
    void caughtFailureOfAWaitDoesNotFailTheTest() {
        final CaseResult test = new CaseResult("test");
        final StepResult parent = test.addNewStep("Page is open");
        final StepResult wait = parent.addNewSubStep("Wait for something");
        wait.doNotFailParent();
        wait.end(new RuntimeException("timed out"));
        parent.end();
        test.end();
        assertEquals(TestStatus.PASSED, test.getStatus());
        assertNotNull(wait.getFailure());

        final CaseResult failed = new CaseResult("test");
        failed.addNewStep("Click").end(new RuntimeException("no such element"));
        failed.end();
        assertEquals(TestStatus.FAILED, failed.getStatus());
    }

    @Test
    void knowsWhenAWaitIsOpen() {
        assertFalse(WaitScope.isActive());
        assertTrue(WaitScope.enter());
        assertFalse(WaitScope.enter());
        assertFalse(WaitScope.exit());
        assertTrue(WaitScope.isReported());
        assertTrue(WaitScope.exit());
        assertFalse(WaitScope.isReported());
        // without AspectJ
        final Boolean insideWait = new FluentWait<>("").until(x -> WaitScope.isActive() && !WaitScope.isReported());
        assertTrue(insideWait);
    }
}
