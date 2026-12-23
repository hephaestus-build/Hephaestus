package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * An interface that only Work uses does not lie in Connections. Connections must call it, implement it or name it in
 * its own code; otherwise it is a contract between two classes of Work, and lies there.
 */
class ConnectionsInterfaceOwnerArchTest extends HephaestusArchitectureTest {
    private static final String CONNECTIONS = "connections";
    private static final String WORK = "work";

    @Test
    void shouldKeepNoInterfaceInConnectionsThatOnlyWorkUses() {
        var interfaces = classes.stream()
                .filter(type -> type.isInterface() && !type.isAnnotation() && CONNECTIONS.equals(module(type)))
                .toList();
        assertThat(interfaces).isNotEmpty();

        assertThat(interfaces.stream()
                        .filter(type -> users(type).equals(Set.of(WORK)))
                        .map(JavaClass::getName))
                .as("interfaces of Connections that only Work uses. Move each to Work. Delete one that has a single"
                        + " implementation and a single caller")
                .isEmpty();
    }

    /** The modules that depend on the interface. What the same source file holds does not count as a use. */
    private static Set<String> users(JavaClass type) {
        return type.getDirectDependenciesToSelf().stream()
                .map(Dependency::getOriginClass)
                .filter(HephaestusArchitectureTest::inProduction)
                .filter(origin -> !file(origin).equals(file(type)))
                .map(ConnectionsInterfaceOwnerArchTest::module)
                .collect(Collectors.toSet());
    }

    private static JavaClass file(JavaClass type) {
        return type.getEnclosingClass()
                .map(ConnectionsInterfaceOwnerArchTest::file)
                .orElse(type);
    }

    private static String module(JavaClass type) {
        String inside = type.getPackageName().substring(BASE_PACKAGE.length());
        return inside.isEmpty() ? "" : inside.split("\\.", 3)[1];
    }
}
