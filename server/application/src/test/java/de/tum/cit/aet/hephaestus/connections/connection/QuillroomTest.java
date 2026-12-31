package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventKindConverter;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.integrations.HeldResources;
import de.tum.cit.aet.hephaestus.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.connections.integrations.quillroom.QuillroomConnection;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.AdmittedWorkService;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentItemDescriptor;
import de.tum.cit.aet.hephaestus.work.integrations.quillroom.QuillroomWork;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationFrameworkBootstrap;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ReviewContractValidator;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import tools.jackson.databind.JacksonModule;
import tools.jackson.databind.exc.InvalidTypeIdException;
import tools.jackson.databind.json.JsonMapper;

class QuillroomTest extends BaseUnitTest {
    @ComponentScan(
            basePackages = {
                "de.tum.cit.aet.hephaestus.connections.integrations",
                "de.tum.cit.aet.hephaestus.work.integrations"
            },
            useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(TestComponent.class))
    static class TestAdapters {}

    private final ApplicationContextRunner server = new ApplicationContextRunner()
            .withBean(SyncConnections.class, () -> mock(SyncConnections.class))
            .withBean(AdmittedWorkService.class, () -> mock(AdmittedWorkService.class))
            .withUserConfiguration(
                    IntegrationCatalog.class,
                    ConnectionStrategies.class,
                    ConnectionRequestConfiguration.class,
                    ConnectionStrategyCheck.class,
                    IntegrationFrameworkBootstrap.class,
                    IntegrationManifestRegistry.class,
                    ReviewContractValidator.class,
                    ItemDescriptorRegistry.class,
                    DocumentItemDescriptor.class);

