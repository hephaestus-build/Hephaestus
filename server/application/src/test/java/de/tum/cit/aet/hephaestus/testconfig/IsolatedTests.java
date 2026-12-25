package de.tum.cit.aet.hephaestus.testconfig;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLocksProvider;
import org.junit.jupiter.api.parallel.Resources;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * The integration test classes that do not run beside others yet, from {@code isolated-tests.txt}. Each one runs alone,
 * after the others, and {@link DatabaseTestUtils#cleanDatabase()} empties the database for it. Every other class makes
 * its own workspaces and people and keeps the rows that it finds.
 *
 * <p>Two classes that set the same mock do not run beside each other: a mock of {@link SharedTestDoubles}, or one that
 * replaces the same bean with {@link MockitoBean} or {@link MockitoSpyBean}. Their application has it once, and each of
 * them tells it what to answer. Spring resets only the second kind after a test.
 *
 * <p>The list only gets shorter. A test of something that the whole instance has once carries
 * {@link org.junit.jupiter.api.parallel.Isolated} with its reason instead.
 */
public final class IsolatedTests implements ResourceLocksProvider {

    private static final Set<String> NAMES = read();

    @Override
    public Set<Lock> provideForClass(Class<?> testClass) {
        if (contains(testClass)) return Set.of(new Lock(Resources.GLOBAL, ResourceAccessMode.READ_WRITE));
        return mocks(testClass)
                .map(type -> new Lock(type.getName(), ResourceAccessMode.READ_WRITE))
                .collect(Collectors.toUnmodifiableSet());
    }

    /** The types of the mocks that the class sets. */
    private static Stream<Class<?>> mocks(Class<?> testClass) {
        var shared = Arrays.stream(SharedTestDoubles.class.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(Primary.class))
                .map(Method::getReturnType)
                .collect(Collectors.toUnmodifiableSet());
        return Stream.<Class<?>>iterate(testClass, Objects::nonNull, Class::getSuperclass)
                .flatMap(type -> Stream.concat(
                        Arrays.stream(type.getDeclaredFields())
                                .filter(field -> shared.contains(field.getType())
                                        || field.isAnnotationPresent(MockitoBean.class)
                                        || field.isAnnotationPresent(MockitoSpyBean.class))
                                .<Class<?>>map(Field::getType),
                        Stream.concat(
                                        Arrays.stream(type.getDeclaredAnnotationsByType(MockitoBean.class))
                                                .map(MockitoBean::types),
                                        Arrays.stream(type.getDeclaredAnnotationsByType(MockitoSpyBean.class))
                                                .map(MockitoSpyBean::types))
                                .flatMap(Arrays::stream)))
                .distinct();
    }

    static boolean contains(Class<?> testClass) {
        return NAMES.contains(topLevel(testClass).getName());
    }

    static Class<?> topLevel(Class<?> testClass) {
        Class<?> type = testClass;
        for (Class<?> outer = type.getEnclosingClass(); outer != null; outer = outer.getEnclosingClass()) type = outer;
        return type;
    }

    private static Set<String> read() {
        try (var list = Objects.requireNonNull(
                IsolatedTests.class.getResourceAsStream("/isolated-tests.txt"), "isolated-tests.txt")) {
            return new String(list.readAllBytes(), StandardCharsets.UTF_8)
                    .lines()
                    .map(line -> line.replaceFirst("#.*", "").strip())
                    .filter(name -> !name.isEmpty())
                    .collect(Collectors.toUnmodifiableSet());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
