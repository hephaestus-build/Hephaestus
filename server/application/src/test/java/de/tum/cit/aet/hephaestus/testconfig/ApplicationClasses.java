package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.Application;
import java.io.IOException;
import java.lang.annotation.Annotation;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.core.type.filter.TypeFilter;
import org.springframework.util.ClassUtils;

/** The application's own classes, for rules that read compiled classes without a Spring context. */
public final class ApplicationClasses {

    // Compared as text: URL.equals resolves host names.
    private static final String MAIN_CLASSES = Application.class
            .getProtectionDomain()
            .getCodeSource()
            .getLocation()
            .toExternalForm();

    /** By annotation or supertype: a scan reads every class file, and some tests ask again before each case. */
    private static final Map<Class<?>, List<Class<?>>> SCANS = new ConcurrentHashMap<>();

    private ApplicationClasses() {}

    /** Whether the application has this class, and not the tests. */
    public static boolean contain(Class<?> type) {
        var source = type.getProtectionDomain().getCodeSource();
        return source != null && MAIN_CLASSES.equals(source.getLocation().toExternalForm());
    }

    /**
     * Every main class that carries {@code annotation}, directly or as a meta-annotation, also one whose condition this
     * bare environment turns off, such as the Slack and Outline controllers. Test classes are left out.
     */
    public static List<Class<?>> annotatedWith(Class<? extends Annotation> annotation) {
        return SCANS.computeIfAbsent(annotation, key -> scan(new AnnotationTypeFilter(annotation)));
    }

    /** Every main class that implements {@code type}, without the abstract ones and the test classes. */
    public static List<Class<?>> implementing(Class<?> type) {
        return SCANS.computeIfAbsent(type, key -> scan(new AssignableTypeFilter(type)));
    }

    private static List<Class<?>> scan(TypeFilter filter) {
        // Overridden rather than filtered: the default check also drops classes whose conditions are off here.
        var scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(MetadataReader reader) throws IOException {
                return filter.match(reader, getMetadataReaderFactory());
            }

            // The default leaves out inner, local and anonymous classes, which a rule must see too.
            @Override
            protected boolean isCandidateComponent(AnnotatedBeanDefinition definition) {
                return definition.getMetadata().isConcrete();
            }
        };
        return scanner.findCandidateComponents(Application.class.getPackageName()).stream()
                .<Class<?>>map(candidate ->
                        ClassUtils.resolveClassName(Objects.requireNonNull(candidate.getBeanClassName()), null))
                .filter(ApplicationClasses::contain)
                .toList();
    }
}
