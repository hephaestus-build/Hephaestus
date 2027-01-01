package de.tum.cit.aet.hephaestus.accounts.auditlog.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auditlog.AdminAction;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AdminActionRecorder;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthAuditService;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventData;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventLogger;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventWriter;
import de.tum.cit.aet.hephaestus.accounts.auth.web.AuthAuditController;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import tools.jackson.databind.json.JsonMapper;

class AdminActionTest extends BaseUnitTest {
    private static final UUID ID = UUID.fromString("12345678-0000-0000-0000-000000000001");
    private static final Instant NOW = Instant.parse("2026-01-02T00:00:00Z");
    private static final JsonMapper JSON = JsonMapper.shared();

    private enum Write {
        INDEPENDENT,
        STAGED,
        IMMEDIATE
    }

    private record Entry(
            AdminAction action,
            String type,
            Write write,
            @Nullable Long subject,
            @Nullable Long workspace,
            String details) {}

    private static Stream<Entry> entries() {
        return Stream.of(
                new Entry(
                        new AdminAction.NamespaceRemedied(42, 7, 3),
                        "PERSON_DATA_NAMESPACE_REMEDIED",
                        Write.STAGED,
                        null,
                        7L,
                        "{'erasedConnections':3}"),
                new Entry(
                        new AdminAction.InstallationAdopted(42, 3, 7),
                        "GITHUB_INSTALLATION_ADOPTED",
                        Write.STAGED,
                        42L,
                        7L,
                        "{'installationId':3}"),
                new Entry(
                        new AdminAction.InstallationDeclined(42, 3),
                        "GITHUB_INSTALLATION_DECLINED",
                        Write.STAGED,
                        42L,
                        null,
                        "{'installationId':3}"),
                new Entry(
                        new AdminAction.EventReplayed(42, 3),
                        "INSTANCE_EVENT_REPLAYED",
                        Write.STAGED,
                        42L,
                        null,
                        "{'failedEventId':3}"),
                new Entry(
                        new AdminAction.ConnectionCreated(3, "a"),
                        "LLM_CONNECTION_CREATED",
                        Write.INDEPENDENT,
                        null,
                        null,
                        "{'connectionId':3,'slug':'a'}"),
                new Entry(
                        new AdminAction.ConnectionUpdated(3, "a"),
                        "LLM_CONNECTION_UPDATED",
                        Write.INDEPENDENT,
                        null,
                        null,
                        "{'connectionId':3,'slug':'a'}"),
                new Entry(
                        new AdminAction.ConnectionDeleted(3, "a"),
                        "LLM_CONNECTION_DELETED",
                        Write.INDEPENDENT,
                        null,
                        null,
                        "{'connectionId':3,'slug':'a'}"),
                new Entry(
                        new AdminAction.ModelCreated(5, 3, "a"),
                        "LLM_MODEL_CREATED",
                        Write.INDEPENDENT,
                        null,
                        null,
                        "{'modelId':5,'connectionId':3,'slug':'a'}"),
                new Entry(
                        new AdminAction.ModelUpdated(5, 3, "a"),
                        "LLM_MODEL_UPDATED",
                        Write.INDEPENDENT,
                        null,
                        null,
                        "{'modelId':5,'connectionId':3,'slug':'a'}"),
                new Entry(
                        new AdminAction.ModelDeleted(5, 3, "a"),
                        "LLM_MODEL_DELETED",
                        Write.INDEPENDENT,
                        null,
                        null,
                        "{'modelId':5,'connectionId':3,'slug':'a'}"),
                new Entry(
                        new AdminAction.ModelPriceChanged(5, "PRICED"),
                        "LLM_MODEL_PRICE_CHANGED",
                        Write.INDEPENDENT,
                        null,
                        null,
                        "{'modelId':5,'pricingMode':'PRICED'}"),
                new Entry(
                        new AdminAction.ModelPriceCompleted(5, 4, true, false),
                        "LLM_MODEL_PRICE_CHANGED",
                        Write.IMMEDIATE,
                        null,
                        null,
                        "{'modelId':5,'priceId':4,'action':'complete','cacheRead':true,'cacheWrite':false}"),
                new Entry(
                        new AdminAction.ModelSharingChanged(5, "PUBLIC", 2),
                        "LLM_MODEL_SHARING_CHANGED",
                        Write.INDEPENDENT,
                        null,
                        null,
                        "{'modelId':5,'visibility':'PUBLIC','workspaceCount':2}"),
                new Entry(
                        new AdminAction.ModelSettingsChanged(true),
                        "LLM_SETTINGS_CHANGED",
                        Write.INDEPENDENT,
                        null,
                        null,
                        "{'allowWorkspaceConnections':true}"),
                new Entry(
                        new AdminAction.PersonalAiChanged(2L, null, BigDecimal.TEN, null),
                        "LLM_SETTINGS_CHANGED",
                        Write.STAGED,
                        null,
                        null,
                        "{'personalInHouseModelId':2,'personalCloudModelId':null,'personalMonthlyBudgetUsd':10,'personalPersonMonthlyBudgetUsd':null}"),
                new Entry(
                        new AdminAction.InstallationBudgetChanged(BigDecimal.TEN, false),
                        "LLM_SETTINGS_CHANGED",
                        Write.STAGED,
                        null,
                        null,
                        "{'installationMonthlyBudgetUsd':10,'installationUnlimited':false}"),
                new Entry(
                        new AdminAction.NewWorkspaceBudgetChanged(null, true),
                        "LLM_SETTINGS_CHANGED",
                        Write.STAGED,
                        null,
                        null,
                        "{'newWorkspaceMonthlyBudgetUsd':null,'newWorkspaceBudgetUnlimited':true}"),
                new Entry(
                        new AdminAction.DestinationsChanged(42, null, "a/b", 5L, false, 3),
                        "PRODUCT_FEEDBACK_DESTINATIONS_CHANGED",
                        Write.STAGED,
                        null,
                        null,
                        "{'publicRepository':null,'privateRepository':'a/b','privateRepositoryNativeId':5,'paused':false,'noticeVersion':3}"),
                new Entry(
                        new AdminAction.CleanupConfirmed(42, ID, "done", "a/b"),
                        "PRODUCT_FEEDBACK_CLEANUP_CONFIRMED",
                        Write.STAGED,
                        null,
                        null,
                        "{'cleanupId':'" + ID + "','step':'done','repository':'a/b'}"),
                new Entry(
                        new AdminAction.FeedbackFiled(42, ID),
                        "PRODUCT_FEEDBACK_FILED_BY_ADMIN",
                        Write.STAGED,
                        null,
                        null,
                        "{'feedbackId':'" + ID + "'}"),
                new Entry(
                        new AdminAction.DatasetReleased(42, 7, ID, 1, 20),
                        "RESEARCH_DATASET_RELEASED",
                        Write.STAGED,
                        null,
                        7L,
                        "{'disclosureId':'" + ID + "','schemaVersion':1,'minimumParticipants':20}"),
                new Entry(
                        new AdminAction.RemovalRecorded(42, 7, ID, null),
                        "RESEARCH_REMOVAL_RECORDED",
                        Write.STAGED,
                        null,
                        7L,
                        "{'disclosureId':'" + ID + "','closure':null}"),
                new Entry(
                        new AdminAction.ReservedDaysChanged(
                                42, 7, null, List.of(new AdminAction.Days(null, LocalDate.of(2026, 1, 2)))),
                        "RESEARCH_RESERVED_DAYS_CHANGED",
                        Write.STAGED,
                        null,
                        7L,
                        "{'before':null,'after':[{'firstDay':null,'lastDay':'2026-01-02'}]}"),
                new Entry(
                        new AdminAction.ReservedDaysChanged(
                                42,
                                7,
                                new AdminAction.Days(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 5)),
                                List.of(new AdminAction.Days(LocalDate.of(2026, 1, 3), LocalDate.of(2026, 1, 5)))),
                        "RESEARCH_RESERVED_DAYS_CHANGED",
                        Write.STAGED,
                        null,
                        7L,
                        "{'before':{'firstDay':'2026-01-01','lastDay':'2026-01-05'},"
                                + "'after':[{'firstDay':'2026-01-03','lastDay':'2026-01-05'}]}"),
                new Entry(
                        new AdminAction.SilentModeChanged(true, null),
                        "SILENT_MODE_CHANGED",
                        Write.INDEPENDENT,
                        null,
                        null,
                        "{'engaged':true}"),
                new Entry(
                        new AdminAction.EmergencyAccessChanged(42, 7, 86, true),
                        "EMERGENCY_ACCESS_CHANGED",
                        Write.IMMEDIATE,
                        null,
                        7L,
                        "{'grantId':86,'started':true}"),
                new Entry(
                        new AdminAction.EmergencyStopChanged(true),
                        "EMERGENCY_STOP_CHANGED",
                        Write.INDEPENDENT,
                        null,
                        null,
                        "{'engaged':true}"),
                new Entry(
                        new AdminAction.OperatorStatementChanged(42),
                        "OPERATOR_STATEMENT_CHANGED",
                        Write.STAGED,
                        null,
                        null,
                        "{}"),
                new Entry(
                        new AdminAction.PublicUsageChanged(42, false),
                        "PUBLIC_USAGE_CHANGED",
                        Write.STAGED,
                        null,
                        null,
                        "{'allowed':false}"),
                new Entry(
                        new AdminAction.PublicAddressConfirmed(42, "a", null, "HELD"),
                        "PUBLIC_ADDRESS_CONFIRMED",
                        Write.IMMEDIATE,
                        null,
                        null,
                        "{'address':'a','previousAddress':null,'previousState':'HELD'}"),
                new Entry(
                        new AdminAction.ProviderChangesHeld(42, "HELD"),
                        "PROVIDER_CHANGES_HELD",
                        Write.IMMEDIATE,
                        null,
                        null,
                        "{'previousState':'HELD'}"),
                new Entry(
                        new AdminAction.RestoreHoldRaised(42, NOW, 2, Instant.EPOCH, null),
                        "RESTORE_HOLD_RAISED",
                        Write.IMMEDIATE,
                        null,
                        null,
                        "{'heldSince':'2026-01-02T00:00:00Z','marked':2,'previous':{'heldSince':'1970-01-01T00:00:00Z','liftedAt':null}}"),
                new Entry(
                        new AdminAction.RestoreChecksStopped(42, NOW, 3),
                        "RESTORE_CHECKS_STOPPED",
                        Write.INDEPENDENT,
                        null,
                        null,
                        "{'heldSince':'2026-01-02T00:00:00Z','checks':3}"));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldCoverEveryKindOfAdminAction() {
        assertThat(entries()
                        .map(entry -> entry.action().getClass().getName())
                        .distinct()
                        .toList())
                .containsExactlyInAnyOrderElementsOf(Stream.of(AdminAction.class.getPermittedSubclasses())
                        .map(Class::getName)
                        .toList());
    }

