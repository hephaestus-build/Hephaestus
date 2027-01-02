package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.belongToAnyOf;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewCadence;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/** The packages, types and annotations that several architecture tests name. */
public final class ArchitectureTestConstants {

    private ArchitectureTestConstants() {
        // Prevent instantiation
    }

    // PACKAGE PATTERNS

    /** Base package for all application code. */
    public static final String BASE_PACKAGE = "de.tum.cit.aet.hephaestus";

    /** The adapters of the providers. Every owner keeps its code for a provider below a package with its name. */
    static final String[] PROVIDER_ADAPTERS = ProviderAdapters.TOOLS.stream()
            .map(tool -> BASE_PACKAGE + ".." + tool + "..")
            .toArray(String[]::new);

    /** The adapters and the code that their provider families share: source control, chat, documents, submissions. */
    static final String[] PROVIDER_CODE = concat(
            PROVIDER_ADAPTERS,
            BASE_PACKAGE + "..scm..",
            BASE_PACKAGE + ".context.integrations.git..",
            BASE_PACKAGE + ".context.entities.items.chat..",
            BASE_PACKAGE + ".context.entities.items.docs..",
            BASE_PACKAGE + "..submission..");

    /** The provider code, and the neutral code that connects, reads and syncs for every provider. */
    static final String[] INTEGRATION_CODE = concat(
            PROVIDER_CODE,
            BASE_PACKAGE + ".accounts.account.people..",
            BASE_PACKAGE + ".accounts.identities..",
            BASE_PACKAGE + ".accounts.signin.auth..",
            BASE_PACKAGE + ".accounts.signin.web..",
            BASE_PACKAGE + ".context.connections..",
            BASE_PACKAGE + ".reviews.triggers.events..",
            BASE_PACKAGE + ".context.queries..",
            BASE_PACKAGE + ".context.evidence.fabric..",
            BASE_PACKAGE + ".context.entities.items.item..",
            BASE_PACKAGE + ".context.entities.events..",
            BASE_PACKAGE + ".context.entities.items.registry..",
            BASE_PACKAGE + ".context.entities.items.spi..",
            BASE_PACKAGE + ".context.sync..",
            BASE_PACKAGE + ".organizations.workspaces.resource..");

    /**
     * The code that runs a job for a model, outside Reviews: the runtime, the models, and what the Mentor and Work
     * compose and handle for it. Reviews keeps this code beside its other folders.
     */
    static final String[] AGENT_CODE = {
        BASE_PACKAGE + ".ai..",
        BASE_PACKAGE + ".mentoring.conversations",
        BASE_PACKAGE + ".mentoring.conversations.[adapter|spi|turn|web]..",
        BASE_PACKAGE + ".mentoring.sessions.web..",
        BASE_PACKAGE + ".mentoring.[sessions|privacy].adapter..",
        BASE_PACKAGE + ".plans.privacy.."
    };

    /** Activity can read workspace membership and repository scope, but never a workspace's practice settings. */
    static final DescribedPredicate<JavaClass> PRACTICE_CODE = resideInAnyPackage(
                    BASE_PACKAGE + ".ai.models.spi..",
                    BASE_PACKAGE + ".context.commands.spi..",
                    BASE_PACKAGE + ".mentoring..",
                    BASE_PACKAGE + ".plans..",
                    BASE_PACKAGE + ".evaluation..",
                    BASE_PACKAGE + ".operations.installation.usage..",
                    BASE_PACKAGE + ".learning..",
                    BASE_PACKAGE + ".reviews..",
                    BASE_PACKAGE + ".evaluation.cases..",
                    BASE_PACKAGE + ".organizations.workspaces.mcp..")
            .or(belongToAnyOf(ReviewAudience.class, ReviewCadence.class));

    /** Where production Java lies: the production modules. */
    public static final List<Path> PRODUCTION_SOURCES = List.of(Path.of("src/main/java"));

    private static String[] concat(String[] shared, String... more) {
        return Stream.concat(Stream.of(shared), Stream.of(more)).toArray(String[]::new);
    }
}
