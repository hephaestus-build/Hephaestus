package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.nameMatching;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

/**
 * The generated Outline vendor models ({@code connections.provider.outline.client.model}) are an implementation
 * detail of the client that speaks to Outline, of the sync boundary that maps them onto the
 * {@code outline_document} mirror, of the collection admin control plane that verifies registrations
 * against the live {@code collections.list} and captures catalog fields server-side, of the lifecycle
 * registrar whose self-heal diffs the stored subscription id against {@code webhookSubscriptions.list},
 * and of the webhook handler that parses a delivery's pre-authenticated {@code payload.model}. Nothing
 * else — and in particular no agent read-path or content provider — is allowed to touch them, so the
 * vendor's wire shape can never leak past the extract/load seam even though it is now spec-generated.
 */
class OutlineApiDtoIsolationTest extends HephaestusArchitectureTest {

    /** The client and registrar classes with their tests, by name: the connection flow of Outline shares their package. */
    private static final String CLIENT =
            ".*\\.(connections(?:\\.provider)?\\.outline(?:\\.[a-z]+)?|work\\.outline\\.lifecycle)\\."
                    + "(OutlineApiClient|OutlineContentClient|OutlineWebhookClient|OutlineResponse"
                    + "|OutlineWebhookSubscriptionRegistrar|OutlineResourceAdapter|OutlineWebhookSubscriptionRegistrarTest|OutlineClientModels"
                    + "|OutlineWebhookAddressIntegrationTest|OutlineApiClientAnswersTest"
                    + "|OutlineApiFixtureDeserializationTest|OutlineDeserializationToleranceTest)(\\$.*)?";

    @Test
    void outlineWireModelsStayOnTheExtractSeam() {
        ArchRule rule = classes()
                .that()
                .resideInAPackage("..connections.provider.outline.client.model..")
                .should()
                .onlyBeAccessed()
                .byClassesThat(resideInAnyPackage(
                                "..connections.provider.outline.client.model..",
                                "..work.outline.sync..",
                                "..work.outline.collection..",
                                "..work.outline.webhook..")
                        .or(nameMatching(CLIENT)))
                .because(
                        "Outline wire models are an implementation detail of the client and its sync, collection-admin, "
                                + "lifecycle-registrar, and webhook consumers on the extract seam; they must not leak into the "
                                + "agent read path or any other module");
        // Its own import: the wire models live in the generated-clients JAR, which the shared import leaves out. Local,
        // so the architecture JVM drops it after this test.
        JavaClasses outline = new ClassFileImporter()
                .importPackages(
                        "de.tum.cit.aet.hephaestus.connections.outline.client",
                        "de.tum.cit.aet.hephaestus.connections.provider.outline",
                        "de.tum.cit.aet.hephaestus.work.outline");
        rule.check(outline);
    }
}
