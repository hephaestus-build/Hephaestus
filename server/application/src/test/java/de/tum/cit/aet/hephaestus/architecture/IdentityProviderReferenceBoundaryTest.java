package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import de.tum.cit.aet.hephaestus.context.connections.connection.SourceProviderNamespaces;
import org.junit.jupiter.api.Test;

/** Work borrows no managed provider row from Connections. */
class IdentityProviderReferenceBoundaryTest extends HephaestusArchitectureTest {
    @Test
    void workDoesNotBorrowManagedProviderReferencesFromConnections() {
        noClasses()
                .that()
                .resideInAnyPackage(
                        "..context.access..",
                        "..context.commands..",
                        "..context.queries..",
                        "..context.entities..",
                        "..context.integrations.git..",
                        "..context.evidence..",
                        "..context.sync..")
                .should()
                .dependOnClassesThat()
                .haveFullyQualifiedName(SourceProviderNamespaces.class.getName())
                .check(classes);
    }
}
