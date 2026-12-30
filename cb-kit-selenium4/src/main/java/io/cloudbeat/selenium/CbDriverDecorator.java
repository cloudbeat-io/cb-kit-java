package io.cloudbeat.selenium;

import org.openqa.selenium.WebDriver;
import org.openqa.selenium.logging.Logs;
import org.openqa.selenium.support.decorators.Decorated;
import org.openqa.selenium.support.decorators.DefaultDecorated;
import org.openqa.selenium.support.events.EventFiringDecorator;
import org.openqa.selenium.support.events.WebDriverListener;

import java.lang.reflect.Method;

/** Reports the calls of the test, and gives it the browser log messages that the kit has already read. */
class CbDriverDecorator extends EventFiringDecorator<WebDriver> {
    private final Selenium4WebDriver kitDriver;

    CbDriverDecorator(final Selenium4WebDriver kitDriver, final WebDriverListener listener) {
        super(listener);
        this.kitDriver = kitDriver;
    }

    @Override
    public Decorated<WebDriver.Options> createDecorated(final WebDriver.Options original) {
        return new DefaultDecorated<WebDriver.Options>(original, this) {
            @Override
            public Object call(final Method method, final Object[] args) throws Throwable {
                final Object result = super.call(method, args);
                return result instanceof Logs ? kitDriver.logsForTest((Logs) result) : result;
            }
        };
    }
}
