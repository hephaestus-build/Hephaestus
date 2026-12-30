package de.tum.cit.aet.hephaestus.work.registry;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.CapabilityImplementation;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.Connections;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.ActivityWord;
import de.tum.cit.aet.hephaestus.work.spi.Capabilities;
import de.tum.cit.aet.hephaestus.work.spi.CapabilitiesFixture;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor.Words;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.PlaceKind;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class IntegrationFrameworkBootstrapTest extends BaseUnitTest {

    @Test
    void manifestWithNoCapabilitiesValidatesCleanly() {
        // EnumSet.copyOf refuses an empty collection, so an empty declaration needs its own case.
        IntegrationManifestRegistry registry =
                new IntegrationManifestRegistry(List.of(manifest(IntegrationKind.SLACK, Set.of())));
        IntegrationFrameworkBootstrap bootstrap = bootstrap(registry, tool(IntegrationKind.SLACK, true), List.of());

        assertThatCode(bootstrap::validate).doesNotThrowAnyException();
    }

    @Test
    void declaredCapabilityWithoutItsBeanFailsLoud() {
        IntegrationManifestRegistry registry = new IntegrationManifestRegistry(
                List.of(manifest(IntegrationKind.GITHUB, Set.of(Capability.WEBHOOK_INGEST))));
        IntegrationFrameworkBootstrap bootstrap = bootstrap(registry, tool(IntegrationKind.GITHUB, true), List.of());

        assertThatThrownBy(bootstrap::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("GITHUB declares WEBHOOK_INGEST, but 0 beans implement it, not one");
    }

    @Test
    void shouldRefuseADeclaredCapabilityThatNoBeanImplements() {
        var registry =
                new IntegrationManifestRegistry(List.of(manifest(IntegrationKind.SLACK, Set.of(Capability.MESSAGING))));

        assertThatThrownBy(bootstrap(registry, tool(IntegrationKind.SLACK, true), List.of())::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SLACK declares MESSAGING, but 0 beans implement it, not one");
    }

    @Test
    void shouldRefuseTwoBeansForOneDeclaredCapability() {
        var registry = new IntegrationManifestRegistry(
                List.of(manifest(IntegrationKind.GITLAB, Set.of(Capability.TOKEN_REFRESH))));
        var bootstrap = bootstrap(
                registry,
                tool(IntegrationKind.GITLAB, true),
                List.of(
                        implementation(IntegrationKind.GITLAB, Capability.TOKEN_REFRESH),
                        implementation(IntegrationKind.GITLAB, Capability.TOKEN_REFRESH)));

        assertThatThrownBy(bootstrap::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("GITLAB declares TOKEN_REFRESH, but 2 beans implement it, not one");
    }

    @Test
    void shouldRefuseAnImplementationThatItsAdapterDoesNotDeclare() {
        var registry = new IntegrationManifestRegistry(List.of(manifest(IntegrationKind.GITLAB, Set.of())));
        var bootstrap = bootstrap(
                registry,
                tool(IntegrationKind.GITLAB, false),
                List.of(implementation(IntegrationKind.GITLAB, Capability.TOKEN_REFRESH)));

        assertThatThrownBy(bootstrap::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("GITLAB does not declare TOKEN_REFRESH");
    }

    @Test
    void shouldNotAskForTheBeansOfAToolThatTheInstanceTurnsOff() {
        var registry =
                new IntegrationManifestRegistry(List.of(manifest(IntegrationKind.SLACK, Set.of(Capability.MESSAGING))));

        assertThatCode(bootstrap(registry, tool(IntegrationKind.SLACK, false), List.of())::validate)
                .doesNotThrowAnyException();
    }

    @Test
    void shouldRejectConflictingDeclarationsEvenWhenTheToolIsOff() {
        var registry = new IntegrationManifestRegistry(List.of(manifest(IntegrationKind.GITLAB, Set.of())));
        Connections tools = () -> Map.of("gitlab", new Connections.Tool(false, "SCM", "Other"));
        assertThatThrownBy(bootstrap(registry, tools, List.of())::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Conflicting integration declarations for GITLAB");
    }

    @Test
    void shouldRefusePlacesAndActivitiesThatContradictThemselvesWhenTheToolIsOff() {
        var words = new Words("place", "places");
        var role = new PlaceKind.Role("OWNER", "Owner");
        var board = new ItemKind(ItemKind.CAPTURED_BOARD);
        var registry = new IntegrationManifestRegistry(List.of(new IntegrationManifest() {
            @Override
            public IntegrationKind kind() {
                return IntegrationKind.SLACK;
            }

            @Override
            public Capabilities capabilities() {
                return CapabilitiesFixture.declaring(Set.of());
            }

            @Override
            public ReviewContribution reviewContribution() {
                return ReviewContribution.none();
            }

            @Override
            public Set<ItemKind> submittedKinds() {
                return Set.of(board);
            }

            @Override
            public List<PlaceKind> placeKinds() {
                return List.of(
                        new PlaceKind("SHELF", words, Set.of("ROOM"), List.of(role, role)),
                        new PlaceKind("ROOM", words, Set.of("ROOM")),
                        new PlaceKind("ROOM", words, Set.of("SHELF")));
            }

            @Override
            public List<ActivityWord> activityWords() {
                return List.of(
                        new ActivityWord("SENT", board, "sent", words),
                        new ActivityWord("SENT", board, "sent", words),
                        new ActivityWord("WROTE", new ItemKind(ItemKind.DOCUMENT), "wrote", words));
            }
        }));

        assertThatThrownBy(bootstrap(registry, tool(IntegrationKind.SLACK, false), List.of())::validate)
                .hasMessageContaining("SLACK puts the place SHELF within ROOM, which it does not declare before it")
                .hasMessageContaining("SLACK declares a role of SHELF twice")
                .hasMessageContaining("SLACK declares the place ROOM twice")
                .hasMessageContaining("SLACK declares the activity SENT twice")
                .hasMessageContaining("SLACK declares the activity WROTE on work that it does not have")
                .hasMessageNotContaining("ROOM within ROOM");
    }

    private static Connections tool(IntegrationKind kind, boolean turnedOn) {
        return () ->
                Map.of(kind.path(), new Connections.Tool(turnedOn, kind.family().name(), kind.displayName()));
    }

    private static IntegrationFrameworkBootstrap bootstrap(
            IntegrationManifestRegistry registry,
            Connections connections,
            List<CapabilityImplementation> implementations) {
        // These tests are about capabilities: no manifest below contributes to a review.
        return new IntegrationFrameworkBootstrap(
                registry,
                connections,
                implementations,
                new ReviewContractValidator(new ItemDescriptorRegistry(List.of()), List.of()));
    }

    private static IntegrationManifest manifest(IntegrationKind kind, Set<Capability> capabilities) {
        return new IntegrationManifest() {
            @Override
            public IntegrationKind kind() {
                return kind;
            }

            @Override
            public Capabilities capabilities() {
                return CapabilitiesFixture.declaring(capabilities);
            }

            @Override
            public ReviewContribution reviewContribution() {
                return ReviewContribution.none();
            }
        };
    }

    private static CapabilityImplementation implementation(IntegrationKind kind, Capability capability) {
        return new CapabilityImplementation() {
            @Override
            public IntegrationKind kind() {
                return kind;
            }

            @Override
            public Capability capability() {
                return capability;
            }
        };
    }
}
