package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.properties.CanBeAnnotated;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookController;
import de.tum.cit.aet.hephaestus.mentor.slack.interactivity.SlackInteractivityController;
import jakarta.persistence.Entity;
import java.lang.reflect.AnnotatedElement;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Pins the integration cutover so a future commit cannot silently re-introduce:
 * <ol>
 *   <li>A {@code gitprovider} package beside {@code work.scm}.</li>
 *   <li>A webhook controller for one provider beside the one for all of them.</li>
 *   <li>Denormalised SCM columns on {@code Workspace} that the Connection registry owns.</li>
 * </ol>
 */
class IntegrationCutoverPinsTest extends HephaestusArchitectureTest {

    @Test
    @DisplayName("no class resides in the legacy gitprovider package")
    void noClassResidesInGitProviderPackage() {
        ArchRule rule = noClasses()
                .should()
                .resideInAPackage("..gitprovider..")
                .because("gitprovider/ is now work.scm/; re-introducing it forks the module graph");
        rule.check(classes);
    }

    /**
     * A provider delivers through {@link WebhookController}, which gives each request to the check of its adapter. A
     * controller of an adapter would decide for itself what it reads and stores before that check. A click on a button
     * that Hephaestus sent to Slack is no event of a provider.
     */
    @Test
    void shouldReceiveTheDeliveriesOfEachProviderInOneController() {
        var receivers = new HashSet<Class<?>>();
        for (JavaClass type : classes) {
            for (JavaMethod method : type.getMethods()) {
                if (!method.isMetaAnnotatedWith(RequestMapping.class)) continue;
                var owner = type.reflect();
                for (String prefix : paths(owner)) {
                    for (String path : paths(method.reflect())) {
                        if ((prefix + "/" + path).matches("/*webhooks(/.*)?")) receivers.add(owner);
                    }
                }
            }
        }

        assertThat(receivers).containsExactlyInAnyOrder(WebhookController.class, SlackInteractivityController.class);
    }

    private static List<String> paths(AnnotatedElement mapped) {
        var mapping = AnnotatedElementUtils.findMergedAnnotation(mapped, RequestMapping.class);
        return mapping == null || mapping.path().length == 0 ? List.of("") : List.of(mapping.path());
    }

    /**
     * Forbid denormalised connection columns from appearing on JPA entities
     * in {@code ..workspace..}. The Connection registry owns this data; re-declaring
     * them on the entity recreates a dual-source-of-truth bug. DTOs keep these field
     * names on the wire and are out of scope (entity-only filter below).
     */
    @Test
    @DisplayName("Workspace entity does not re-declare legacy Connection-owned fields")
    void noLegacyFieldsOnWorkspace() {
        Set<String> forbiddenFieldNames = Set.of(
                "installationId",
                "accessToken",
                "gitProviderMode",
                "slackToken",
                "slackSigningSecret",
                "installationLinkedAt",
                "gitlabGroupId",
                "gitlabWebhookId",
                "serverUrl");

        ArchCondition<JavaField> notCarryLegacyName =
                new ArchCondition<>("not carry the name of a legacy Connection-owned column") {
                    @Override
                    public void check(JavaField field, ConditionEvents events) {
                        if (forbiddenFieldNames.contains(field.getName())) {
                            events.add(SimpleConditionEvent.violated(
                                    field,
                                    String.format(
                                            "%s re-introduces a legacy Connection-owned field name on a JPA "
                                                    + "entity — the Connection registry now owns this data.",
                                            field.getFullName())));
                        }
                    }
                };

        // Compose entity-AND-workspace-package via DescribedPredicate#and — chaining two
        // `.areDeclaredInClassesThat()` fluents on the ArchRule builder ORs them and would
        // sweep DTOs/context records that legitimately keep these field names on the wire.
        DescribedPredicate<JavaClass> entityInWorkspace = JavaClass.Predicates.resideInAnyPackage(
                        BASE_PACKAGE + ".workspaces..", BASE_PACKAGE + "..workspace..")
                .and(CanBeAnnotated.Predicates.annotatedWith(Entity.class));
        ArchRule rule = fields().that()
                .areDeclaredInClassesThat(entityInWorkspace)
                .should(notCarryLegacyName)
                .because("the Connection registry owns these fields; re-declaring them on a JPA entity "
                        + "in the workspace package would re-create the dual-source-of-truth bug");
        rule.check(classes);
    }
}
