package io.cloudbeat.common.reporter;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.cloudbeat.common.reporter.model.CaseResult;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ReportValueTest {
    interface Browser { String getTitle(); }

    public static class User {
        private final String name;
        public int age = 5;
        User(final String name) { this.name = name; }
        public String getName() { return name; }
        public String getComputed() { throw new AssertionError("a getter without a field was called"); }
    }

    public static class LoginPage {
        private final Browser browser = (Browser) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class[]{Browser.class}, (p, m, a) -> { throw new AssertionError("called " + m); });
        public Browser getBrowser() { return browser; }
        public String getTitle() { return browser.getTitle(); }
    }

    public static class StaticBrowserPage {
        public String getTitle() { throw new AssertionError("the page was asked for its title"); }
    }

    public static class NoGetters { private String value = "1"; }

    public static class Node { public Node next; }

    public static class Broken {
        private String x = "1";
        public String getX() { throw new IllegalStateException(); }
        @Override public String toString() { throw new IllegalStateException(); }
    }

    private static String json(final Object value) throws Exception {
        return new ObjectMapper().writeValueAsString(ReportValue.of(value));
    }

    @Test
    void keepsTestData() throws Exception {
        assertEquals("null", json(null));
        assertEquals("\"a\"", json("a"));
        assertEquals("2.5", json(2.5));
        assertEquals("true", json(true));
        assertEquals("\"MONDAY\"", json(DayOfWeek.MONDAY));
        assertEquals("[1,2]", json(Arrays.asList(1, 2)));
        assertEquals("[3]", json(new int[]{3}));
        assertEquals("{\"k\":[\"v\"]}", json(Collections.singletonMap("k", new String[]{"v"})));
        assertEquals("{\"name\":\"Ann\",\"age\":5}", json(new User("Ann")));
        assertEquals("[{\"name\":\"Ann\",\"age\":5}]", json(Collections.singletonList(new User("Ann"))));
    }

    @Test
    void writesOtherObjectsAsText() throws Exception {
        assertEquals("\"2026-01-02\"", json(LocalDate.of(2026, 1, 2)));
        assertEquals("\"Optional[a]\"", json(Optional.of("a")));
        assertEquals("\"NoGetters\"", json(new NoGetters()));
        assertEquals("\"Broken\"", json(new Broken()));
        final Node loop = new Node();
        loop.next = loop;
        assertEquals("\"Node\"", json(loop));
    }

    @Test
    void doesNotCallPageObjects() throws Exception {
        assertEquals("\"LoginPage\"", json(new LoginPage()));
        assertEquals("\"StaticBrowserPage\"", json(new StaticBrowserPage()));
        assertEquals("\"Browser\"", json(new LoginPage().getBrowser()));
    }

    @Test
    void attributesCanAlwaysBeWritten() throws Exception {
        final CaseResult test = new CaseResult("test");
        test.addTestAttribute("day", LocalDate.of(2026, 1, 2));
        test.addTestAttribute("page", new LoginPage());
        test.addTestAttribute("count", 3);
        test.end();
        final Map<?, ?> attributes = (Map<?, ?>) new ObjectMapper().readValue(
                new ObjectMapper().writeValueAsString(test), Map.class).get("testAttributes");
        assertEquals("2026-01-02", attributes.get("day"));
        assertEquals("LoginPage", attributes.get("page"));
        assertEquals(3, attributes.get("count"));
    }

    @Test
    void textOfAnObjectNeverThrows() {
        assertNull(ReportValue.toText(null));
        assertEquals("5", ReportValue.toText(5));
        assertEquals("Broken", ReportValue.toText(new Broken()));
    }
}
