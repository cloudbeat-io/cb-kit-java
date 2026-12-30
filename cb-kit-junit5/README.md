## CloudBeat plugin for JUnit5-Java

### Intro
This plugin allows executing Java based JUnit tests using the CloudBeat platform.

### Building
`git clone https://github.com/oxygenhq/cb-framework-plugin-junit`  
`cd cb-framework-plugin-junit`  
`mvn install`  

### Usage
Add the plugin to your project. If you are using a maven based project, you can directly add this library as a dependency:
```xml
<dependency>  
  <groupId>io.cloudbeat.framework</groupId>  
  <artifactId>cb-framework-junit5</artifactId>  
  <version>0.1.0</version>  
</dependency>
```
For running multiple chosen tests install maven surefire plugin with version equal or higher then 2.22.0
```xml
<build>
  <plugins>
    <plugin>
      <groupId>org.apache.maven.plugins</groupId>
      <artifactId>maven-surefire-plugin</artifactId>
      <version>2.22.0</version>
    </plugin>
  </plugins>
</build>
``` 

### Working with Selenium

When using Selenium it might be beneficiary to be able to take browser screenshots in case of failures.
This can be achieved in a two different ways. Please note that all 2 options are mutually exclusive.

1. By providing WebDriver instance to the plugin.
2. By providing WebDriver getter method to the plugin.

#### Providing WebDriver instance
```java
public class YourExtension implements BeforeAllCallback, ExtensionContext.Store.CloseableResource, JUnitRunner {
    @Override
    public void beforeAll(ExtensionContext context) {
            WebDriver driver = ... // WebDriver initialization
            setWebDriver(driver);
    }
}
```

#### Providing WebDriver getter method
```java
public class YourExtension implements BeforeAllCallback, ExtensionContext.Store.CloseableResource, JUnitRunner {
    @Override
    public void beforeAll(ExtensionContext context) {
       WebDriverProvider provider = new WebDriverProvider();
       setWebDriverGetter(provider::getWebDriver);
    }
}

public class WebDriverProvider {
    public WebDriver getWebDriver() {
       return driver;
    }
}
```

And then in both cases before each class add this code:
```java
@ExtendWith({YourExtension.class})
```

### Recording network traffic (HAR)

CloudBeat shows the network traffic of a test as HAR files. The kit reads it from Chrome's performance log, which has to
be turned on when the browser is started. It cannot be turned on later. It works in Chrome only.

`CbJunitExtension.getCapabilities()` turns it on when CloudBeat runs the test in Chrome:

```java
ChromeOptions options = new ChromeOptions();
CbJunitExtension.getCapabilities().forEach(options::setCapability);
WebDriver driver = CbJunitExtension.wrapWebDriver(new RemoteWebDriver(new URL(CbJunitExtension.getWebDriverUrl()), options));
```

If you build the options yourself, or want HARs in local runs too, add this:

```java
LoggingPreferences logs = new LoggingPreferences();
logs.enable(LogType.PERFORMANCE, Level.ALL);
options.setCapability("goog:loggingPrefs", logs);
```

What is recorded (from version 1.3.0):

- **Every page opened with `driver.get()`:** a HAR of the page load, attached to the "Navigate to" step.
- **Every failed test:** one more HAR, attached to the test, with the traffic after the page loads, such as the calls a
  click started. Requests that failed or got no response are in it too, with the reason.
- **Without the performance log, or when there was no traffic:** nothing is attached.

Cookies and values whose name says that they are secret (password, token, API key, authorization and the like) are
replaced with `***`. Other request data is stored as it was sent. Response bodies are not recorded.

### Browser console

The kit adds the messages of the browser's console to the test's logs: what the page writes with `console.log` and the
like, uncaught JavaScript errors, and requests that failed. It works in Chrome and other browsers based on Chromium.

- Messages during a page load or a click are in the logs of that step. Messages that come later, for example when a call
  fails after a second, are in the logs of the test.
- Without any settings you get warnings and errors. For info messages too, turn on the browser log when you start the
  browser. `CbJunitExtension.getCapabilities()` does this when CloudBeat runs the test in Chrome.

```java
LoggingPreferences logs = new LoggingPreferences();
logs.enable(LogType.BROWSER, Level.INFO);
logs.enable(LogType.PERFORMANCE, Level.ALL);    // for HAR files, see above
options.setCapability("goog:loggingPrefs", logs);
```

Values whose name says that they are secret are masked, as in HAR files.

Your tests can still check the console themselves with `driver.manage().logs().get(LogType.BROWSER)`: they get all
messages since their last check, also those that the kit has already read. This needs `wrapWebDriver`. With
`getWebDriverListener` the kit cannot give the messages back.
