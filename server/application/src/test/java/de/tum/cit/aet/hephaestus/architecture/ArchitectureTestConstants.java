package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.belongToAnyOf;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackModeSource;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.PracticeReviewField;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewCadence;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamReviewSetupPractices;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamReviewSetups;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Centralized constants for all architecture tests.
 *
 * <p>All thresholds and package patterns are defined here to ensure consistency
 * across all architecture test files and prevent drift between tests.
 *
 * <p><b>Thresholds are based on industry best practices (2025):</b>
 * <ul>
 *   <li>Class methods: 25 max (SRP indicator)</li>
 *   <li>Constructor parameters: 12 max for every Spring bean, 5 max for controllers</li>
 *   <li>Interface methods: 8 max (ISP compliance)</li>
 * </ul>
 */
public final class ArchitectureTestConstants {

    private ArchitectureTestConstants() {
        // Prevent instantiation
    }

    // PACKAGE PATTERNS

    /** Base package for all application code. */
    public static final String BASE_PACKAGE = "de.tum.cit.aet.hephaestus";

    /** The adapters of the providers. Every owner keeps its code for a provider below a package with its name. */
    static final String[] PROVIDER_ADAPTERS = {
        BASE_PACKAGE + "..github..",
        BASE_PACKAGE + "..gitlab..",
        BASE_PACKAGE + "..slack..",
        BASE_PACKAGE + "..outline..",
        BASE_PACKAGE + "..figma..",
        BASE_PACKAGE + "..apollon.."
    };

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

    /** The ports that a provider adapter implements or calls. Each owner publishes its own. */
    static final String[] PROVIDER_PORTS = {
        BASE_PACKAGE + ".accounts.identity.spi..",
        BASE_PACKAGE + ".agentruns.spi..",
        BASE_PACKAGE + ".connections",
        BASE_PACKAGE + ".connections.access",
        BASE_PACKAGE + ".connections.event",
        BASE_PACKAGE + ".connections.spi",
        BASE_PACKAGE + ".connections.provider",
        BASE_PACKAGE + ".delivery.spi..",
        BASE_PACKAGE + ".reviews.spi..",
        BASE_PACKAGE + ".work.spi..",
        BASE_PACKAGE + ".workspaces.spi.."
    };

    /** The folders whose interfaces another module implements in an adapter. */
    static final String[] SPI_FOLDERS = {
        BASE_PACKAGE + "..spi..",
        BASE_PACKAGE + ".connections",
        BASE_PACKAGE + ".connections.access",
        BASE_PACKAGE + ".connections.event",
        BASE_PACKAGE + ".connections.provider"
    };

    /**
     * The code that runs a job for a model, outside Reviews: the runtime, the models, and what the Mentor and Work
     * compose and handle for it. Reviews keeps this code beside its other folders.
     */
    static final String[] AGENT_CODE = {
        BASE_PACKAGE + ".agentruns..",
        BASE_PACKAGE + ".aimodels..",
        BASE_PACKAGE + ".mentor.adapter..",
        BASE_PACKAGE + ".mentor.composer..",
        BASE_PACKAGE + ".mentor.context..",
        BASE_PACKAGE + ".mentor.conversation..",
        BASE_PACKAGE + ".mentor.gateway..",
        BASE_PACKAGE + ".mentor.handler..",
        BASE_PACKAGE + ".mentor.job..",
        BASE_PACKAGE + ".mentor.proxy..",
        BASE_PACKAGE + ".mentor.usage..",
        BASE_PACKAGE + ".work.context.."
    };

    /** Activity can read workspace membership and repository scope, but never a workspace's practice settings. */
    static final DescribedPredicate<JavaClass> PRACTICE_CODE = resideInAnyPackage(
                    BASE_PACKAGE + ".agentruns.spi..",
                    BASE_PACKAGE + ".calibration..",
                    BASE_PACKAGE + ".delivery.review..",
                    BASE_PACKAGE + ".delivery.spi..",
                    BASE_PACKAGE + ".mentor..",
                    BASE_PACKAGE + ".operations.research..",
                    BASE_PACKAGE + ".operations.usage..",
                    BASE_PACKAGE + ".practices..",
                    BASE_PACKAGE + ".reviews..",
                    BASE_PACKAGE + ".workspaces.mcp..",
                    BASE_PACKAGE + ".workspaces.practices..",
                    BASE_PACKAGE + ".workspaces.review..")
            .or(belongToAnyOf(
                    FeedbackDestination.class,
                    FeedbackMode.class,
                    FeedbackModeQuery.class,
                    FeedbackModeSource.class,
                    FeedbackPlaces.class,
                    PracticeReviewField.class,
                    ReviewAudience.class,
                    ReviewCadence.class,
                    TeamReviewSetupPractices.class,
                    TeamReviewSetups.class));

