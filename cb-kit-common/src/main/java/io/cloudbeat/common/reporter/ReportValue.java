package io.cloudbeat.common.reporter;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.BeanDescription;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationConfig;
import com.fasterxml.jackson.databind.introspect.AnnotatedMethod;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.BeanPropertyWriter;
import com.fasterxml.jackson.databind.ser.BeanSerializerModifier;

import java.beans.Introspector;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Turns any object of a test (a method parameter, an attribute) into a value that can always be written to the
 * results. Test data stays data. Other objects, such as a WebDriver, a page object or JUnit's TestInfo, become a
 * short text: writing them out would call their getters, which may drive the browser, and one that cannot be written
 * loses the results of the whole run.
 */
public final class ReportValue {
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .setSerializationInclusion(JsonInclude.Include.NON_NULL)
            .registerModule(new SimpleModule().setSerializerModifier(new StoredPropertiesOnly()));

    private ReportValue() { }

    public static Object of(final Object value) {
        if (value == null || isSimple(value))
            return value;
        try {
            if (isData(value, Collections.newSetFromMap(new IdentityHashMap<>())))
                return MAPPER.valueToTree(value);
        }
        catch (Throwable ignore) { }    // e.g. a class without getters, or a getter that throws
        return describe(value);
    }

    /** The text of an object; reporting must not fail a test because its toString() does. */
    public static String toText(final Object value) {
        try {
            return value != null ? value.toString() : null;
        }
        catch (Throwable e) {
            return value.getClass().getSimpleName();
        }
    }

    private static String describe(final Object value) {
        final Class<?> type = value.getClass();
        // toString() of a proxy may do anything, e.g. look the element of a page factory up in the browser
        if (Proxy.isProxyClass(type))
            return type.getInterfaces().length > 0 ? type.getInterfaces()[0].getSimpleName() : "Proxy";
        try {
            // "LoginPage" instead of "com.acme.LoginPage@1f2e3d", which is another text in every run
            if (type.getMethod("toString").getDeclaringClass() == Object.class)
                return type.getSimpleName();
        }
        catch (Throwable ignore) { }
        return toText(value);
    }

    private static boolean isSimple(final Object value) {
        return value instanceof String || value instanceof Boolean || value instanceof Character
                || (value instanceof Number && value.getClass().getName().startsWith("java."));
    }

    /** Whether the object consists of plain values only. Decided by its fields, without calling its methods. */
    private static boolean isData(final Object value, final Set<Object> parents) {
        if (value == null || isSimple(value) || value instanceof Enum || value instanceof Date || value instanceof UUID)
            return true;
        if (Proxy.isProxyClass(value.getClass()) || !parents.add(value))    // it contains itself
            return false;
        final boolean data = hasOnlyData(value, value.getClass(), parents);
        parents.remove(value);
        return data;
    }

    private static boolean hasOnlyData(final Object value, final Class<?> type, final Set<Object> parents) {
        if (type.isArray())
            return type.getComponentType().isPrimitive() || areData((Object[]) value, parents);
        final String name = type.getName();
        if (name.startsWith("java.util.")) {
            if (value instanceof Map)
                return areData(((Map<?, ?>) value).keySet().toArray(), parents)
                        && areData(((Map<?, ?>) value).values().toArray(), parents);
            return value instanceof Collection && areData(((Collection<?>) value).toArray(), parents);
        }
        if (isPlatformClass(name) || name.startsWith("org.openqa.selenium.") || name.startsWith("io.appium."))
            return false;
        boolean hasFields = false;
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            if (c.getName().equals("java.lang.Record"))
                break;
            if (isPlatformClass(c.getName()))
                return false;
            for (final Field field : c.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic())
                    continue;
                hasFields = true;
                if (field.getType().isPrimitive())
                    continue;
                try {
                    field.setAccessible(true);
                    if (!isData(field.get(value), parents))
                        return false;
                }
                catch (Throwable e) {
                    return false;
                }
            }
        }
        return hasFields;
    }

    private static boolean areData(final Object[] values, final Set<Object> parents) {
        for (final Object value : values)
            if (!isData(value, parents))
                return false;
        return true;
    }

    private static boolean isPlatformClass(final String name) {
        return name.startsWith("java.") || name.startsWith("javax.") || name.startsWith("jdk.") || name.startsWith("sun.");
    }

    /** Leaves out getters without a field of that name: they compute something, on a page object maybe in the browser. */
    private static final class StoredPropertiesOnly extends BeanSerializerModifier {
        @Override
        public List<BeanPropertyWriter> changeProperties(
                final SerializationConfig config, final BeanDescription bean, final List<BeanPropertyWriter> properties) {
            return properties.stream()
                    .filter(p -> !(p.getMember() instanceof AnnotatedMethod)
                            || hasField(bean.getBeanClass(), p.getMember().getName()))
                    .collect(Collectors.toList());
        }

        private static boolean hasField(final Class<?> type, final String getter) {
            final String property = Introspector.decapitalize(getter.replaceFirst("^(get|is)(?=[A-Z_])", ""));
            for (Class<?> c = type; c != null; c = c.getSuperclass())
                for (final Field field : c.getDeclaredFields())
                    if (field.getName().equalsIgnoreCase(property) || field.getName().equals(getter))
                        return true;
            return false;
        }
    }
}
