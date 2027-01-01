package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.belongToAnyOf;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewCadence;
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
            BASE_PACKAGE + ".work.chat..",
            BASE_PACKAGE + ".work.docs..",
            BASE_PACKAGE + "..submission..");

    /** The provider code, and the neutral code that connects, reads and syncs for every provider. */
    static final String[] INTEGRATION_CODE = concat(
            PROVIDER_CODE,
            BASE_PACKAGE + ".accounts.identity..",
            BASE_PACKAGE + ".connections..",
            BASE_PACKAGE + ".reviews.events..",
            BASE_PACKAGE + ".work.api..",
            BASE_PACKAGE + ".work.fabric..",
            BASE_PACKAGE + ".work.item..",
            BASE_PACKAGE + ".work.itemevent..",
            BASE_PACKAGE + ".work.registry..",
            BASE_PACKAGE + ".work.spi..",
            BASE_PACKAGE + ".work.sync..",
            BASE_PACKAGE + ".workspaces.resource..");

    /**
     * The code that runs a job for a model, outside Reviews: the runtime, the models, and what the Mentor and Work
     * compose and handle for it. Reviews keeps this code beside its other folders.
     */
    static final String[] AGENT_CODE = {
        BASE_PACKAGE + ".ai..",
        BASE_PACKAGE + ".mentoring.adapter..",
        BASE_PACKAGE + ".mentoring.context..",
        BASE_PACKAGE + ".mentoring.conversation..",
        BASE_PACKAGE + ".mentoring.handler..",
        BASE_PACKAGE + ".mentoring.usage..",
        BASE_PACKAGE + ".work.context.."
    };

    /** Activity can read workspace membership and repository scope, but never a workspace's practice settings. */
    static final DescribedPredicate<JavaClass> PRACTICE_CODE = resideInAnyPackage(
                    BASE_PACKAGE + ".ai.spi..",
                    BASE_PACKAGE + ".actions.spi..",
                    BASE_PACKAGE + ".mentoring..",
                    BASE_PACKAGE + ".operations.research..",
                    BASE_PACKAGE + ".operations.usage..",
                    BASE_PACKAGE + ".practices..",
                    BASE_PACKAGE + ".reviews..",
                    BASE_PACKAGE + ".workspaces.mcp..")
            .or(belongToAnyOf(ReviewAudience.class, ReviewCadence.class));

    /** Where production Java lies: the modules, and the Java migrations beside them. */
    public static final List<Path> PRODUCTION_SOURCES =
            List.of(Path.of("src/main/java"), Path.of("src/migrations/java"));

    private static String[] concat(String[] shared, String... more) {
        return Stream.concat(Stream.of(shared), Stream.of(more)).toArray(String[]::new);
    }
}
