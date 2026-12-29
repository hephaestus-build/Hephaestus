package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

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

    /** javac copies a method's annotations onto the bridge methods it generates for it; count the source method once. */
    private static List<JavaMethod> sourceMethods(JavaClass type) {
        return type.getMethods().stream()
                .filter(method -> !method.getModifiers().contains(JavaModifier.BRIDGE))
                .toList();
    }
}
