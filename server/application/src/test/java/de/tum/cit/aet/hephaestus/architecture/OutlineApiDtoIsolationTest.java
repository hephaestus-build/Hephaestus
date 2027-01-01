package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.nameMatching;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/** Work reads document text. Only the adapter may know the generated models or the client that used the key. */
class OutlineApiDtoIsolationTest extends HephaestusArchitectureTest {
    private static final String[] PROVIDER = {
        "..context.integrations.outline.connections.[client|connection|credential]..",
        "..context.integrations.outline.sync.webhooks.ingress.."
    };
    private static final String MODELS = "..context.integrations.outline.connections.client.model..";

    @Test
    void outlineClientStaysInConnections() {
        noClasses()
                .that()
                .resideOutsideOfPackages(
                        "..context.connections..",
                        "..context.integrations.*.connections..",
                        "..context.integrations.*.sync.webhooks.ingress..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(PROVIDER)
                .check(classes);
    }

    @Test
    void outlineWireModelsStayInTheClients() {
        // The shared import excludes the generated clients JAR.
        var adapter = new ClassFileImporter()
                .withImportOption(new ImportOption.DoNotIncludeTests())
                .importPackages("de.tum.cit.aet.hephaestus.context.integrations.outline.connections");
        noClasses()
                .that()
                .resideOutsideOfPackage(MODELS)
                .and(
                        not(
                                nameMatching(
                                        ".*\\.(GrantedOutlineComments|GrantedOutlineContent|OutlineActivity|OutlineApiClient|OutlineResponse)(\\$.*)?")))
                .should()
                .dependOnClassesThat()
                .resideInAPackage(MODELS)
                .check(adapter);
    }
}
