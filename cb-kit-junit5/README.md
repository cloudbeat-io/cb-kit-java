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
