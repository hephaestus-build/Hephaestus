package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.RepositoryDefinition;
import org.springframework.stereotype.Component;

/**
 * Each {@link WorkspaceAgnostic} takes an element out of a tenancy check. On a method it also lets that method's SQL
 * reach every workspace, so each one gives a reason that names the bound that replaces the workspace. Type and method
 * annotations count alike: a type annotation still hides the type from the architecture rules.
 */
class WorkspaceAgnosticRatchetTest extends HephaestusArchitectureTest {

    @Test
    void shouldGiveEachBypassAReason() {
        List<String> unexplained = new ArrayList<>();
        for (JavaClass type : classes) {
            type.tryGetAnnotationOfType(WorkspaceAgnostic.class)
                    .filter(annotation -> annotation.value().isBlank())
                    .ifPresent(annotation -> unexplained.add(type.getName()));
            for (JavaMethod method : sourceMethods(type)) {
                method.tryGetAnnotationOfType(WorkspaceAgnostic.class)
                        .filter(annotation -> annotation.value().isBlank())
                        .ifPresent(annotation -> unexplained.add(method.getFullName()));
            }
        }

        assertThat(unexplained).as("@WorkspaceAgnostic without a reason").isEmpty();
    }

    @Test
    void shouldEnterMarkedMethodsThroughSpring() {
        assertThat(classes.stream().flatMap(type -> ineffective(type).stream())).isEmpty();
    }

    private static List<String> ineffective(JavaClass type) {
        var problems = new ArrayList<String>();
        boolean repository = type.isInterface()
                && (type.isAssignableTo(Repository.class) || type.isAnnotatedWith(RepositoryDefinition.class));
        for (var method : sourceMethods(type)) {
            if (!method.isAnnotatedWith(WorkspaceAgnostic.class)) continue;
            var flags = method.getModifiers();
            if (flags.contains(JavaModifier.STATIC)
                    || flags.contains(JavaModifier.PRIVATE)
                    || flags.contains(JavaModifier.FINAL)
                    || type.getModifiers().contains(JavaModifier.FINAL)
                    || !(repository
                            || type.isAnnotatedWith(Component.class)
                            || type.isMetaAnnotatedWith(Component.class))) {
                problems.add(method.getFullName());
            }
            // Spring Data runs default methods on the repository proxy. A component calls itself on the target.
            if (repository) continue;
            for (var call : method.getCallsOfSelf()) {
                var caller = call.getOrigin();
                if (caller.getOwner().equals(type)
                        && !caller.getModifiers().contains(JavaModifier.STATIC)
                        && !caller.getModifiers().contains(JavaModifier.BRIDGE)
                        && !caller.isAnnotatedWith(WorkspaceAgnostic.class)) problems.add(call.getDescription());
            }
        }
        return problems;
    }

    @Test
    void shouldRejectAnUnmanagedStoreAndASelfCall() {
        assertThat(ineffective(classesWithTests.get(Unmanaged.class)))
                .singleElement()
                .asString()
                .contains("read");
        assertThat(ineffective(classesWithTests.get(SelfCall.class)))
                .singleElement()
                .asString()
                .contains("read");
    }

    static class Unmanaged {
        @WorkspaceAgnostic("Test store")
        void read() {}
    }

    @TestComponent
    static class SelfCall {
        void run() {
            read();
        }

        @WorkspaceAgnostic("Test self call")
        void read() {}
    }

    /** javac copies a method's annotations onto the bridge methods it generates for it; count the source method once. */
    private static List<JavaMethod> sourceMethods(JavaClass type) {
        return type.getMethods().stream()
                .filter(method -> !method.getModifiers().contains(JavaModifier.BRIDGE))
                .toList();
    }
}
