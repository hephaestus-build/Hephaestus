package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.INTEGRATION_CODE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.context.entities.items.ReviewPart;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.evidence.ReviewDescriptors;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("architecture")
class ReviewPartCoverageTest {

    private static final Set<SourceKind> DECLARED_KINDS = ReviewDescriptors.all().all().stream()
            .flatMap(d -> d.reviewParts().stream())
            .map(ReviewPart::kind)
            .collect(Collectors.toUnmodifiableSet());

    private static final Set<SourceKind> COLLECTED_KINDS = collectedKinds();

    private static Set<SourceKind> collectedKinds() {
        // The tier's shared import, tests included. A separate import of these packages would sit in the one
        // architecture JVM next to the shared ones.
        return HephaestusArchitectureTest.classesWithTests
                .that(equivalentTo(SourceKind.class)
                        .or(resideInAnyPackage(INTEGRATION_CODE))
                        .or(resideInAnyPackage("de.tum.cit.aet.hephaestus.*.context..")))
                .stream()
                .map(JavaClass::reflect)
                .filter(type -> !type.isInterface() && !Modifier.isAbstract(type.getModifiers()))
                .flatMap(type -> declaredKinds(type).stream())
                .collect(Collectors.toUnmodifiableSet());
    }

    private static Set<SourceKind> declaredKinds(Class<?> type) {
        return Arrays.stream(type.getDeclaredFields())
                .filter(field -> Modifier.isStatic(field.getModifiers()))
                .filter(field -> SourceKind.class.equals(field.getType()))
                .map(ReviewPartCoverageTest::read)
                .collect(Collectors.toUnmodifiableSet());
    }

    private static SourceKind read(Field field) {
        try {
            field.setAccessible(true);
            return (SourceKind) field.get(null);
        } catch (IllegalAccessException exception) {
            throw new AssertionError("Cannot read " + field, exception);
        }
    }

    @Test
    void collectedAndDeclaredSourcesAgree() {
        assertThat(COLLECTED_KINDS).containsExactlyInAnyOrderElementsOf(DECLARED_KINDS);
    }
}
