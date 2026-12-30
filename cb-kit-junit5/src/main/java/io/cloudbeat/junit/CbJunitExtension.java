package io.cloudbeat.junit;

import java.lang.reflect.Parameter;
import java.util.*;

import io.cloudbeat.common.CbTestContext;
import io.cloudbeat.common.config.CbConfig;
import io.cloudbeat.common.helper.SelenoidHelper;
import io.cloudbeat.common.reporter.CbTestReporter;
import io.cloudbeat.common.reporter.ReportValue;
import io.cloudbeat.common.reporter.model.CaseResult;
import io.cloudbeat.common.reporter.model.StepResult;

import io.cloudbeat.common.wrapper.webdriver.AbstractWebDriver;
import io.cloudbeat.common.wrapper.webdriver.WebDriverWrapper;
import io.cloudbeat.common.wrapper.webdriver.WrapperOptions;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.extension.*;

import javax.annotation.Nullable;
import java.lang.reflect.Method;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.extension.ExtensionContext.Namespace.GLOBAL;

public class CbJunitExtension implements
        BeforeAllCallback,
        BeforeEachCallback,
        BeforeTestExecutionCallback,
        InvocationInterceptor,
        AfterTestExecutionCallback,
        AfterEachCallback,
        AfterAllCallback,
        ExtensionContext.Store.CloseableResource,
        TestWatcher
{
    static boolean started = false;
    static CbTestContext ctx = CbTestContext.getInstance();
    final ThreadLocal<Map<String, BeforeTestMethodHookInvocationDetails>> beforeMethodHookInvocationMap
            = ThreadLocal.withInitial(HashMap::new);

    final ThreadLocal<Map<String, Object[]>> testMethodInvocationArgsMap
            = ThreadLocal.withInitial(HashMap::new);
    final ThreadLocal<Throwable> lastTestException = new ThreadLocal<>();

    public CbJunitExtension() {

    }

    public static String getEnv(String name) {
        if (ctx == null || ctx.getReporter() == null)
            return System.getenv(name);
        Map<String, String> cbEnvVars = ctx.getConfig().getEnvironmentVariables();
        if (cbEnvVars != null && cbEnvVars.containsKey(name))
            return cbEnvVars.get(name);
        return System.getenv(name);
    }

    public static String getSeleniumUrl() {
        if (ctx == null || ctx.getReporter() == null)
            return null;
        return ctx.getConfig().getSeleniumUrl();
    }

    public static String getAppiumUrl() {
        if (ctx == null || ctx.getReporter() == null)
            return null;
        return ctx.getConfig().getAppiumUrl();
    }

    public static Map<String, Object> getCapabilities(Map<String, Object> userCaps, TestInfo testInfo, boolean noPerfLogging) {
        if (ctx == null || ctx.getConfig() == null)
            return userCaps;
        Map<String, Object> cbCaps = ctx.getConfig().getCapabilities() != null ? ctx.getConfig().getCapabilities() : new HashMap<>();
        // merge user capabilities with CB capabilities - user capabilities will override CB caps
        if (userCaps != null)
            userCaps.keySet().stream().forEach(key -> cbCaps.put(key, userCaps.get(key)));
        String browserName = (String) cbCaps.getOrDefault("browserName", null);
        WebDriverWrapper wdWrapper = ctx.getWebDriverWrapper();
        if (wdWrapper != null && browserName != null
                && !noPerfLogging && browserName.equalsIgnoreCase("chrome"))
            ctx.getWebDriverWrapper().addLogPerformancePrefs(cbCaps);
        String wdUrl = getWebDriverUrl();
        String videoName = getVideoName(testInfo);
        if (wdWrapper != null && videoName != null && SelenoidHelper.isSelenoid(wdUrl))
            wdWrapper.addSelenoidOptions(cbCaps, true, videoName, false);
        return cbCaps;
    }

    public static Map<String, Object> getCapabilities(Map<String, Object> userCaps, TestInfo testInfo) {
        return getCapabilities(userCaps, testInfo, false);
    }
    public static Map<String, Object> getCapabilities(Map<String, Object> userCaps) {
        return getCapabilities(userCaps, null);
    }

    public static Map<String, Object> getCapabilities() {
        return getCapabilities(null, null);
    }

    public static <D> D wrapWebDriver(D driver) {
        return ctx.wrapWebDriver(driver);
    }
    public static <D> D wrapWebDriver(D driver, WrapperOptions options) {
        return ctx.wrapWebDriver(driver, options);
    }

    public static <D, L> L getWebDriverListener(D driver) {
        return ctx.getWebDriverListener(driver);
    }

    public static String getWebDriverUrl() {
        CbConfig config = CbTestContext.getInstance().getConfig();
        if (config != null) {
            String remoteUrl =  config.getSeleniumOrAppiumUrl();
            return remoteUrl != null ? remoteUrl : CbConfig.DEFAULT_WEBDRIVER_URL;
        }
        return CbConfig.DEFAULT_WEBDRIVER_URL;
    }

    public static void logInfo(final String message) {
        if (ctx == null || ctx.getReporter() == null) {
            System.out.println(message);
            return;
        }
        ctx.getReporter().logInfo(message);
    }

    public static void logWarning(final String message) {
        if (ctx == null || ctx.getReporter() == null) {
            System.out.println(message);
            return;
        }
        ctx.getReporter().logWarning(message);
    }

    public static void logError(final String message) {
        logError(message, null);
    }
    public static void logError(final String message, Throwable throwable) {
        if (ctx == null || ctx.getReporter() == null || message == null) {
            System.err.println(message);
            if (throwable != null)
                System.err.println(throwable);
            return;
        }
        ctx.getReporter().logError(message, throwable);
    }

    public static void addTestAttribute(final String name, final Object value) {
        if (ctx == null || ctx.getReporter() == null)
            return;
        ctx.getReporter().addTestAttribute(name, value);
    }

    public static void addOutputData(final String name, final Object value)
    {
        if (ctx == null || ctx.getReporter() == null)
            return;
        ctx.getReporter().addOutputData(name, value);
    }

    public static void attachScreenRecording(final String videoFilePath) {
        CbTestReporter reporter = getReporter();
        if (reporter != null)
            reporter.addScreencastAttachment(videoFilePath, false);
    }

    public static boolean attachScreenRecording(final TestInfo testInfo) {
        CbTestReporter reporter = getReporter();
        if (reporter == null || testInfo == null)
            return false;
        if (ctx.getLastTestException() == null)
            return false;
        String videoName = getVideoName(testInfo);
        if (videoName == null)
            return false;
        String wdUrl = getWebDriverUrl();
        if (!SelenoidHelper.isSelenoid(wdUrl))
            return false;
        byte[] data = SelenoidHelper.getVideoFile(wdUrl, videoName);
        if (data == null)
            return false;
        reporter.addScreencastAttachment(data, false);
        return true;
    }

    public static void attachPageSource(final String pageSource) {
        CbTestReporter reporter = getReporter();
        if (reporter != null)
            reporter.addPageSourceAttachment(pageSource, true);
    }

    public static void attachPageSource(final String pageSource, boolean addToStep) {
        CbTestReporter reporter = getReporter();
        if (reporter != null)
            reporter.addPageSourceAttachment(pageSource, addToStep);
    }

    private static String getVideoName(final TestInfo testInfo) {
        // getCapabilities() can be called with no TestInfo at all (e.g. from driver setup code
        // that runs outside a test method's own parameter list, like DriverManager.getDriver())
        if (testInfo == null || !testInfo.getTestMethod().isPresent()) {
            return null;
        }
        return Math.abs(testInfo.getTestMethod().get().hashCode()) + "";
    }

    public static void attachScreenshot(final byte[] screenshotData) {
        CbTestReporter reporter = getReporter();
        if (reporter != null)
            reporter.addScreenshotAttachment(screenshotData, true);
    }

    public static void attachScreenshot(final byte[] screenshotData, boolean addToStep) {
        CbTestReporter reporter = getReporter();
        if (reporter != null)
            reporter.addScreenshotAttachment(screenshotData, addToStep);
    }

    public static String getRunId() {
        if (ctx != null && ctx.getConfig() != null) {
            return ctx.getConfig().getRunId();
        }
        return null;
    }

    @Override
    public synchronized void beforeAll(ExtensionContext context) {
        if (!started) {
            started = true;
            // The following line registers a callback hook when the root test context is shut down
            context.getRoot().getStore(GLOBAL).put("CB-JUNIT-EXT", this);
        }
        if (ctx.isActive() && !ctx.getReporter().isStarted())
            setup(context);

        if (ctx.isActive())
            JunitReporterUtils.startSuite(ctx.getReporter(), context);
    }
    @Override
    public void interceptTestMethod(Invocation<Void> invocation,
                                    ReflectiveInvocationContext<Method> invocationContext,
                                    ExtensionContext extensionContext) throws Throwable {
        if (ctx.isActive()) {
            CaseResult startedCase = ctx.getReporter().getStartedCase();
            if (startedCase != null && startedCase.getArguments() == null) {
                addTestMethodParametersToCaseContext(startedCase, invocationContext);
                List<String> argList = invocationContext.getArguments().stream()
                        .map(ReportValue::toText)
                        .collect(Collectors.toList());
                if (argList.size() > 0)
                    startedCase.setArguments(argList);
            }
        }
        invocation.proceed();
    }
    private void addTestMethodParametersToCaseContext(
            CaseResult startedCase,
            ReflectiveInvocationContext<Method> invocationContext
    ) {
        if (startedCase.getContext().containsKey("params"))
            return;
        Map<String, Object> caseResultParams = new HashMap<>();
        if (invocationContext.getExecutable().getParameters() == null
            || invocationContext.getExecutable().getParameters().length != invocationContext.getArguments().size())
            return;
        for (int i=0; i<invocationContext.getExecutable().getParameters().length; i++) {
            Parameter reflectionParam = invocationContext.getExecutable().getParameters()[i];
            Object value = invocationContext.getArguments().get(i);
            caseResultParams.put(reflectionParam.getName(), ReportValue.of(value));
        }
        startedCase.getContext().put("params", caseResultParams);
    }
    @Override
    public void interceptDynamicTest(Invocation<Void> invocation, DynamicTestInvocationContext invocationContext,
                                     ExtensionContext extensionContext) throws Throwable {
        invocation.proceed();
    }

    @Override
    public <T> T interceptTestFactoryMethod(Invocation<T> invocation,
                                            ReflectiveInvocationContext<Method> invocationContext, ExtensionContext extensionContext) throws Throwable {
        return invocation.proceed();
    }

    @Override
    public void interceptTestTemplateMethod(Invocation<Void> invocation,
                                            ReflectiveInvocationContext<Method> invocationContext, ExtensionContext extensionContext) throws Throwable {
        if (ctx.isActive()) {
            CaseResult startedCase = ctx.getReporter().getStartedCase();
            if (startedCase != null) {
                addTestMethodParametersToCaseContext(startedCase, invocationContext);
                List<String> argList = invocationContext.getArguments().stream()
                        .map(ReportValue::toText)
                        .collect(Collectors.toList());
                if (argList.size() > 0)
                    startedCase.setArguments(argList);
            }
        }
        invocation.proceed();
    }

    @Override
    public void interceptBeforeAllMethod(
            final Invocation<Void> invocation,
            final ReflectiveInvocationContext<Method> invocationContext,
            final ExtensionContext extensionContext) throws Throwable {
        if (!ctx.isActive()) {
            invocation.proceed();
            return;
        }
        JunitReporterUtils.startSuiteHook(
                ctx.getReporter(),
                invocationContext,
                true);
        try {
            invocation.proceed();
        }
        catch (Throwable e) {
            JunitReporterUtils.endSuiteHook(
                    ctx.getReporter(),
                    invocationContext,
                    e
            );
            throw e;
        }
        JunitReporterUtils.endSuiteHook(
                ctx.getReporter(),
                invocationContext,
                null
        );
    }

    @Override
    public void interceptAfterAllMethod(
            final Invocation<Void> invocation,
            final ReflectiveInvocationContext<Method> invocationContext,
            final ExtensionContext extensionContext) throws Throwable {
        if (!ctx.isActive()) {
            invocation.proceed();
            return;
        }
        JunitReporterUtils.startSuiteHook(
                ctx.getReporter(),
                invocationContext,
                false);
        try {
            invocation.proceed();
        }
        catch (Throwable e) {
            JunitReporterUtils.endSuiteHook(
                    ctx.getReporter(),
                    invocationContext,
                    e
            );
            throw e;
        }
        JunitReporterUtils.endSuiteHook(
                ctx.getReporter(),
                invocationContext,
                null
        );
    }

    @Override
    public void interceptBeforeEachMethod(
            final Invocation<Void> invocation,
            final ReflectiveInvocationContext<Method> invocationContext,
            final ExtensionContext extensionContext) throws Throwable {
        if (ctx.isActive()) {
            final String testMethodFqn = JunitReporterUtils.getTestMethodFqn(extensionContext);
            /*CaseResult startedCase = ctx.getReporter().getStartedCase();
            if (startedCase == null || !startedCase.getFqn().equals(testMethodFqn)) {
                ctx.setCurrentTestClass(extensionContext.getTestClass().orElse(null));
                ctx.setLastTestException(null);
                startedCase = JunitReporterUtils.startCase(ctx.getReporter(), extensionContext);
            }*/
            CaseResult startedCase = JunitReporterUtils.startOrGetCase(ctx.getReporter(), extensionContext);
            final String hookClassFqn = invocationContext.getExecutable().getDeclaringClass().getName();
            final String hookName = invocationContext.getExecutable().getName();
            final String hookFqn = String.format(JunitReporterUtils.JAVA_METHOD_FQN_FORMAT, hookClassFqn, hookName);
            StepResult hookResult = JunitReporterUtils.startCaseHook(
                    ctx.getReporter(),
                    hookName,
                    hookFqn,
                    true,
                    null);
            try {
                invocation.proceed();
            }
            catch (Throwable e) {
                JunitReporterUtils.endCaseHook(
                        ctx.getReporter(),
                        hookFqn,
                        e,
                        null);
                throw e;
            }
            JunitReporterUtils.endCaseHook(
                    ctx.getReporter(),
                    hookFqn,
                    null,
                    null);
        }
        else
            invocation.proceed();
    }

    @Override
    public void interceptAfterEachMethod(
            final Invocation<Void> invocation,
            final ReflectiveInvocationContext<Method> invocationContext,
            final ExtensionContext extensionContext) throws Throwable {
        if (ctx.isActive()) {
            final String hookClassFqn = invocationContext.getExecutable().getDeclaringClass().getName();
            final String hookName = invocationContext.getExecutable().getName();
            final String hookFqn = String.format(JunitReporterUtils.JAVA_METHOD_FQN_FORMAT, hookClassFqn, hookName);
            JunitReporterUtils.startCaseHook(
                ctx.getReporter(),
                hookName,
                hookFqn,
                false,
                null);
            // we need to set the current test exception in the global exception variable
            // because exception might be retrieve inside after hook method
            try {
                invocation.proceed();
            }
            catch (Throwable e) {
                JunitReporterUtils.endCaseHook(
                    ctx.getReporter(),
                    hookFqn,
                    e,
                    null);
                throw e;
            }
            finally {
                lastTestException.set(null);
            }
            JunitReporterUtils.endCaseHook(
                ctx.getReporter(),
                hookFqn,
                null,
                null);
        }
        else
            invocation.proceed();
    }
    @Override
    public void afterAll(ExtensionContext context) {
        if (ctx.isActive())
            JunitReporterUtils.endSuite(ctx.getReporter(), context);
    }

    @Override
    public void beforeEach(ExtensionContext context) {
    }

    @Override
    public void afterEach(ExtensionContext context) {
    }

    @Override
    public void beforeTestExecution(ExtensionContext context) {
        if (!ctx.isActive())
            return;
        try {
            ctx.setCurrentTestClass(context.getTestClass().orElse(null));
            ctx.setLastTestException(null);
            JunitReporterUtils.startOrGetCase(ctx.getReporter(), context);
            /*final String testMethodFqn = JunitReporterUtils.getTestMethodFqn(context);
            CaseResult startedCase = ctx.getReporter().getStartedCase();
            if (startedCase == null || !startedCase.getFqn().equals(testMethodFqn)) {
                JunitReporterUtils.startCase(ctx.getReporter(), context);
            }*/
            // if there are pending "beforeEach" invocations, append them to the test case
            // addPendingBeforeHooks();
        }
        catch (Exception e) {
            System.err.println("Error in beforeTestExecution: " + e.toString());
        }
    }

    @Override
    public void afterTestExecution(ExtensionContext context) {
        if (!ctx.isActive())
            return;
        try {
            ctx.setLastTestException(context.getExecutionException().orElse(null));
            if (context.getExecutionException().isPresent())
                captureFailureScreenshotIfMissing();
            JunitReporterUtils.endCase(ctx.getReporter(), context);
            ctx.setCurrentTestClass(null);
        }
        catch (Exception e) {
            System.err.println("Error in afterTestExecution: " + e.toString());
        }
    }

    @Override
    public void testDisabled(ExtensionContext context, Optional<String> reason) {
        if (!ctx.isActive())
            return;
        try {
            JunitReporterUtils.disabledCase(ctx.getReporter(), context, reason);
        }
        catch (Exception e) {
            System.err.println("Error in testDisabled: " + e.toString());
        }
    }

    @Override
    public void testSuccessful(ExtensionContext context) {
    }

    @Override
    public void testAborted(ExtensionContext context, Throwable throwable) {
    }

    @Override
    public void testFailed(ExtensionContext context, Throwable throwable) {
        if (!ctx.isActive())
            return;
        try {
            // covers e.g. a beforeEach/beforeAll hook failure, where afterTestExecution never
            // fires at all since the test method itself never got a chance to run
            captureFailureScreenshotIfMissing();
            JunitReporterUtils.failedCase(ctx.getReporter(), context, throwable);
            // addPendingBeforeHooks();
            ctx.setCurrentTestClass(null);
        }
        catch (Throwable e) {
            System.err.println("Error in testFailed: " + e.toString());
        }
    }

    /**
     * Proactively captures a screenshot on ANY test failure where a WebDriver session is active -
     * not just ones where the WebDriver command itself threw (see CbTestReporter's Javadoc on
     * setScreenshotOnExceptionIfMissing for why a plain assertion failure needs this too).
     */
    private void captureFailureScreenshotIfMissing() {
        ctx.getReporter().setScreenshotOnExceptionIfMissing(() -> {
            AbstractWebDriver driver = ctx.getAbstractWebDriver();
            return driver != null ? driver.getScreenshot() : null;
        });
    }

    private void setup(final ExtensionContext context) {
        if (!ctx.isActive())
            return;
        String wrapConsolePropVal = System.getProperty("CB_WRAP_CONSOLE", null);
        boolean wrapConsole;
        if (wrapConsolePropVal == null)
            wrapConsole = true;
        else
            wrapConsole = !wrapConsolePropVal.equalsIgnoreCase("false");
        ctx.getReporter().setFramework("JUnit", "5");
        JunitReporterUtils.startInstance(ctx.getReporter(), wrapConsole);
    }

    @Override
    public void close() throws Throwable {
        if (!ctx.isActive())
            return;
        JunitReporterUtils.endInstance(ctx.getReporter());
        started = false;
    }

    public static String startStep(final String name) {
        CbTestReporter reporter = getReporter();
        if (reporter == null)
            return null;
        final StepResult step = reporter.startStep(name);
        return step != null ? step.getId() : null;
    }

    public static void endLastStep() {
        CbTestReporter reporter = getReporter();
        if (reporter == null)
            return;
        reporter.endLastStep();
    }

    public static void step(final String name, Runnable stepFunc) {
        CbTestReporter reporter = getReporter();
        if (reporter == null) {
            stepFunc.run();
            return;
        }
        reporter.step(name, stepFunc);
    }

    private static CbTestReporter getReporter() {
        if (CbJunitExtension.ctx == null)
            return null;
        return CbJunitExtension.ctx.getReporter();
    }

    private void addPendingBeforeHooks() {
        beforeMethodHookInvocationMap.get().entrySet().forEach(entry -> {
            BeforeTestMethodHookInvocationDetails hookInvocationDetails = entry.getValue();
            JunitReporterUtils.startCaseHook(
                    ctx.getReporter(),
                    hookInvocationDetails.getHookName(),
                    hookInvocationDetails.getHookFqn(),
                    true,
                    hookInvocationDetails.getStartTime());
            JunitReporterUtils.endCaseHook(
                    ctx.getReporter(),
                    hookInvocationDetails.getHookFqn(),
                    hookInvocationDetails.getThrowable(),
                    hookInvocationDetails.getEndTime());
        });
        beforeMethodHookInvocationMap.remove();
    }

    class BeforeTestMethodHookInvocationDetails {
        @Nullable
        Throwable throwable;
        @Nullable
        ExtensionContext context;
        @Nullable
        String hookName;
        @Nullable
        String hookFqn;
        @Nullable
        Long startTime;
        @Nullable
        Long endTime;

        public void start(String hookName, String hookFqn, ExtensionContext context) {
            this.context = context;
            this.hookName = hookName;
            this.hookFqn = hookFqn;
            this.startTime = Calendar.getInstance().getTimeInMillis();
        }
        public void end(Throwable throwable) {
            this.throwable = throwable;
            this.endTime = Calendar.getInstance().getTimeInMillis();
        }
        public void end() {
            end(null);
        }
        @Nullable
        public ExtensionContext getContext() {
            return context;
        }

        @Nullable
        public Long getStartTime() {
            return startTime;
        }

        @Nullable
        public Long getEndTime() {
            return endTime;
        }

        @Nullable
        public String getHookName() {
            return hookName;
        }

        @Nullable
        public String getHookFqn() {
            return hookFqn;
        }

        @Nullable
        public Throwable getThrowable() {
            return throwable;
        }
    }
}
