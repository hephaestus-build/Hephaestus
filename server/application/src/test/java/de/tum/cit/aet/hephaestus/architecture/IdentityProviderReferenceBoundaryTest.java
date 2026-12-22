package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import de.tum.cit.aet.hephaestus.connections.connection.SourceProviderNamespaces;
import org.junit.jupiter.api.Test;

/** Work writes its mirrors by provider ID and borrows no managed provider row from Connections. */
class IdentityProviderReferenceBoundaryTest extends HephaestusArchitectureTest {
    @Test
    void workDoesNotBorrowManagedProviderReferencesFromConnections() {
        noClasses()
                .that()
                .resideInAPackage(ArchitectureTestConstants.BASE_PACKAGE + ".work..")
                .should()
                .dependOnClassesThat()
                .haveFullyQualifiedName(SourceProviderNamespaces.class.getName())
                .check(classes);
    }
}
