package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import de.tum.cit.aet.hephaestus.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventDispatch;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * The inbox finds the handler of an event in its one registry. A class that looks like a handler and is none would receive
 * nothing, and no test would show it.
 */
class ProviderEventHandlerArchTest extends HephaestusArchitectureTest {

    private static final String INBOX = ProviderEventDispatch.class.getPackageName();
    private static final List<String> TOOLS = List.of("github", "gitlab", "slack", "outline");

    /**
     * Simple names of the deleted registries. A class with such a name in any package brings one of them back.
     */
    private static final List<String> DELETED_LEGACY_NAMES = List.of(
            "GitHubMessageHandler",
            "GitHubMessageHandlerRegistry",
            "GitLabMessageHandler",
            "GitLabMessageHandlerRegistry");

    @Test
    void deletedLegacyClassesDoNotReappear() {
        List<String> reintroduced = classes.stream()
                .filter(type -> DELETED_LEGACY_NAMES.contains(type.getSimpleName()))
                .map(JavaClass::getFullName)
                .collect(Collectors.toList());

        assertThat(reintroduced)
                .as("Legacy per-kind GitHub/GitLab message-handler registries are deleted; "
                        + "re-introducing them under any of these names splits the routing surface.")
                .isEmpty();
    }

    /** Each class with the name of a handler in the code of a tool, so also a new class of a tool that is new. */
    private static final DescribedPredicate<JavaClass> NAMED_LIKE_A_HANDLER = DescribedPredicate.describe(
            "are named like the handler of an event of a tool",
            type -> TOOLS.stream().anyMatch(tool -> isBelow(type, tool))
                    && type.getSimpleName().matches(".*(Event|Message)Handler"));

    @Test
    void shouldBindEachHandlerOfAToolToTheOneRegistry() {
        for (String tool : TOOLS) {
            assertThat(classes.stream().filter(type -> isBelow(type, tool)).filter(NAMED_LIKE_A_HANDLER))
                    .as("handlers of %s", tool)
                    .isNotEmpty();
        }
        classes()
                .that(NAMED_LIKE_A_HANDLER)
                .should()
                .implement(EventHandler.class)
                .because("the registry of the inbox collects only this type")
                .check(classes);
    }

    /** A base class would give a tool a second way to handle an event, with an attempt that nobody sees. */
    @Test
    void shouldExtendNoClassOfTheInbox() {
        noClasses()
                .that()
                .resideOutsideOfPackage(INBOX)
                .should(extendAClassOfTheInbox())
                .because("a handler implements the interface and gets the attempt as an argument")
                .check(classes);
    }

    private static ArchCondition<JavaClass> extendAClassOfTheInbox() {
        return new ArchCondition<>("extend a class of the inbox") {
            @Override
            public void check(JavaClass type, ConditionEvents events) {
                type.getAllRawSuperclasses().stream()
                        .filter(parent -> parent.getPackageName().equals(INBOX))
                        .forEach(parent -> events.add(
                                SimpleConditionEvent.satisfied(type, type.getName() + " extends " + parent.getName())));
            }
        };
    }

    private static boolean isBelow(JavaClass type, String tool) {
        return type.getPackageName().startsWith(ArchitectureTestConstants.BASE_PACKAGE)
                && (type.getPackageName() + ".").contains("." + tool + ".");
    }
}
