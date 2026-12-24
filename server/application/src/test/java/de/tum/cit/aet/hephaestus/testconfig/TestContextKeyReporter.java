package de.tum.cit.aet.hephaestus.testconfig;

import java.lang.annotation.Annotation;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.RegexPatternTypeFilter;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.BootstrapUtils;
import org.springframework.test.context.BootstrapWith;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.ContextHierarchy;
import org.springframework.test.context.MergedContextConfiguration;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestContextAnnotationUtils;
import org.springframework.test.context.TestExecutionListener;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;

/**
 * Logs which test context each test class uses, so that the integration shards can keep the classes of one context
 * together (docs/contributor/ci-cd.mdx § Integration shards). After each class it logs one line:
 *
 * <pre>hephaestus-test-context=&lt;key&gt; boot=&lt;true|false&gt; dirties=&lt;true|false&gt; order=&lt;n&gt;</pre>
 *
 * <p>Spring's context cache shares a context between two classes when their {@link MergedContextConfiguration}s are
 * equal. Their hash codes use {@link Class#hashCode()}, which differs between JVMs. So the key is the smallest name of
 * all test classes on the class path whose merged configuration equals this class's: Spring's own equality decides the
 * group, and the name is the same in every JVM of one commit.
 *
 * <p>{@code boot} says whether the cache lacked the context before the class ran, {@code dirties} whether the class
 * closes its context, and {@code order} counts the classes of this JVM.
 *
 * <p>Only the integration tier has shards, so only its Gradle task sets {@value #ENABLED}.
 */
public class TestContextKeyReporter implements TestExecutionListener {

    private static final Logger log = LoggerFactory.getLogger(TestContextKeyReporter.class);
    private static final String ENABLED = "hephaestus.test.context-keys";
    private static final String ROOT_PACKAGE = "de.tum.cit.aet.hephaestus";
    private static final List<Class<? extends Annotation>> CONFIGURATION =
            List.of(BootstrapWith.class, ContextConfiguration.class, ContextHierarchy.class);
    private static final AtomicInteger classes = new AtomicInteger();
    private static @Nullable Map<MergedContextConfiguration, String> groups;

    private boolean boot;
    private int order;

    @Override
    public void beforeTestClass(TestContext testContext) {
        if (!Boolean.getBoolean(ENABLED)) return;
        boot = !testContext.hasApplicationContext();
        order = classes.incrementAndGet();
    }

    // After the class, so that the scan's own log lines fall under the levels of the loaded context.
    @Override
    public void afterTestClass(TestContext testContext) {
        if (!Boolean.getBoolean(ENABLED)) return;
        Class<?> testClass = testContext.getTestClass();
        boolean dirties = TestContextAnnotationUtils.findMergedAnnotation(testClass, DirtiesContext.class) != null
                || Arrays.stream(ReflectionUtils.getUniqueDeclaredMethods(testClass))
                        .anyMatch(method -> AnnotatedElementUtils.hasAnnotation(method, DirtiesContext.class));
        log.info("hephaestus-test-context={} boot={} dirties={} order={}", key(testClass), boot, dirties, order);
    }

    private static synchronized String key(Class<?> testClass) {
        Map<MergedContextConfiguration, String> known = groups;
        if (known == null) {
            long start = System.nanoTime();
            known = scan();
            groups = known;
            log.info(
                    "hephaestus-test-context-scan contexts={} millis={}",
                    known.size(),
                    (System.nanoTime() - start) / 1_000_000);
        }
        return known.getOrDefault(merged(testClass), testClass.getName());
    }

    /** The smallest class name of each merged configuration, over every Spring test class below the root package. */
    private static Map<MergedContextConfiguration, String> scan() {
        var scanner = new ClassPathScanningCandidateComponentProvider(false) {
            // Nested test classes are inner classes, which the default rule leaves out.
            @Override
            protected boolean isCandidateComponent(AnnotatedBeanDefinition definition) {
                return definition.getMetadata().isConcrete();
            }
        };
        scanner.addIncludeFilter(new RegexPatternTypeFilter(Pattern.compile(".*Test(\\$.*)?")));
        ClassLoader loader = TestContextKeyReporter.class.getClassLoader();
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        Map<MergedContextConfiguration, String> found = new ConcurrentHashMap<>();
        // Each merged configuration finds its @SpringBootConfiguration with a class path scan. Spring Boot caches the
        // result for each package, so one thread merges all classes of a package, and the threads share the scans.
        Map<String, List<String>> packages = scanner.findCandidateComponents(ROOT_PACKAGE).stream()
                .map(BeanDefinition::getBeanClassName)
                .filter(Objects::nonNull)
                .collect(Collectors.groupingBy(ClassUtils::getPackageName));
        try (ExecutorService pool =
                Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors(), task -> {
                    Thread thread = new Thread(task, "test-context-key-scan");
                    thread.setContextClassLoader(context);
                    return thread;
                })) {
            for (List<String> names : packages.values()) {
                pool.execute(() -> names.forEach(name -> group(name, loader, found)));
            }
        }
        return found;
    }

    private static void group(String name, ClassLoader loader, Map<MergedContextConfiguration, String> found) {
        try {
            Class<?> type = ClassUtils.resolveClassName(name, loader);
            if (CONFIGURATION.stream()
                    .anyMatch(annotation ->
                            TestContextAnnotationUtils.findAnnotationDescriptor(type, annotation) != null)) {
                found.merge(merged(type), name, (a, b) -> a.compareTo(b) <= 0 ? a : b);
            }
        } catch (RuntimeException | LinkageError unusable) {
            // A class whose configuration cannot be merged cannot share a context, so no group needs it.
            log.debug("No test context key for {}", name, unusable);
        }
    }

    private static MergedContextConfiguration merged(Class<?> testClass) {
        return BootstrapUtils.resolveTestContextBootstrapper(testClass).buildMergedContextConfiguration();
    }
}
