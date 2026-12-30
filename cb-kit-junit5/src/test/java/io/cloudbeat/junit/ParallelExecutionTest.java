package io.cloudbeat.junit;

import io.cloudbeat.common.reporter.model.CaseResult;
import io.cloudbeat.common.reporter.model.StepResult;
import io.cloudbeat.common.reporter.model.SuiteResult;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;

import java.util.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** Runs sample classes with JUnit's parallel execution and checks that everything is reported where it belongs. */
class ParallelExecutionTest {
    private static final List<Class<?>> SAMPLES = Arrays.asList(
            A.class, B.class, C.class, D.class, E.class, F.class, G.class, H.class);

    @RepeatedTest(10)
    void classesInParallel() {
        runAndCheck("same_thread");
    }

    @RepeatedTest(10)
    void methodsInParallel() {
        runAndCheck("concurrent");
    }

    private static void runAndCheck(final String methods) {
        CbJunitExtension.ctx.getReporter().startInstance();
        final List<SuiteResult> all = CbJunitExtension.ctx.getReporter().getResult().getSuites();
        all.clear();
        final LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(SAMPLES.stream().map(DiscoverySelectors::selectClass).collect(Collectors.toList()))
                .configurationParameter("junit.jupiter.conditions.deactivate", "org.junit.*DisabledCondition")
                .configurationParameter("junit.jupiter.execution.parallel.enabled", "true")
                .configurationParameter("junit.jupiter.execution.parallel.mode.default", methods)
                .configurationParameter("junit.jupiter.execution.parallel.mode.classes.default", "concurrent")
                .configurationParameter("junit.jupiter.execution.parallel.config.strategy", "fixed")
                .configurationParameter("junit.jupiter.execution.parallel.config.fixed.parallelism", "8")
                .build();
        final SummaryGeneratingListener summary = new SummaryGeneratingListener();
        LauncherFactory.create().execute(request, summary);

        assertEquals(SAMPLES.size() * 4, summary.getSummary().getTestsSucceededCount(), "the kit must not break the tests");
        assertEquals(SAMPLES.stream().map(Class::getName).collect(Collectors.toSet()),
                all.stream().map(SuiteResult::getFqn).collect(Collectors.toSet()));
        assertEquals(SAMPLES.size(), all.size());
        for (final SuiteResult suite : all) {
            assertNotNull(suite.getEndTime(), suite.getFqn());
            assertEquals(Arrays.asList("start", "finish"), names(suite.getHooks()), suite.getFqn());
            assertEquals(new TreeSet<>(Arrays.asList("t1", "t2", "t3", "t4")),
                    suite.getCases().stream().map(CaseResult::getName).collect(Collectors.toCollection(TreeSet::new)), suite.getFqn());
            assertEquals(4, suite.getCases().size(), suite.getFqn());
            for (final CaseResult test : suite.getCases()) {
                final String name = suite.getFqn() + "#" + test.getName();
                assertEquals(name, test.getFqn());
                assertEquals(Arrays.asList(name + " 1", name + " 2"), names(test.getSteps()));
            }
        }
    }

    private static List<String> names(final List<StepResult> steps) {
        return steps.stream().map(StepResult::getName).collect(Collectors.toList());
    }

    @Disabled("samples, run by the tests above")
    @ExtendWith(CbJunitExtension.class)
    abstract static class Sample {
        @BeforeAll static void start() { pause(); }
        @AfterAll static void finish() { pause(); }
        @Test void t1() { steps("t1"); }
        @Test void t2() { steps("t2"); }
        @Test void t3() { steps("t3"); }
        @Test void t4() { steps("t4"); }

        private void steps(final String test) {
            for (int i = 1; i <= 2; i++)
                CbJunitExtension.step(getClass().getName() + "#" + test + " " + i, Sample::pause);
        }

        private static void pause() {
            try { Thread.sleep(2); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }
    @Disabled static class A extends Sample { }
    @Disabled static class B extends Sample { }
    @Disabled static class C extends Sample { }
    @Disabled static class D extends Sample { }
    @Disabled static class E extends Sample { }
    @Disabled static class F extends Sample { }
    @Disabled static class G extends Sample { }
    @Disabled static class H extends Sample { }
}
