package io.cloudbeat.common.reporter;

import io.cloudbeat.common.client.CbClientException;
import io.cloudbeat.common.client.CbApiHttpClient;
import io.cloudbeat.common.client.CbGatewayHttpClient;
import io.cloudbeat.common.client.api.GatewayApi;
import io.cloudbeat.common.client.api.RuntimeApi;
import io.cloudbeat.common.client.dto.CaseStatusUpdateRequest;
import io.cloudbeat.common.client.dto.RunStatusEnum;
import io.cloudbeat.common.client.dto.SuiteStatusUpdateRequest;
import io.cloudbeat.common.config.CbConfig;
import io.cloudbeat.common.CbTestContext;
import io.cloudbeat.common.har.model.HarLog;
import io.cloudbeat.common.helper.AttachmentHelper;
import io.cloudbeat.common.helper.AutomationInfoHelper;
import io.cloudbeat.common.wrapper.webdriver.AbstractWebDriver;
import io.cloudbeat.common.model.runtime.NewInstanceOptions;
import io.cloudbeat.common.model.runtime.NewRunOptions;
import io.cloudbeat.common.reporter.model.*;
import io.cloudbeat.common.reporter.model.extra.hook.HookType;
import io.cloudbeat.common.writer.ResultWriter;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.SystemUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class CbTestReporter {
    //private static final Logger LOGGER = LoggerFactory.getLogger(CbTestReporter.class);
    /** The instance endInstance() ended, kept for reopenInstance(). */
    private Instance endedInstance;
    private final static String TEST_RESULTS_FILENAME = ".CB_TEST_RESULTS.json";
    private final String language = "java";

    private CbApiHttpClient cbApiClient;
    private CbGatewayHttpClient cbGatewayClient;
    private Optional<RuntimeApi> runtimeApi = Optional.empty();
    private Optional<GatewayApi> gatewayApi = Optional.empty();
    private CbConfig config;
    private Instance instance;
    private String frameworkName;
    private String frameworkVersion;
    private String runnerName;
    private TestResult result;
    private boolean alreadyTriedToStartInstance = false;
    // local thread safe
    private final ThreadLocal<CaseResult> lastCaseResult = new ThreadLocal();
    private final ThreadLocal<SuiteResult> lastSuiteResult = new ThreadLocal();
    private final ThreadLocal<Deque<StepResult>> startedStepsQueue = ThreadLocal.withInitial(ConcurrentLinkedDeque::new);
    private final ThreadLocal<String> lastScreenshotOnException = new ThreadLocal();
    /** Takes the screenshot when a failure is reported; see {@link #setScreenshotSupplierOnException}. */
    private final ThreadLocal<Supplier<String>> screenshotSupplierOnException = new ThreadLocal<>();

    /** Set when the browser quits before the test ends. */
    private final ThreadLocal<HarLog> networkTrafficBeforeQuit = new ThreadLocal<>();

    public CbTestReporter(CbConfig config) {
        this.config = config;
        // if the test is running on user's server, then use the standard CB API
        if (config != null && StringUtils.isNotEmpty(config.getApiToken())) {
            try {
                this.cbApiClient = new CbApiHttpClient(config.getApiToken(), config.getApiEndpointUrl());
            } catch (CbClientException e) {
                // ignore client initialization error - isStarted will be false in that case
                return;
            }
            runtimeApi = Optional.ofNullable(cbApiClient.getRuntimeApi());
        }
        // if the test is running in CB runner, then use Gateway API
        if (config != null && StringUtils.isNotEmpty(config.getGatewayToken())) {
            try {
                this.cbGatewayClient = new CbGatewayHttpClient(config.getGatewayUrl(), config.getGatewayToken());
            }
            catch (Throwable e) {   // CbClientException
                // ignore client initialization error - isStarted will be false in that case
                System.out.println(e.toString());
                return;
            }
            gatewayApi = Optional.ofNullable(cbGatewayClient.getGatewayApi());
        }
    }

    public Optional<Instance> getInstance() {
        if (instance == null)
            return Optional.empty();
        return Optional.of(instance);
    }

    public boolean isStarted() {
        return config != null && /*this.cbClient != null &&*/ instance != null && result != null;
    }

    public void setFramework(final String frameworkName) {
        this.setFramework(frameworkName, null);
    }

    public void setFramework(final String frameworkName, final String frameworkVersion) {
        this.frameworkName = frameworkName;
        this.frameworkVersion = frameworkVersion;
        if (result != null && !result.getMetaData().containsKey("framework.name")) {
            result.addAttribute("framework.name", frameworkName);
            result.addAttribute("framework.version", frameworkVersion);
        }
    }

    public void setRunnerName(final String name) {
        this.runnerName = name;
    }

    public String getRunnerName() {
        return runnerName;
    }
    public SuiteResult getSuiteResult(final String fqn) {
        return result.lastSuite(fqn).orElse(null);
    }

    public TestResult getResult() {
        return  result;
    }

    public synchronized void startInstance() {
        // ignore this call if instance has been already initialized
        if (instance != null || alreadyTriedToStartInstance)
            return;
        // "alreadyTriedToStartInstance" helps us to ensure that we run the below code only once
        alreadyTriedToStartInstance = true;
        final String runId;
        final String instanceId;
        try {
            // create new run if run id was not specified, or update the existing run status
            if (config.getRunId() == null && runtimeApi.isPresent()) {
                runId = runtimeApi.get().newRun(
                        new NewRunOptions(config.getProjectId(), config.getRunGroup(), RunStatus.RUNNING));
            }
            else if (config.getRunId() != null) {
                runId = config.getRunId();
                if (runtimeApi.isPresent())
                    runtimeApi.get().updateRunStatus(runId, RunStatus.RUNNING);
            }
            else
                runId = null;
            // create new instance if instance id was not specified, or update the existing instance status
            if (config.getInstanceId() == null && runtimeApi.isPresent() && runId != null) {
                instanceId = runtimeApi.get().newInstance(runId, new NewInstanceOptions(RunStatus.RUNNING)); //, config.getMetadata());
            }
            else if (config.getInstanceId() != null) {
                instanceId = config.getInstanceId();
                if (runtimeApi.isPresent())
                    runtimeApi.get().updateInstanceStatus(runId, instanceId, RunStatus.RUNNING);
            }
            else
                instanceId = null;
        } catch (CbClientException e) {
            return;
        }
        // create instance object
        instance = new Instance(runId, instanceId, config.getCapabilities());
        instance.setStatus(RunStatus.RUNNING);
        result = new TestResult(instance.getRunId(), instance.getId(), config.getCapabilities(), config.getOptions(), config.getMetadata(), config.getEnvironmentVariables());
        // add system attributes (e.g. agent information)
        addSystemAttributes();
        // add framework details, if provided by framework implementation
        if (frameworkName != null)
            result.addAttribute("framework.name", frameworkName);
        if (frameworkVersion != null)
            result.addAttribute("framework.version", frameworkVersion);
    }

    public synchronized void endInstance() {
        if (instance == null)
            return;
        result.end();
        instance.setStatus(RunStatus.FINISHED);
        try {
            if (config.isRunningInCb()) {
                if (runtimeApi.isPresent())
                    runtimeApi.get().updateInstanceStatus(instance.getRunId(), instance.getId(), RunStatus.FINISHED);
                ResultWriter.writeResult(result, TEST_RESULTS_FILENAME);
            }
            else {
                ResultWriter.writeResult(result, TEST_RESULTS_FILENAME);
                if (runtimeApi.isPresent())
                    runtimeApi.get().endInstance(instance.getRunId(), instance.getId(), result);
            }
        } catch (CbClientException e) {}
        endedInstance = instance;
        instance = null;
    }

    /**
     * Continues the ended instance when the test framework starts another execution in the same JVM (e.g. Surefire /
     * Failsafe re-running failed tests with rerunFailingTestsCount after the main run): its results are added to the
     * same result and the results file is written again when it ends. Only for runs started by CloudBeat, where the
     * runner reads the results file after the process exits; returns false when there is nothing to continue.
     */
    public synchronized boolean reopenInstance() {
        if (instance != null)
            return true;
        if (endedInstance == null || result == null || !config.isRunningInCb())
            return false;
        instance = endedInstance;
        endedInstance = null;
        instance.setStatus(RunStatus.RUNNING);
        return true;
    }

    public SuiteResult startSuite(final String name, final String fqn) {
        final SuiteResult newSuite = result.addNewSuite(name);
        newSuite.setFqn(fqn);
        // make sure we clean up previous case and started steps
        lastCaseResult.remove();
        startedStepsQueue.remove();
        lastScreenshotOnException.remove();
        lastSuiteResult.set(newSuite);
        reportRuntimeSuiteStatus(newSuite, RunStatusEnum.RUNNING);
        return newSuite;
    }

    public SuiteResult startSuite(final String name, final Consumer<SuiteResult> updateFunc) {
        final SuiteResult newSuite = result.addNewSuite(name);
        // make sure we clean up previous case and started steps
        lastCaseResult.remove();
        startedStepsQueue.remove();
        lastSuiteResult.set(newSuite);
        updateFunc.accept(newSuite);
        return newSuite;
    }

    /**
     * Makes the run's suite with this FQN the current one of this thread. The current suite is kept per thread, but
     * with parallel execution the tests and the end of a class may run on other threads than its start.
     */
    public void useSuite(final String fqn) {
        if (result == null || fqn == null)
            return;
        final SuiteResult current = lastSuiteResult.get();
        if (current == null || !fqn.equals(current.getFqn()))
            result.lastSuite(fqn).ifPresent(lastSuiteResult::set);
    }

    public SuiteResult endSuite(String fqn) {
        final SuiteResult startedSuite;
        if (lastSuiteResult.get() != null)
            startedSuite = lastSuiteResult.get();
        else
            startedSuite = result.getSuites().stream()
                .filter(
                    suiteResult -> suiteResult.getFqn().equals(fqn)
                ).findFirst().orElse(null);

        if (startedSuite == null || !startedSuite.getFqn().equals(fqn))
            return null;
        startedSuite.end();
        reportRuntimeSuiteStatus(startedSuite, RunStatusEnum.FINISHED);
        return startedSuite;
    }

    public SuiteResult endStartedSuite() {
        if (lastSuiteResult.get() == null)
            return null;
        SuiteResult startedSuite = lastSuiteResult.get();
        startedSuite.end();
        reportRuntimeSuiteStatus(startedSuite, RunStatusEnum.FINISHED);
        return startedSuite;
    }

    public CaseResult startCase(final String name, final String fqn) {
        return startCase(name, fqn, null);
    }

    public CaseResult startCase(final String name, final String fqn, final String displayName) {
        SuiteResult startedSuite = lastSuiteResult.get();
        if (startedSuite == null) {
            if (result.getSuites().size() > 0)
                startedSuite = result.getSuites().get(0);
            else
                return  null;
        }
        // the next attempt of a test the framework retries: continue the same result (see CaseResult.restartForRerun)
        CaseResult retried = findRetriedCase(fqn);
        CaseResult newCase;
        if (retried != null) {
            retried.restartForRerun();
            newCase = retried;
        }
        else {
            newCase = startedSuite.addNewCaseResult(name);
            newCase.setFqn(fqn);
        }
        // must be set before reportRuntimeCaseStatus below, which reads getDisplayName() - setting
        // it after startCase returns (as callers used to do) means the first "Running" status
        // ping always goes out with a null displayName, so the live status screen falls back to
        // showing the raw method name instead, even though it later gets it right
        if (displayName != null)
            newCase.setDisplayName(displayName);
        startedStepsQueue.remove();
        screenshotSupplierOnException.remove();
        networkTrafficBeforeQuit.remove();
        lastCaseResult.set(newCase);
        reportCaseStatus(newCase, Optional.empty(), null);
        reportRuntimeCaseStatus(newCase, startedSuite, RunStatusEnum.RUNNING);

        return newCase;
    }

    /** The newest case of the run with this FQN that was marked as retried, or null. */
    private CaseResult findRetriedCase(final String fqn) {
        if (fqn == null || result == null)
            return null;
        final List<SuiteResult> suites = result.getSuites();
        for (int s = suites.size() - 1; s >= 0; s--) {
            final List<CaseResult> cases = suites.get(s).getCases();
            for (int c = cases.size() - 1; c >= 0; c--)
                if (fqn.equals(cases.get(c).getFqn()) && cases.get(c).isRetried())
                    return cases.get(c);
        }
        return null;
    }

    /**
     * Marks the case as an attempt the test framework will run again: the next {@code startCase} with the same FQN
     * continues this result instead of adding a new one.
     */
    public void markCaseRetried(final CaseResult caseResult) {
        if (caseResult != null)
            caseResult.markRetried();
    }

    /** Starts a suite, or continues the run's suite with the same FQN (a class started again, e.g. to re-run failed tests). */
    public synchronized SuiteResult startOrResumeSuite(final String name, final String fqn) {
        final SuiteResult existing = fqn == null ? null : result.getSuites().stream()
                .filter(suiteResult -> fqn.equals(suiteResult.getFqn())).findFirst().orElse(null);
        if (existing == null)
            return startSuite(name, fqn);
        lastCaseResult.remove();
        startedStepsQueue.remove();
        lastScreenshotOnException.remove();
        lastSuiteResult.set(existing);
        reportRuntimeSuiteStatus(existing, RunStatusEnum.RUNNING);
        return existing;
    }

    public void endCase(final String caseFqn) {
        endCase(caseFqn, null, null);
    }
    public void endCase(final String caseFqn, final Throwable throwable) {
        endCase(caseFqn, null, throwable);
    }
    public CaseResult endCase(final String caseFqn, final TestStatus status, final Throwable throwable) {
        final CaseResult startedCase;
        if (lastCaseResult.get() != null)
            startedCase = lastCaseResult.get();
        else if (lastSuiteResult.get() != null)
            startedCase = lastSuiteResult.get().getCases().stream()
                    .filter(
                            caseResult -> caseResult.getFqn().equals(caseFqn)
                    ).findFirst().orElse(null);
        else
            return null;

        if (startedCase == null || !startedCase.getFqn().equals(caseFqn))
            return null;

        return endCase(startedCase, status, throwable);
    }
    public CaseResult endCase(final CaseResult startedCase, final TestStatus status, final Throwable throwable) {
        if (startedCase == null)
            return null;
        // endCase might be called twice for the same test case result,
        // so make sure we do not update the status and report it back to CB twice
        if (startedCase.getStatus() == null) {
            endStartedSteps(status, throwable);
            // a WebDriver command failure right before this exception may have auto-captured a
            // screenshot (see WebDriverEventHandler.onException -> setScreenshotOnException), but
            // that only gets consumed by a step's own end() call - if the failure surfaced
            // directly in the test method rather than inside an explicit step()/startStep() block,
            // there was never an open step to claim it, and it would otherwise be silently
            // dropped. Attach it directly to this case instead (not via the ThreadLocal-based
            // addScreenshotAttachment helper, since lastCaseResult might not be `startedCase`
            // when endCase is reached via the fqn-lookup overload).
            final String pendingScreenshot = throwable != null ? takePendingScreenshot() : null;
            if (pendingScreenshot != null) {
                Attachment screenshotAttachment = AttachmentHelper.prepareScreenshotAttachment(
                        Base64.getDecoder().decode(pendingScreenshot));
                if (screenshotAttachment != null)
                    startedCase.addAttachment(screenshotAttachment);
            }
            addAutomationInfo(startedCase);
            startedCase.end(status, throwable);
            addNetworkTraffic(startedCase);
            addLateBrowserLogs(startedCase);
            reportCaseStatus(startedCase, Optional.of(startedCase.getStatus()), throwable);
            reportRuntimeCaseStatus(startedCase, lastSuiteResult.get(), RunStatusEnum.FINISHED);
        }

        return startedCase;
    }

    /**
     * Page loads have HARs of their own. The rest of the traffic, such as the calls started by a click, is attached
     * to a failed test, because it often shows why it failed. It is read after a passed test too, so that it does
     * not end up in the next test of the same browser.
     */
    private void addNetworkTraffic(final CaseResult caseResult) {
        try {
            HarLog harLog = networkTrafficBeforeQuit.get();
            networkTrafficBeforeQuit.remove();
            final CbTestContext ctx = CbTestContext.getInstance();
            final AbstractWebDriver driver = ctx != null ? ctx.getAbstractWebDriver() : null;
            if (driver != null) {
                final HarLog rest = driver.takeRestOfNetworkTraffic();
                if (harLog == null)
                    harLog = rest;
            }
            if (caseResult.getStatus() != TestStatus.FAILED)
                return;
            final Attachment attachment = AttachmentHelper.prepareHarAttachment(harLog);
            if (attachment != null)
                caseResult.addAttachment(attachment);
        }
        catch (Throwable ignore) { }    // never fail a test because of its report
    }

    /**
     * Browser logs are read when a page load or a click has finished. Messages that come later, such as the error of a
     * call that fails after a second, are added to the test itself.
     */
    private void addLateBrowserLogs(final CaseResult caseResult) {
        final CbTestContext ctx = CbTestContext.getInstance();
        addLateBrowserLogs(caseResult, ctx != null ? ctx.getAbstractWebDriver() : null);
    }

    /** Adds the browser's console messages since the last read to the running test. */
    public void addLateBrowserLogs(final AbstractWebDriver driver) {
        final CaseResult caseResult = lastCaseResult.get();
        if (caseResult != null && caseResult.getStatus() == null)
            addLateBrowserLogs(caseResult, driver);
    }

    private void addLateBrowserLogs(final CaseResult caseResult, final AbstractWebDriver driver) {
        try {
            if (driver == null)
                return;
            final List<LogMessage> logs = new ArrayList<>();
            driver.addBrowserLogs(logs);
            logs.forEach(caseResult::addLogMessage);
        }
        catch (Throwable ignore) { }    // never fail a test because of its report
    }

    /** Some frameworks (JUnit 4) report a failure only after the test has closed its browser. */
    public void takeNetworkTrafficBeforeQuit(final AbstractWebDriver driver) {
        final CaseResult caseResult = lastCaseResult.get();
        if (caseResult != null && caseResult.getStatus() == null)
            networkTrafficBeforeQuit.set(driver.takeRestOfNetworkTraffic());
    }

    /** Records which engine the test drove (Appium or Selenium, platform, device): context entry "automation". */
    private void addAutomationInfo(CaseResult caseResult) {
        final CbTestContext ctx = CbTestContext.getInstance();
        addAutomationInfo(caseResult, ctx != null ? ctx.getAbstractWebDriver() : null);
    }

    /** Stamps the running test with this driver's engine (used when the driver quits before the test ends). */
    public void addAutomationInfo(AbstractWebDriver driver) {
        addAutomationInfo(lastCaseResult.get(), driver);
    }

    private void addAutomationInfo(CaseResult caseResult, AbstractWebDriver driver) {
        try {
            if (caseResult == null || caseResult.getStatus() != null || caseResult.getContext().containsKey("automation"))
                return;
            final Map<String, Object> info = AutomationInfoHelper.describe(driver);
            if (info != null)
                caseResult.getContext().put("automation", info);
        }
        catch (Throwable ignore) { }
    }

    private void reportCaseStatus(CaseResult startedCase, Optional<TestStatus> status, Throwable throwable) {
        if (!config.isRunningInCb())
            return;
        try {
            if (this.gatewayApi.isPresent())
                this.gatewayApi.get().updateTestCaseStatus(
                        result.getRunId(),
                        result.getInstanceId(),
                        startedCase.getId(),
                        startedCase.getFqn(),
                        startedCase.getName(),
                        status,
                        startedCase.getFailure());
            else if (this.runtimeApi.isPresent())
                this.runtimeApi.get().updateTestCaseStatus(
                        result.getRunId(),
                        result.getInstanceId(),
                        startedCase.getId(),
                        startedCase.getFqn(),
                        startedCase.getName(),
                        status,
                        startedCase.getFailure());
        } catch (CbClientException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Reports a case's status to the new Redis-backed runtime status API that feeds the live
     * progress screen. Gateway-only (this API has no public-API-key equivalent), best-effort:
     * failures are swallowed so live-status reporting can never break the actual test run.
     */
    private void reportRuntimeCaseStatus(final CaseResult caseResult, final SuiteResult parentSuite, final RunStatusEnum runStatus) {
        if (!config.isRunningInCb() || !this.gatewayApi.isPresent())
            return;
        try {
            CaseStatusUpdateRequest req = new CaseStatusUpdateRequest();
            req.setTimestamp(System.currentTimeMillis());
            req.setRunId(result.getRunId());
            req.setInstanceId(result.getInstanceId());
            req.setId(caseResult.getId());
            req.setFqn(caseResult.getFqn());
            req.setName(caseResult.getName());
            req.setDisplayName(caseResult.getDisplayName());
            if (parentSuite != null) {
                req.setParentFqn(parentSuite.getFqn());
                req.setParentId(parentSuite.getId());
                req.setParentName(parentSuite.getName());
            }
            req.setStartTime(caseResult.getStartTime());
            req.setEndTime(caseResult.getEndTime());
            req.setRunStatus(runStatus);
            req.setTestStatus(caseResult.getStatus());
            req.setFramework(frameworkName);
            req.setLanguage(language);
            this.gatewayApi.get().updateRuntimeCaseStatus(req);
        } catch (CbClientException e) {
            // best-effort - never fail the test run because live-status reporting failed
        }
    }

    /**
     * Announces a suite that will run, before it actually starts - lets the live progress screen
     * show the full picture upfront instead of only revealing suites one at a time as each one
     * happens to begin. Unlike {@link #reportRuntimeSuiteStatus}, there's no real SuiteResult yet
     * (it hasn't started), so this builds the update request directly and never touches `result`.
     */
    public void reportPendingSuite(final String name, final String fqn) {
        if (!config.isRunningInCb() || !this.gatewayApi.isPresent() || result == null)
            return;
        try {
            SuiteStatusUpdateRequest req = new SuiteStatusUpdateRequest();
            req.setTimestamp(System.currentTimeMillis());
            req.setRunId(result.getRunId());
            req.setInstanceId(result.getInstanceId());
            req.setId(UUID.randomUUID().toString());
            req.setFqn(fqn);
            req.setName(name);
            req.setRunStatus(RunStatusEnum.PENDING);
            req.setFramework(frameworkName);
            req.setLanguage(language);
            this.gatewayApi.get().updateRuntimeSuiteStatus(req);
        } catch (CbClientException e) {
            // best-effort - never fail the test run because live-status reporting failed
        }
    }

    /**
     * Announces a case that will run, before it actually starts. See {@link #reportPendingSuite}.
     */
    public void reportPendingCase(final String name, final String fqn, final String parentFqn, final String parentName) {
        if (!config.isRunningInCb() || !this.gatewayApi.isPresent() || result == null)
            return;
        try {
            CaseStatusUpdateRequest req = new CaseStatusUpdateRequest();
            req.setTimestamp(System.currentTimeMillis());
            req.setRunId(result.getRunId());
            req.setInstanceId(result.getInstanceId());
            req.setId(UUID.randomUUID().toString());
            req.setFqn(fqn);
            req.setName(name);
            if (parentFqn != null) {
                req.setParentFqn(parentFqn);
                req.setParentName(parentName);
            }
            req.setRunStatus(RunStatusEnum.PENDING);
            req.setFramework(frameworkName);
            req.setLanguage(language);
            this.gatewayApi.get().updateRuntimeCaseStatus(req);
        } catch (CbClientException e) {
            // best-effort - never fail the test run because live-status reporting failed
        }
    }

    /**
     * A case's name/fqn/parent, as known upfront during test discovery - before any CaseResult
     * exists. See {@link #reportPendingCases}.
     */
    public static class PendingCaseInfo {
        public final String name;
        public final String fqn;
        public final String parentFqn;
        public final String parentName;

        public PendingCaseInfo(String name, String fqn, String parentFqn, String parentName) {
            this.name = name;
            this.fqn = fqn;
            this.parentFqn = parentFqn;
            this.parentName = parentName;
        }
    }

    /**
     * Announces every case that will run, before any of them start - the bulk equivalent of
     * {@link #reportPendingCase}. A whole suite's worth of cases reported one at a time each pays
     * its own HTTP round trip, throttled by OkHttp's default 5-concurrent-per-host cap, so the
     * full Pending list can take a while to finish populating on the live progress screen for a
     * suite with many test methods. Sending them all in a single request avoids that entirely.
     */
    public void reportPendingCases(final List<PendingCaseInfo> cases) {
        if (!config.isRunningInCb() || !this.gatewayApi.isPresent() || result == null || cases.isEmpty())
            return;
        try {
            List<CaseStatusUpdateRequest> reqList = new ArrayList<>(cases.size());
            for (PendingCaseInfo c : cases) {
                CaseStatusUpdateRequest req = new CaseStatusUpdateRequest();
                req.setTimestamp(System.currentTimeMillis());
                req.setRunId(result.getRunId());
                req.setInstanceId(result.getInstanceId());
                req.setId(UUID.randomUUID().toString());
                req.setFqn(c.fqn);
                req.setName(c.name);
                if (c.parentFqn != null) {
                    req.setParentFqn(c.parentFqn);
                    req.setParentName(c.parentName);
                }
                req.setRunStatus(RunStatusEnum.PENDING);
                req.setFramework(frameworkName);
                req.setLanguage(language);
                reqList.add(req);
            }
            this.gatewayApi.get().bulkUpdateRuntimeCaseStatus(result.getRunId(), result.getInstanceId(), reqList);
        } catch (CbClientException e) {
            // best-effort - never fail the test run because live-status reporting failed
        }
    }

    /**
     * Reports a suite's status to the new Redis-backed runtime status API. See
     * {@link #reportRuntimeCaseStatus} for the gating/best-effort rationale.
     */
    private void reportRuntimeSuiteStatus(final SuiteResult suiteResult, final RunStatusEnum runStatus) {
        if (!config.isRunningInCb() || !this.gatewayApi.isPresent())
            return;
        try {
            SuiteStatusUpdateRequest req = new SuiteStatusUpdateRequest();
            req.setTimestamp(System.currentTimeMillis());
            req.setRunId(result.getRunId());
            req.setInstanceId(result.getInstanceId());
            req.setId(suiteResult.getId());
            req.setFqn(suiteResult.getFqn());
            req.setName(suiteResult.getName());
            req.setStartTime(suiteResult.getStartTime());
            req.setEndTime(suiteResult.getEndTime());
            req.setRunStatus(runStatus);
            req.setTestStatus(suiteResult.getStatus());
            req.setFramework(frameworkName);
            req.setLanguage(language);
            this.gatewayApi.get().updateRuntimeSuiteStatus(req);
        } catch (CbClientException e) {
            // best-effort - never fail the test run because live-status reporting failed
        }
    }

    private void endStartedSteps(TestStatus status, Throwable throwable) {
        if (startedStepsQueue.get() == null || startedStepsQueue.get().isEmpty())
            return;
        // if the case is ended due to error, there might be open steps that need to be closed
        while (!startedStepsQueue.get().isEmpty()) {
            StepResult stepToEnd = startedStepsQueue.get().pop();
            // end current and all the parent steps
            do {
                if (stepToEnd.getEndTime() == null)
                    stepToEnd.end(status, throwable);
                stepToEnd = stepToEnd.getParentStep();
                if (startedStepsQueue.get().contains(stepToEnd))
                    startedStepsQueue.get().remove(stepToEnd);
            } while (stepToEnd != null);
        }
    }

    public void passCase(final String caseFqn) throws Exception {
        endCase(caseFqn, TestStatus.PASSED, null);
    }

    public void failCase(final String caseFqn, Throwable exception) throws Exception {
        endCase(caseFqn, TestStatus.FAILED, exception);
    }

    public void skipCase(final String caseFqn) throws Exception {
        endCase(caseFqn, TestStatus.SKIPPED, null);
    }

    public StepResult startStep(final String name) {
        return startStep(name, StepType.GENERAL, null, null);
    }

    public StepResult startStep(final String name, final StepType type) {
        return startStep(name, type, null, null);
    }

    public StepResult startStep(
            @Nonnull final String name,
            @Nonnull final StepType type,
            @Nullable final String fqn,
            @Nullable final List<String> args
    ) {
        StepResult newStep;
        if (!startedStepsQueue.get().isEmpty())
            startedStepsQueue.get().push(newStep = startedStepsQueue.get().peek().addNewSubStep(name, type));
        else if (lastCaseResult.get() != null) {
            startedStepsQueue.get().push(newStep = lastCaseResult.get().addNewStep(name, type));
        }
        else    // we are not supposed to call startStep if no case or parent step was started before
            return null;
        if (fqn != null)
            newStep.setFqn(fqn);
        if (args != null)
            newStep.setArgs(args);
        return newStep;
    }

    public void endLastStep() {
        if (!startedStepsQueue.get().isEmpty()) {
            endStep(startedStepsQueue.get().peek(), null, null, null);
        }
    }

    public void passLastStep() {
        if (!startedStepsQueue.get().isEmpty()) {
            endStep(startedStepsQueue.get().peek().getId(), TestStatus.PASSED, null);
        }
    }

    public void failLastStep(Throwable throwable) {
        failLastStep(throwable, null);
    }

    public void failLastStep(final Throwable throwable, final String screenshot) {
        if (!startedStepsQueue.get().isEmpty()) {
            endStep(startedStepsQueue.get().peek().getId(), TestStatus.FAILED, throwable, screenshot);
        }
    }

    public StepResult passStep(final String stepId) {
        return passStep(stepId, null);
    }

    public StepResult passStep(final String stepId, Map<String, Number> stats) {
        return passStep(stepId, stats, null);
    }

    public StepResult passStep(final String stepId, Map<String, Number> stats, List<LogMessage> logs) {
        final StepResult step = endStep(stepId, TestStatus.PASSED, null);
        if (stats != null)
            step.addStats(stats);
        if (logs != null)
            step.addLogs(logs);
        return step;
    }

    public StepResult failStep(final String name, Throwable throwable) {
        return failStep(name, throwable, null);
    }

    public StepResult failStep(final String stepId, Throwable throwable, String screenshot) {
        return endStep(stepId, TestStatus.FAILED, throwable, screenshot);
    }

    public StepResult failStep(final StepResult stepResult, Throwable throwable, String screenshot) {
        return endStep(stepResult, TestStatus.FAILED, throwable, screenshot);
    }

    public StepResult endStep(final String stepId) {
        return endStep(stepId, TestStatus.PASSED, null);
    }
    public StepResult endStep(final String stepId, TestStatus status, Throwable throwable) {
        return endStep(stepId, status, throwable, null);
    }

    public StepResult endStep(final String stepId, TestStatus status, Throwable throwable, String screenshot) {
        // see if step with specified id is found in started steps list
        Optional<StepResult> matchedStep = startedStepsQueue.get().stream()
                .filter(
                    stepResult -> stepResult.getId().equals(stepId)
                    || (stepResult.getFqn() != null && stepResult.getFqn().equals(stepId)))
                .findFirst();
        if (!matchedStep.isPresent())
            return null;
        return endStep(matchedStep.get(), status, throwable, screenshot);
    }

    public StepResult endStep(final StepResult stepResult,
                              final TestStatus status,
                              final Throwable throwable,
                              final String screenshot) {
        if (startedStepsQueue.get().isEmpty() || !startedStepsQueue.get().contains(stepResult))
            return null;
        // if the step to be ended is not the last one that has been started
        // then end all the steps in the stack that were started after the specified step (e.g. stepResult)
        while (startedStepsQueue.get().peek() != stepResult) {
            StepResult stepToBeEnded = startedStepsQueue.get().pop();
            if (stepToBeEnded.getEndTime() != null)
                stepToBeEnded.end();
        }
        // pop the step out from the stack
        startedStepsQueue.get().pop();
        if (screenshot == null && throwable != null) {
            // the step ends now: taking the screenshot must not count as part of its duration
            stepResult.end(status, throwable, null, null);
            final String pendingScreenshot = takePendingScreenshot();
            if (pendingScreenshot != null)
                stepResult.setScreenShot(pendingScreenshot);
        }
        else
            stepResult.end(status, throwable, null, screenshot);

        return stepResult;
    }

    public void step(final String name, Runnable stepFunc) {
        step(name, stepFunc, false);
    }

    public void step(final String name, Runnable stepFunc, boolean continueOnError) {
        final StepResult step = startStep(name);
        // we will get step == null if test class is not extended with CbJUnitExtension
        if (step == null) {
            stepFunc.run();
            return;
        }
        final String stepId = step.getId();
        try {
            stepFunc.run();
            endStep(step, null, null, null);
        }
        catch (Throwable e) {
            failStep(stepId, e);
            if (!continueOnError)
                throw e;
        }
    }
    public StepResult startCaseHook(final String name, final String fqn, final boolean isBefore) {
        if (lastCaseResult.get() == null)
            return null;
        StepResult newHookStep;
        startedStepsQueue.get().push(newHookStep = lastCaseResult.get().addNewHook(name, isBefore ? HookType.BEFORE : HookType.AFTER));
        newHookStep.setFqn(fqn);
        return newHookStep;
    }

    public StepResult endCaseHook(final StepResult hookResult, final Throwable throwable) {
        return endStep(hookResult, null, throwable, null);
    }
    public StepResult endCaseHook(final String hookFqn, final Throwable throwable) {
        return endStep(hookFqn, null, throwable, null);
    }
    public StepResult startSuiteHook(final String name, final String fqn, final boolean isBefore) {
        if (lastSuiteResult.get() == null)
            return null;
        StepResult newHookStep;
        startedStepsQueue.get().push(newHookStep = lastSuiteResult.get().addNewHook(name, isBefore ? HookType.BEFORE : HookType.AFTER));
        newHookStep.setFqn(fqn);
        return newHookStep;
    }
    public StepResult endSuiteHook(final String fqn) {
        return endSuiteHook(fqn, TestStatus.PASSED, null);
    }

    public StepResult endSuiteHook(final String fqn, TestStatus status, Throwable throwable) {
        return endStep(fqn, status, throwable);
    }

    public StepResult beforeCaseHook(final String name, final TestStatus status) {
        if (lastCaseResult.get() != null) {
            final StepResult hookResult = lastCaseResult.get().addNewHook(name, HookType.BEFORE);
            hookResult.end(status);
            return hookResult;
        }
        return null;
    }
    public StepResult afterCaseHook(final String name, final TestStatus status) {
        if (lastCaseResult.get() != null) {
            final StepResult hookResult = lastCaseResult.get().addNewHook(name, HookType.AFTER);
            hookResult.end(status);
            return hookResult;
        }
        return null;
    }
    public void beforeAllHook(final String name, final Runnable func, final boolean continueOnError) {
        if (!isStarted() || getResult() == null) {
            func.run();
            return;
        }
        final StepResult hookResult = getResult().addNewHook(name, HookType.BEFORE);

        try {
            func.run();
            hookResult.end();
        }
        catch (Throwable e) {
            hookResult.end(e);
            if (!continueOnError)
                throw e;
        }
    }

    public void afterAllHook(final String name, final Runnable func, final boolean continueOnError) {
        if (!isStarted() || getResult() == null) {
            func.run();
            return;
        }
        final StepResult hookResult = getResult().addNewHook(name, HookType.AFTER);

        try {
            func.run();
            hookResult.end();
        }
        catch (Throwable e) {
            hookResult.end(e);
            if (!continueOnError)
                throw e;
        }
    }

    public void logMessage(LogMessage logMessage) {
        if (logMessage == null)
            return;
        // define were to add the log: current step, current case or current suite
        if (!startedStepsQueue.get().isEmpty())
            startedStepsQueue.get().peek().addLogMessage(logMessage);
        else if (lastCaseResult.get() != null)
            lastCaseResult.get().addLogMessage(logMessage);
        else if (lastSuiteResult.get() != null)
            lastSuiteResult.get().addLogMessage(logMessage);
    }

    public void setScreenshotOnException(String base64Data) {
        this.lastScreenshotOnException.set(base64Data);
        this.screenshotSupplierOnException.remove();
    }

    /**
     * Like {@link #setScreenshotOnException}, but the screenshot is only taken if a step or the case is then reported
     * as failed. For errors that are expected to repeat and often end well, such as each attempt of a wait.
     */
    public void setScreenshotSupplierOnException(final Supplier<String> screenshotSupplier) {
        this.screenshotSupplierOnException.set(screenshotSupplier);
        this.lastScreenshotOnException.remove();
    }

    /**
     * Takes the screenshot of {@link #setScreenshotSupplierOnException} now, because the browser is about to be closed.
     * Some frameworks (JUnit 4) report a failure only after the test has closed its browser.
     */
    public void takeScreenshotBeforeClose() {
        if (screenshotSupplierOnException.get() != null)
            setScreenshotOnException(takePendingScreenshot());
    }

    /** The screenshot waiting to be attached to the next reported failure, or null. */
    private String takePendingScreenshot() {
        final String screenshot = lastScreenshotOnException.get();
        final Supplier<String> supplier = screenshotSupplierOnException.get();
        lastScreenshotOnException.remove();
        screenshotSupplierOnException.remove();
        if (screenshot != null || supplier == null)
            return screenshot;
        try {
            return supplier.get();
        } catch (Throwable e) {
            // best-effort - e.g. the browser is already closed
            return null;
        }
    }

    /**
     * Like {@link #setScreenshotOnException}, but only invokes the (potentially expensive)
     * supplier if nothing is already pending - used to proactively capture a screenshot on ANY
     * test failure (e.g. a plain assertion that fails after WebDriver already returned data
     * successfully), without overwriting a more relevant one already captured at the exact
     * moment a WebDriver command itself threw (see WebDriverEventHandler.onException).
     */
    public void setScreenshotOnExceptionIfMissing(final Supplier<String> screenshotSupplier) {
        if (this.lastScreenshotOnException.get() != null)
            return;
        try {
            String screenshot = screenshotSupplier.get();
            if (screenshot != null)
                setScreenshotOnException(screenshot);
        } catch (Throwable e) {
            // best-effort - never fail the test run because screenshot capture failed
        }
    }

    public void logInfo(final String message) {
        final LogMessage logMessage = new LogMessage();
        logMessage.setSrc(LogSource.USER);
        logMessage.setLevel(LogLevel.INFO);
        logMessage.setMessage(message);
        logMessage(logMessage);
    }

    public void logWarning(final String message) {
        final LogMessage logMessage = new LogMessage();
        logMessage.setSrc(LogSource.USER);
        logMessage.setLevel(LogLevel.WARNING);
        logMessage.setMessage(message);
        logMessage(logMessage);
    }

    public void logError(final String message) {
        logError(message, null);
    }

    public void logError(Throwable error) {
        logError(null, error);
    }

    public void logError(final String message, Throwable error) {
        final LogMessage logMessage = new LogMessage();
        logMessage.setMessage(message);
        if (error != null)
            logMessage.setFailure(new FailureResult(error));
        logMessage.setSrc(LogSource.USER);
        logMessage.setLevel(LogLevel.ERROR);
        logMessage(logMessage);
    }

    public void addGlobalError(final Throwable error) {
        if (!isStarted())
            return;
        result.addFailure(new FailureResult(error));
    }

    public boolean hasSuites() {
        return result != null && result.getSuites().size() > 0;
    }

    private void addSystemAttributes() {
        result.addAttribute("agent.hostname", getHostName());
        result.addAttribute("agent.java.name", SystemUtils.JAVA_RUNTIME_NAME);
        result.addAttribute("agent.java.version", SystemUtils.JAVA_VERSION);
        result.addAttribute("agent.os.name", SystemUtils.OS_NAME);
        result.addAttribute("agent.os.version", SystemUtils.OS_VERSION);
        result.addAttribute("agent.user.name", SystemUtils.USER_NAME);
        result.addAttribute("agent.user.home", SystemUtils.USER_HOME);
        result.addAttribute("agent.user.timezone", SystemUtils.USER_TIMEZONE);
    }

    public void addTestAttribute(final String name, final Object value) {
        if (lastCaseResult.get() != null) {
            lastCaseResult.get().addTestAttribute(name, value);
        }
    }

    public void addOutputData(final String name, final Object data)
    {
        CaseResult caseResult = lastCaseResult.get();
        if (caseResult == null)
            return;
        OutputDataEntry dataEntry = new OutputDataEntry(name, ReportValue.of(data));
        List<OutputDataEntry> outputDataList = caseResult.getContext().containsKey("resultData") ?
                (List<OutputDataEntry>)caseResult.getContext().get("resultData") : new LinkedList<>();
        outputDataList.add(dataEntry);
        if (!caseResult.getContext().containsKey("resultData"))
            caseResult.getContext().put("resultData", outputDataList);
    }

    public void addScreencastAttachment(final String videoFilePath, final boolean addToStep) {
        final IResultWithAttachment resultWithAttachment;
        if (addToStep && startedStepsQueue.get() != null && !startedStepsQueue.get().isEmpty()) {
            resultWithAttachment = startedStepsQueue.get().peek();
        }
        else if (!addToStep) {
            if (lastCaseResult.get() != null)
                resultWithAttachment = lastCaseResult.get();
            else if (lastSuiteResult.get() != null)
                resultWithAttachment = lastSuiteResult.get();
            else
                return;
        }
        else
            return;
        Attachment attachment = AttachmentHelper.prepareScreencastAttachment(videoFilePath);
        resultWithAttachment.addAttachment(attachment);
    }

    public void addScreencastAttachment(final byte[] videoData, final boolean addToStep) {
        final IResultWithAttachment resultWithAttachment;
        if (addToStep && startedStepsQueue.get() != null && !startedStepsQueue.get().isEmpty()) {
            resultWithAttachment = startedStepsQueue.get().peek();
        }
        else if (!addToStep) {
            if (lastCaseResult.get() != null)
                resultWithAttachment = lastCaseResult.get();
            else if (lastSuiteResult.get() != null)
                resultWithAttachment = lastSuiteResult.get();
            else
                return;
        }
        else
            return;
        Attachment attachment = AttachmentHelper.prepareScreencastAttachment(videoData);
        resultWithAttachment.addAttachment(attachment);
    }

    public void addScreenshotAttachment(final byte[] data, final boolean addToStep) {
        final IResultWithAttachment resultWithAttachment;
        if (addToStep && startedStepsQueue.get() != null && !startedStepsQueue.get().isEmpty()) {
            resultWithAttachment = startedStepsQueue.get().peek();
        }
        else if (!addToStep) {
            if (lastCaseResult.get() != null)
                resultWithAttachment = lastCaseResult.get();
            else if (lastSuiteResult.get() != null)
                resultWithAttachment = lastSuiteResult.get();
            else
                return;
        }
        else
            return;
        Attachment attachment = AttachmentHelper.prepareScreenshotAttachment(data);
        resultWithAttachment.addAttachment(attachment);
    }

    public void addPageSourceAttachment(final String pageSource, final boolean addToStep) {
        final IResultWithAttachment resultWithAttachment;
        if (addToStep && startedStepsQueue.get() != null && !startedStepsQueue.get().isEmpty()) {
            resultWithAttachment = startedStepsQueue.get().peek();
        }
        else if (!addToStep) {
            if (lastCaseResult.get() != null)
                resultWithAttachment = lastCaseResult.get();
            else if (lastSuiteResult.get() != null)
                resultWithAttachment = lastSuiteResult.get();
            else
                return;
        }
        else
            return;
        Attachment attachment = AttachmentHelper.preparePageSourceAttachment(pageSource);
        resultWithAttachment.addAttachment(attachment);
    }
    public void addPageSourceAttachment(final String pageSource, final IResultWithAttachment result) {
        if (result == null) return;
        Attachment attachment = AttachmentHelper.preparePageSourceAttachment(pageSource);
        result.addAttachment(attachment);
    }

    private static String getHostName() {
        try {
            return Optional.ofNullable(SystemUtils.getHostName()).orElse(InetAddress.getLocalHost().getHostName());
        }
        catch (UnknownHostException e) {
            return null;
        }
    }

    public StepResult getLastStartedStep() {
        if (startedStepsQueue.get() != null)
            return startedStepsQueue.get().peek();
        return null;
    }

    public SuiteResult getStartedSuite() {
        if (lastSuiteResult.get() != null)
            return lastSuiteResult.get();
        return null;
    }

    public CaseResult getStartedCase() {
        if (lastCaseResult.get() != null)
            return lastCaseResult.get();
        return null;
    }

}
