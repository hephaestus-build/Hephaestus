package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchRule;
import de.tum.cit.aet.hephaestus.integration.core.events.BotCommandReceivedEvent;
import de.tum.cit.aet.hephaestus.integration.core.spi.SourceControlContract;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmPullRequestItems;
import de.tum.cit.aet.hephaestus.work.integration.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.integration.core.item.Item;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.RepositoryCheckouts;
import org.junit.jupiter.api.Test;

/**
 * The mentoring modules speak about people, records and threads, never about source control or one provider (ADR
 * 0138). They reach a provider only through the neutral ports of {@code integration.core}, and the adapters translate.
 */
class DomainNeutralityArchTest extends HephaestusArchitectureTest {
    /** Source-control shapes that sit in the shared integration kernel, outside the adapter packages. */
    private static final DescribedPredicate<JavaClass> SOURCE_CONTROL_CONTRACTS = DescribedPredicate.describe(
            "source-control contracts of the shared integration kernel",
            type -> type.isAnnotatedWith(SourceControlContract.class));

    /**
     * Every integration package except the neutral kernel: provider adapters, provider families such as
     * {@code integration.chat}, and host adapters such as {@code integration.figma}. Their vendor libraries too.
     */
    private static final DescribedPredicate<JavaClass> PROVIDER_CODE = resideInAnyPackage(
                    BASE_PACKAGE
                            + ".[agentruns.integration|connections.integration|delivery.integration|integration|mentor.integration|reviews.integration|work.integration|workspaces.integration]..",
                    "org.kohsuke.github..",
                    "org.gitlab4j..",
                    "com.slack.api..")
            .and(
                    not(
                            resideInAPackage(
                                    BASE_PACKAGE
                                            + ".[agentruns.integration.core|connections.integration.core|delivery.integration.core|integration.core|reviews.integration.core|work.integration.core|workspaces.integration.core]..")))
            .as("provider adapters, provider families and their vendor libraries");

    @Test
    void shouldKeepTheMentoringModulesFreeOfSourceControlAndProviderAdapters() {
        neutrality(MentoringModules.CODE).check(classes);
    }

    @Test
    void shouldRefuseAProviderAdapterAndASourceControlContractOfTheSharedKernel() {
        var fixtures = DescribedPredicate.<JavaClass>describe(
                "neutrality fixtures",
                type -> type.getName().startsWith(DomainNeutralityArchTest.class.getName() + "$"));
        assertThat(neutrality(fixtures)
                        .evaluate(classesWithTests)
                        .getFailureReport()
                        .getDetails())
                .anySatisfy(detail -> assertThat(detail).contains("UsesAReviewCommand", "BotCommandReceivedEvent"))
                .anySatisfy(detail -> assertThat(detail).contains("UsesANewContract", "NewSourceControlContract"))
                .anySatisfy(detail -> assertThat(detail).contains("UsesACheckout", "RepositoryCheckouts"))
                .anySatisfy(detail -> assertThat(detail).contains("UsesAnAdapter", "ScmPullRequestItems"))
                .anySatisfy(detail -> assertThat(detail).contains("UsesAFamily", "ThreadEvents"))
                .noneSatisfy(detail -> assertThat(detail).contains("NeutralClass"))
                .noneSatisfy(detail -> assertThat(detail).contains("UsesTheKernel"));
    }

    private static ArchRule neutrality(DescribedPredicate<JavaClass> subjects) {
        return noClasses()
                .that(subjects)
                .should()
                .dependOnClassesThat(PROVIDER_CODE)
                .orShould()
                .dependOnClassesThat(SOURCE_CONTROL_CONTRACTS)
                .because(
                        "an adapter maps its provider onto the neutral ports of integration.core, so a mentoring module"
                                + " names no provider and no provider family");
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class UsesAReviewCommand {
        long item(BotCommandReceivedEvent command) {
            return command.itemId();
        }
    }

    @SourceControlContract
    private record NewSourceControlContract(long mergeRequestId) {}

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class UsesANewContract {
        long id(NewSourceControlContract contract) {
            return contract.mergeRequestId();
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class UsesACheckout {
        Object checkouts(RepositoryCheckouts checkouts) {
            return checkouts;
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class UsesAnAdapter {
        Object items(ScmPullRequestItems items) {
            return items;
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class UsesAFamily {
        Object events(ThreadEvents events) {
            return events;
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class UsesTheKernel {
        Object item(Item item) {
            return item;
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class NeutralClass {
        long id() {
            return 1L;
        }
    }
}