    @ParameterizedTest
    @MethodSource("entries")
    void shouldKeepTheInstanceOnlyHistoryAndItsCsvWhenAnAdminActs(Entry entry) {
        var jwt = Jwt.withTokenValue("test").header("alg", "none").subject("42").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
        var settings = mock(ConfigAuditEventRepository.class);
        var writer = mock(AuthEventWriter.class);
        var actions = new AdminActionRecorder(new AuthEventLogger(writer, _ -> null), JSON);
        AuditLog log =
                new ConfigAuditRecorder(settings, Clock.systemUTC(), _ -> null, Optional.of(actions), Optional.empty());
        var data = ArgumentCaptor.forClass(AuthEventData.class);
        switch (entry.write()) {
            case INDEPENDENT -> when(writer.write(data.capture())).thenReturn(true);
            case STAGED ->
                when(writer.writeInCurrentTransaction(data.capture())).thenReturn(true);
            case IMMEDIATE ->
                when(writer.writeNowInCurrentTransaction(data.capture())).thenReturn(true);
        }
        assertThat(log.adminAction(entry.action())).isTrue();
        verifyNoInteractions(settings);
        var recorded = data.getValue();
        assertThat(recorded.actingAccountId()).isEqualTo(42L);
        assertThat(recorded.accountId()).isEqualTo(entry.subject());
        assertThat(recorded.workspaceId()).isEqualTo(entry.workspace());
        assertThat(recorded.type().name()).isEqualTo(entry.type());
        assertThat(recorded.result()).isEqualTo(AuthEvent.Result.SUCCESS);
        var expected = JSON.readTree(entry.details().replace("'", "\""));
        var details = Objects.requireNonNull(recorded.details());
        assertThat(JSON.readTree(details)).isEqualTo(expected);
        var service = mock(AuthAuditService.class);
        var event = AuthEvent.create(recorded, 1L, NOW, null, null);
        when(service.list(any(), isNull(), anyInt()))
                .thenReturn(new AuthAuditService.AuditPage(List.of(event), Map.of()));
        var csv = new AuthAuditController(service)
                .export(new AuthAuditController.AuditFilterParams(null, null, null, null, null, null))
                .getBody();
        assertThat(csv)
                .endsWith(
                        "\"%s\",\"%s\",\"SUCCESS\",\"%s\",\"\",\"\",\"42\",\"\",\"\",\"\",\"%s\",\"\",\"\",\"%s\",\"false\",\"\"\n"
                                .formatted(
                                        NOW,
                                        entry.type(),
                                        entry.subject() == null ? "" : entry.subject(),
                                        entry.workspace() == null ? "" : entry.workspace(),
                                        details.replace("\"", "\"\"")));
    }
}