    @Test
    void shouldRequireTheAdapterForWritesButReadItsKeyAfterRemoval() {
        String request = """
                {"kind":"QUILLROOM","token":"fixture"}
                """;
        var mapper = JsonMapper.builder().build();
        var key = Objects.requireNonNull(mapper.readValue("\"QUILLROOM\"", IntegrationKind.class));
        assertThat(mapper.writeValueAsString(key)).isEqualTo("\"QUILLROOM\"");
        var kinds = new IntegrationKindConverter(List.of(QuillroomConnection.Stored.quillroomSettings()));
        assertThat(kinds.convertToDatabaseColumn(QuillroomWork.KIND)).isEqualTo("QUILLROOM");
        assertThat(kinds.convertToEntityAttribute("QUILLROOM")).isSameAs(QuillroomConnection.KIND);
        var eventKinds = new ProviderEventKindConverter();
        assertThat(eventKinds.convertToDatabaseColumn(key)).isEqualTo("quillroom");
        assertThat(eventKinds.convertToEntityAttribute("quillroom")).isEqualTo(key);

        server.withUserConfiguration(TestAdapters.class).run(context -> {
            assertThat(context).hasNotFailed();
            var reader = JsonMapper.builder()
                    .addModule(context.getBean(JacksonModule.class))
                    .build();
            var body = Objects.requireNonNull(reader.readValue(request, CreateConnectionRequest.class));
            var strategy = context.getBean(ConnectionStrategies.class).require(body.integration());
            var check = strategy.initiate(new ConnectionStrategy.InitiateRequest(1L, key, null, body.token(), 2L));
            assertThat(check)
                    .isInstanceOfSatisfying(
                            ConnectionStrategy.ConnectInitiation.CheckToken.class,
                            token -> assertThat(
                                            context.getBean(TokenCheck.class).check(token.question()))
                                    .isInstanceOf(TokenCheck.Answer.Confirmed.class));
            assertThat(context.getBean(IntegrationManifestRegistry.class).manifestFor(key))
                    .isPresent();
        });
        server.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(new IntegrationKindConverter().convertToEntityAttribute("QUILLROOM"))
                    .isEqualTo(key);
            var reader = JsonMapper.builder()
                    .addModule(context.getBean(JacksonModule.class))
                    .build();
            assertThatThrownBy(() -> reader.readValue(request, CreateConnectionRequest.class))
                    .isInstanceOf(InvalidTypeIdException.class);
            var strategies = context.getBean(ConnectionStrategies.class);
            assertThatThrownBy(() -> strategies.require(key))
                    .hasMessageContaining("no connection strategy for QUILLROOM");
            assertThat(context.getBean(IntegrationManifestRegistry.class).manifestFor(key))
                    .isEmpty();
            assertThatThrownBy(() -> new ConnectableTool(key, true)).hasMessageContaining("No adapter declaration");
        });
    }

    @Test
    void shouldKeepStorageWithoutReadingOrConnectingWhenTheServerRoleIsOff() {
        var inactive = server.withPropertyValues(RuntimeRole.SERVER_PROPERTY + "=false");
        inactive.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ConnectionDataErasure.class));
        inactive.withUserConfiguration(TestAdapters.class).run(context -> {
            assertThat(context)
                    .hasNotFailed()
                    .hasSingleBean(ConnectionDataErasure.class)
                    .hasSingleBean(HeldResources.class)
                    .doesNotHaveBean(ConnectionStrategy.class)
                    .doesNotHaveBean(ItemSource.class)
                    .doesNotHaveBean(EventHandler.class);
            assertThat(context.getBean(ConnectionDataErasure.class).covers(QuillroomConnection.KIND))
                    .isTrue();
        });
    }

    @Test
    void shouldRequireTheOriginalServerWithoutRegisteringAnIdentityProvider() {
        var registration = mock(IdentityProviderLookup.Registration.class);
        var namespaces = new SourceProviderNamespaces(mock(), registration);
        var settings = new QuillroomConnection.Settings(QuillroomConnection.SERVER, "team");

        namespaces.ensure(QuillroomConnection.KIND, settings);
        assertThat(settings.sourceServer(QuillroomConnection.KIND)).contains(QuillroomConnection.SERVER);
        assertThatThrownBy(() ->
                        namespaces.ensure(QuillroomConnection.KIND, new QuillroomConnection.Settings(" ", "team")))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(registration);
    }

    @Test
    void shouldReadHistoryWithoutAdmittingAnotherSyncAfterRemoval() {
        var rows = mock(ConnectionRepository.class);
        var source =
                new SyncConnections.Source(7L, 3L, QuillroomConnection.KIND, ConnectionState.ACTIVE, null, 2L, null);
        when(rows.findAndLockLifecycleConnection(3L, 7L)).thenReturn(Optional.of(3L));
        when(rows.findSyncSource(7L, 3L)).thenReturn(Optional.of(source));
        var settings = List.of(QuillroomConnection.Stored.quillroomSettings());
        var installed = new IntegrationCatalog(List.of(QuillroomConnection.quillroomTool()), settings);
        assertThat(new ConnectionQuery(rows, installed).holdForSync(7L, 3L)).contains(source);
        var withdrawn = new ConnectionQuery(rows, new IntegrationCatalog(List.of(), settings));
        assertThat(withdrawn.findForSync(7L, 3L)).contains(source);
        assertThat(withdrawn.holdForSync(7L, 3L)).isEmpty();
    }

    @Test
    void shouldRejectAnIncompleteAdapter() {
        assertThatThrownBy(() -> new IntegrationCatalog(List.of(QuillroomConnection.quillroomTool()), List.of()))
                .hasMessageContaining("QUILLROOM has no ConnectionSettingsType");
        var connections = server.withUserConfiguration(QuillroomConnection.class);
        connections.run(context -> assertThat(context.getStartupFailure())
                .hasStackTraceContaining("QUILLROOM has no IntegrationManifest"));
        server.withUserConfiguration(QuillroomWork.class)
                .run(context -> assertThat(context.getStartupFailure())
                        .hasStackTraceContaining("QUILLROOM has no ConnectableTool"));
        connections
                .withBean(IntegrationManifest.class, QuillroomWork::quillroomManifest)
                .run(context ->
                        assertThat(context.getStartupFailure()).hasStackTraceContaining("Missing event handler"));
    }

    @Test
    void shouldRejectDuplicateOrConflictingDeclarations() {
        var installed = server.withUserConfiguration(TestAdapters.class);
        installed
                .withBean(IntegrationManifest.class, QuillroomWork::quillroomManifest)
                .run(context -> assertThat(context.getStartupFailure())
                        .hasStackTraceContaining("Duplicate IntegrationManifest for kind=QUILLROOM"));
        installed
                .withBean(ConnectableTool.class, () -> new ConnectableTool(QuillroomWork.KIND, true))
                .run(context ->
                        assertThat(context.getStartupFailure()).hasStackTraceContaining("Two connectable tools"));
        installed
                .withBean(ConnectionStrategy.class, QuillroomConnection::quillroomStrategy)
                .run(context -> assertThat(context.getStartupFailure())
                        .hasStackTraceContaining("Two connection strategies for QUILLROOM"));
        var conflicting = new IntegrationKind("QUILLROOM", IntegrationFamily.MESSAGING, "Quillroom");
        assertThatThrownBy(() -> QuillroomConnection.KIND.requireSameDeclaration(conflicting))
                .hasMessageContaining("Conflicting integration declarations");
    }
}