    /** The two old top packages that hold only the eight migrations which a released changelog names. */
    public static final Set<String> RELEASED_MIGRATIONS = Set.of("core", "integration");

    /** Where production Java lies: the modules, and the released migrations beside them. */
    public static final List<Path> PRODUCTION_SOURCES =
            List.of(Path.of("src/main/java"), Path.of("src/migrations/java"));

    private static String[] concat(String[] shared, String... more) {
        return Stream.concat(Stream.of(shared), Stream.of(more)).toArray(String[]::new);
    }

    /** Generated code packages to exclude from most checks. */
    public static final String GENERATED_GRAPHQL_PACKAGE = "..graphql..model..";

    // COMPLEXITY THRESHOLDS (Single Responsibility Principle)

    /**
     * Maximum business methods per Spring bean.
     *
     * <p>Excludes getters, setters, equals, hashCode, toString, and constructors.
     * Classes exceeding this should be split into focused beans.
     */
    public static final int MAX_SERVICE_METHODS = 25;

    /**
     * Maximum constructor parameters for every Spring bean.
     *
     * <p>High dependency count indicates the class is doing too much.
     * Consider extracting responsibilities into new services.
     */
    public static final int MAX_SERVICE_DEPENDENCIES = 12;

    /**
     * Maximum constructor parameters for controller classes.
     *
     * <p>Controllers should be thin orchestrators that delegate to services.
     * They should rarely need more than a few service dependencies.
     */
    public static final int MAX_CONTROLLER_DEPENDENCIES = 5;

    // INTERFACE THRESHOLDS (Interface Segregation Principle)

    /**
     * Maximum methods per interface.
     *
     * <p>Large interfaces violate ISP. Consider splitting into smaller,
     * more focused interfaces.
     */
    public static final int MAX_INTERFACE_METHODS = 8;

    /**
     * Maximum methods per SPI (Service Provider Interface).
     *
     * <p>SPIs are implemented by external adapters and should be minimal.
     * Event listener SPIs may have more methods for lifecycle events.
     */
    public static final int MAX_SPI_METHODS = 8;

    // SPRING ANNOTATIONS

    /** Spring @Service annotation fully qualified name. */
    public static final String SPRING_SERVICE = "org.springframework.stereotype.Service";

    /** Spring @RestController annotation fully qualified name. */
    public static final String SPRING_REST_CONTROLLER = "org.springframework.web.bind.annotation.RestController";

    /** Spring @Transactional annotation fully qualified name. */
    public static final String SPRING_TRANSACTIONAL = "org.springframework.transaction.annotation.Transactional";

    /** Spring @Autowired annotation fully qualified name. */
    public static final String SPRING_AUTOWIRED = "org.springframework.beans.factory.annotation.Autowired";

    /** Spring @Configuration annotation fully qualified name. */
    public static final String SPRING_CONFIGURATION = "org.springframework.context.annotation.Configuration";

    /** Spring @Repository annotation fully qualified name. */
    public static final String SPRING_REPOSITORY = "org.springframework.stereotype.Repository";

    // SECURITY ANNOTATIONS

    /** Spring Security @PreAuthorize fully qualified name. */
    public static final String SPRING_PRE_AUTHORIZE = "org.springframework.security.access.prepost.PreAuthorize";

    // TEST NAMING PATTERNS

    /** Pattern for unit test class names. */
    public static final String UNIT_TEST_SUFFIX = "Test";

    /** Pattern for integration test class names. */
    public static final String INTEGRATION_TEST_SUFFIX = "IntegrationTest";

    /** Pattern for live/E2E test class names. */
    public static final String LIVE_TEST_SUFFIX = "LiveTest";
}
