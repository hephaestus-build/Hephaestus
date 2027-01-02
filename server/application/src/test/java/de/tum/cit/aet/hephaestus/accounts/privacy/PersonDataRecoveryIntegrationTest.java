package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.AccountDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.ExternalCopiesFoundOnResume;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataErasureHold;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataOpenWrites;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRegistry;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataReplyDeletions;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequestRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataScopeResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.PublicationPersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.AdministratorWorkspaceHold;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAddresses;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredAccounts;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredCollectionErasures;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredDisconnects;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredMemberships;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredNamespaceErasures;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredNotificationPreferences;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredPeople;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredRepositoryRemovals;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredResearch;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredSessionDeletions;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredSlackChannelErasures;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredSlackMessageChanges;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredSlackParticipants;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredWorkspacePurges;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestrictedRowRepair;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnBackgroundWork;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.triggers.events.BotCommandReceivedEvent;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.RecordingPrivacyJournal;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(OutputCaptureExtension.class)
class PersonDataRecoveryIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private PersonDataReplyDeletions replyDeletions;

    @TempDir
    Path directory;

    @Autowired
    private PersonDataService service;

    @Autowired
    private PersonIdentityResolver resolver;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private ApplicationContext beans;

    /** The unfinished requests that a test's restored database holds. */
    private final Set<UUID> resumable = new HashSet<>();

    /** Recovery reads every organization, so one that another test left here would be restored too. */
    @BeforeEach
    void startWithTheFirstOrganizationOnly() {
        databaseTestUtils.cleanDatabase();
    }

    @Test
    void shouldKeepProcessingStoppedWhenTheRecoveryManifestIsMissing() {
        assertBlocked(directory.resolve("missing.json"));
    }

    @Test
    void shouldSayHowToWriteTheRestorePointWhenItIsRefused(CapturedOutput output) throws Exception {
        Path manifest = manifest("""
                {"version":1,"restorePoint":1767225600,"noLaterFacts":true,"facts":[]}
                """);
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            assertThatThrownBy(context::refresh)
                    .hasStackTraceContaining("Give restorePoint as an ISO 8601 time, to the microsecond at most.");
            assertThat(processing).isFalse();
        }
        assertThat(output).contains("RESTORE_POINT_FORMAT");
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", ""})
    void shouldRefuseToRecoverBesideBackgroundWork(String backgroundWork, CapturedOutput output) throws Exception {
        Path manifest = manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":true,"facts":[]}
                """);
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing, service, backgroundWork)) {
            assertThatThrownBy(context::refresh).hasStackTraceContaining("Erasure recovery is incomplete");
            assertThat(processing).isFalse();
        }
        assertThat(output).contains("BACKGROUND_WORK");
    }

    @Test
    void shouldTurnBackgroundWorkOffInTheRecoveryProfile() throws Exception {
        var sources = new YamlPropertySourceLoader()
                .load("erasure-recovery", new ClassPathResource("application-erasure-recovery.yml"));
        assertThat(sources)
                .singleElement()
                .satisfies(source -> assertThat(source.getProperty(ConditionalOnBackgroundWork.PROPERTY))
                        .isEqualTo(false));
    }

    @Test
    void shouldStartProcessingWhenTheOperatorDeclaresNoLaterFacts() throws Exception {
        Path manifest = manifest(
                "{\"version\":1,\"restorePoint\":\"2026-01-01T00:00:00Z\",\"noLaterFacts\":true,\"facts\":[]}");
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }
    }

    @Test
    void shouldRevokeRestoredInvitationsInEveryWorkspaceEvenWithoutLaterFacts() throws Exception {
        clearRestore();
        var owner = PostgreSQLTestContainer.ownerJdbc();
        long first = Objects.requireNonNull(workspace("restore-first").getId());
        long second = Objects.requireNonNull(workspace("restore-second").getId());
        for (long id : List.of(first, second)) {
            owner.update(
                    "INSERT INTO workspace_join_link(workspace_id, token, created_at, expires_at) VALUES (?, ?, now(), now() + interval '1 day')",
                    id,
                    UUID.randomUUID().toString());
        }
        var transaction = new TransactionTemplate(beans.getBean(PlatformTransactionManager.class));
        transaction.executeWithoutResult(status -> {
            beans.getBean(OwnerScope.class).ofWorkspaceJob(first);
            assertThat(fixtureRows.queryForList(
                            "SELECT workspace_id FROM workspace_join_link WHERE workspace_id IN (?, ?)",
                            Long.class,
                            first,
                            second))
                    .containsExactly(first);
        });

        recover(restoreManifest("2026-01-01T00:00:00Z"), service);

        assertThat(owner.queryForList(
                        "SELECT workspace_id FROM workspace_join_link WHERE workspace_id IN (?, ?)",
                        Long.class,
                        first,
                        second))
                .isEmpty();
    }

    /** #4968 U5: the recovery tells each client that the data it cached may be from before the restore. */
    @Test
    void shouldRecordTheRestoreWhenRecoveryCompletes() throws Exception {
        clearRestore();
        Instant before = Instant.now().minusSeconds(1);

        recover(restoreManifest("2026-01-01T00:00:00Z"), service);

        var row = fixtureRows.queryForMap("SELECT restored_at, restore_point FROM database_restore WHERE id = 1");
        assertThat(((Timestamp) Objects.requireNonNull(row.get("restored_at"))).toInstant())
                .isAfter(before);
        assertThat(((Timestamp) Objects.requireNonNull(row.get("restore_point"))).toInstant())
                .isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
    }

    @Test
    void shouldAcceptTrailingZerosThatNameTheSameMicrosecond() throws Exception {
        clearRestore();

        recover(restoreManifest("2026-01-01T00:00:00.1234560Z"), service);

        var point =
                fixtureRows.queryForObject("SELECT restore_point FROM database_restore WHERE id = 1", Timestamp.class);
        assertThat(Objects.requireNonNull(point).toInstant()).isEqualTo(Instant.parse("2026-01-01T00:00:00.123456Z"));
    }

    /** #4968 case 52: a start after the run completed leaves the recorded restore alone. */
    @Test
    void shouldKeepRestoredAtWhenRecoveryStartsAgainAfterCompletion() throws Exception {
        clearRestore();
        Path manifest = restoreManifest("2026-01-01T00:00:00Z");
        recover(manifest, service);
        Timestamp recorded = restoredAt();

        recover(manifest, service);

        assertThat(restoredAt()).isEqualTo(recorded);
    }

    @Test
    void shouldRecordANewRestoredAtWhenALaterRestoreHasAnotherRecoveryPoint() throws Exception {
        clearRestore();
        recover(restoreManifest("2026-01-01T00:00:00Z"), service);
        Timestamp first = restoredAt();

        recover(restoreManifest("2026-01-02T00:00:00Z"), service);

        assertThat(restoredAt()).isAfter(first);
        assertThat(Objects.requireNonNull(fixtureRows.queryForObject(
                                "SELECT restore_point FROM database_restore WHERE id = 1", Timestamp.class))
                        .toInstant())
                .isEqualTo(Instant.parse("2026-01-02T00:00:00Z"));
    }

    @Test
    void shouldRecordNoRestoreWhenRecoveryFails() throws Exception {
        clearRestore();

        assertBlocked(manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[]}
                """));

        assertThat(fixtureRows.queryForObject("SELECT count(*) FROM database_restore WHERE id = 1", Long.class))
                .isZero();
    }

    @Test
    void shouldSweepTheScmDataASyncStoredAgainForAnErasedPersonBeforeProcessingStarts() throws Exception {
        long provider =
                Objects.requireNonNull(IdentityProviderFixtures.gitHub(beans.getBean(IdentityProviderRepository.class))
                        .getId());
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        long userId = Objects.requireNonNull(
                fixtureRows.queryForObject("""
                INSERT INTO provider_user(provider_user_key,server_id,login,name,email,avatar_url,html_url,type)
                VALUES (?,?,?,'Restored Person','restored@example.com','https://avatars.example.com/r','','USER')
                RETURNING id
                """, Long.class, nativeId, provider, "restored-" + nativeId));
        // The restore holds the profile that a sync stored again after the person's erasure.
        databaseTestUtils.erase(provider, Long.toString(nativeId), null);
        Path manifest = manifest(
                "{\"version\":1,\"restorePoint\":\"2026-01-01T00:00:00Z\",\"noLaterFacts\":true,\"facts\":[]}");
        var processing = new AtomicBoolean();
        var tombstonedAtStart = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.registerBean(
                    "observeRestoredProfile",
                    Runnable.class,
                    () -> () -> tombstonedAtStart.set(Boolean.TRUE.equals(fixtureRows.queryForObject(
                            "SELECT login='erased:'||id::text AND name IS NULL AND email IS NULL"
                                    + " FROM provider_user WHERE id=?",
                            Boolean.class,
                            userId))));
            context.refresh();
            assertThat(processing).isTrue();
        }
        assertThat(tombstonedAtStart)
                .as("the sweep ran before processing started")
                .isTrue();
    }

    @Test
    void shouldKeepProcessingStoppedWhenTheSweepLeavesARestoredRowUnrepaired() throws Exception {
        long provider =
                Objects.requireNonNull(IdentityProviderFixtures.gitHub(beans.getBean(IdentityProviderRepository.class))
                        .getId());
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        long userId = Objects.requireNonNull(
                fixtureRows.queryForObject("""
                INSERT INTO provider_user(provider_user_key,server_id,login,name,email,avatar_url,html_url,type)
                VALUES (?,?,?,'Restored Person','restored@example.com','https://avatars.example.com/r','','USER')
                RETURNING id
                """, Long.class, nativeId, provider, "restored-" + nativeId));
        databaseTestUtils.erase(provider, Long.toString(nativeId), null);
        Path manifest = manifest(
                "{\"version\":1,\"restorePoint\":\"2026-01-01T00:00:00Z\",\"noLaterFacts\":true,\"facts\":[]}");
        var processing = new AtomicBoolean();
        try (var _ = new RefusingTrigger("provider_user", "UPDATE", "id", userId);
                var context = context(manifest, processing)) {
            assertThatThrownBy(context::refresh).hasStackTraceContaining("ERASURE_INCOMPLETE");
            assertThat(processing)
                    .as("access stays closed while a restored row is unrepaired")
                    .isFalse();
        }
    }

    /** An unsupported fact stops recovery before any step runs. */
    @ParameterizedTest
    @ValueSource(strings = {"SCOPE_ERASED", "GROWTH_DELETED"})
    void shouldStopBeforeAnyStepWhenTheManifestNamesAnUnsupportedKind(String kind, CapturedOutput output)
            throws Exception {
        Workspace purged = workspace("recovery-step-missing");
        String refs = kind.equals("SCOPE_ERASED")
                ? "{\"workspaceId\":%d,\"scopeId\":7}".formatted(purged.getId())
                : "{\"growthPointId\":7}";
        assertBlocked(manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"WORKSPACE_PURGED","refs":{"workspaceId":%d}},
                 {"kind":"%s","refs":%s}]}
                """.formatted(purged.getId(), kind, refs)));
        assertThat(output).contains("MANIFEST_INVALID");
        assertThat(beans.getBean(WorkspaceRepository.class).findById(Objects.requireNonNull(purged.getId())))
                .as("no step ran before the unsupported kind was found")
                .isPresent();
    }

    @Test
    void shouldBlockAgainAndRevokeAgainAfterThePeopleStep() throws Exception {
        long blocked = account("Blocked after the recovery point");
        UUID token = UUID.randomUUID();
        beans.getBean(IssuedJwtRepository.class)
                .saveAndFlush(new IssuedJwt(
                        token,
                        blocked,
                        Instant.parse("2026-01-01T00:00:00Z"),
                        Instant.now().plusSeconds(3600)));
        Path manifest = manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"ACCOUNT_SUSPENDED","refs":{"accountId":%1$d}},
                 {"kind":"SESSION_REVOKED","refs":{"accountId":%1$d,"through":"2026-01-02T00:00:00Z","target":"ACCOUNT"}}]}
                """.formatted(blocked));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }

        assertThat(accounts.findById(blocked).orElseThrow().getStatus()).isEqualTo(Account.Status.BLOCKED);
        assertThat(fixtureRows.queryForObject(
                        "SELECT revoked_at IS NOT NULL FROM issued_jwt WHERE jti = ?", Boolean.class, token))
                .isTrue();
    }

    /**
     * A runtime role that cannot move an ID sequence stops the recovery before its first fact. The shared sequence of the tools
     * stands for every sequence that a fact can name: the application role keeps its use of the sequence meanwhile.
     */
    @Test
    void shouldReplayNothingWhenTheRuntimeRoleCannotMoveAnIdSequence(CapturedOutput output) throws Exception {
        long blocked = account("Blocked after the recovery point, before a sequence that cannot move");
        Path manifest = manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"ACCOUNT_SUSPENDED","refs":{"accountId":%d}}]}
                """.formatted(blocked));
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.execute("REVOKE UPDATE ON SEQUENCE public.tool_row_id_seq FROM " + PostgreSQLTestContainer.APP_USER);
        try {
            assertBlocked(manifest);
        } finally {
            owner.execute("GRANT UPDATE ON SEQUENCE public.tool_row_id_seq TO " + PostgreSQLTestContainer.APP_USER);
        }

        assertThat(output).contains("ID_SEQUENCES").doesNotContain("ERASURE_INCOMPLETE");
        assertThat(accounts.findById(blocked).orElseThrow().getStatus()).isEqualTo(Account.Status.ACTIVE);
    }

    @Test
    void shouldIdentifyAnAbsentOrganizationBeforeApplyingAnyFact(CapturedOutput output) throws Exception {
        long accountId = account("Still present when the manifest cannot be reconciled");
        assertBlocked(manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"ACCOUNT_ERASED","refs":{"accountId":%d}},
                 {"organizationId":971001,"kind":"ACCOUNT_ERASED","refs":{"accountId":23}}]}
                """.formatted(accountId)));
        assertThat(output).contains("ORGANIZATION_MISSING", "971001");
        assertThat(accounts.findById(accountId).orElseThrow().getStatus()).isEqualTo(Account.Status.ACTIVE);
    }

    @Test
    void shouldSettleTheFactsOfAnAlreadyErasedOrganization() throws Exception {
        long accountId = account("The receipt belongs to a different organization");
        Path path = manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"organizationId":971001,"kind":"ACCOUNT_ERASED","refs":{"accountId":%d}},
                 {"organizationId":971001,"kind":"ORGANIZATION_ERASED","refs":{"organizationId":971001}}]}
                """.formatted(accountId));
        var processing = new AtomicBoolean();
        try (var context = context(path, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }
        assertThat(accounts.findById(accountId).orElseThrow().getStatus()).isEqualTo(Account.Status.ACTIVE);
    }

    /** #4968 B1: a self-deletion after the recovery point is erased before the first read, with no administrator. */
    @Test
    void shouldEraseAnAccountAgainWithoutAnAdministrator() throws Exception {
        long person = account("Deleted their own account after the recovery point");
        Path manifest = manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"PERSON_ERASED","refs":{"accountId":%1$d,"identities":[],"externalCopiesRemoved":false}},
                 {"kind":"ACCOUNT_ERASED","refs":{"accountId":%1$d}}]}
                """.formatted(person));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.registerBean(
                    "erasedBeforeProcessing",
                    Runnable.class,
                    () -> () -> assertThat(
                                    accounts.findById(person).orElseThrow().getStatus())
                            .isEqualTo(Account.Status.DELETED));
            context.refresh();
            assertThat(processing).isTrue();
        }
    }

    @Test
    void shouldRemoveOnlyTheRestoredGitLabApprovalOfThePersonWhenItReplaysTheirErasure() throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        String origin = "https://gitlab.restored-review.example.test";
        var provider = beans.getBean(IdentityProviderRepository.class)
                .saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, origin));
        long serverId = Objects.requireNonNull(provider.getId());
        var author = beans.getBean(ProviderUserRepository.class)
                .saveAndFlush(TestUserFactory.createUser(4242L, "restored-reviewer", provider));
        var colleague = beans.getBean(ProviderUserRepository.class)
                .saveAndFlush(TestUserFactory.createUser(4243L, "restored-colleague", provider));
        long project = 996959L;
        long change = 996960L;
        var rows = new SchemaRowSeeder(fixtureRows);
        rows.insert("gitlab.project", Map.of("id", project, "native_id", 776L, "server_id", serverId));
        rows.insert(
                "gitlab.merge_request",
                Map.of("id", change, "native_id", 777L, "server_id", serverId, "project_id", project));
        for (var approver : List.of(author, colleague))
            rows.insert("gitlab.approval", Map.of("merge_request_id", change, "user_id", approver.getId()));
        Path manifest = factsManifest(administratorId, """
                {"kind":"PERSON_ERASED","refs":{"identities":[{"providerType":"GITLAB",
                 "serverId":%d,"subject":"4242"}],"externalCopiesRemoved":false}}
                """.formatted(serverId));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }

        assertThat(fixtureRows.queryForList(
                        "SELECT user_id FROM gitlab.approval WHERE merge_request_id=?", Long.class, change))
                .containsExactly(colleague.getId());
    }

    /** #4968 B1: a delivered copy waits for an administrator, as a live erasure does, and startup goes on. */
    @Test
    void shouldStartWhileAnErasureWaitsForAnAdministratorToRemoveADeliveredCopy() throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long person = account("Person with a delivered copy");
        UUID waiting =
                service.preview(administratorId, person, List.of()).request().getId();
        fixtureRows.update(
                "UPDATE person_data_request SET state = 'FAILED', failure_code = 'EXTERNAL_COPIES_REQUIRE_REMOVAL'"
                        + " WHERE id = ?",
                waiting);
        Path manifest = manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[],"externalCopiesRemoved":false}}]}
                """.formatted(person));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }

        assertThat(service.get(waiting).request().getFailureCode()).isEqualTo("EXTERNAL_COPIES_REQUIRE_REMOVAL");
    }

    @Test
    void shouldStopWhenAnErasureNamesAMissingServer(CapturedOutput output) throws Exception {
        Path manifest = manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"ACCOUNT_ERASED","refs":{"accountId":%d}},
                 {"kind":"PERSON_ERASED","refs":{"identities":[{"providerType":"GITLAB",
                  "serverId":9000000000001,"subject":"4242"},
                  {"providerType":"FIGMA","serverId":9000000000002,"subject":"opaque-42"}],
                  "externalCopiesRemoved":false}}]}
                """.formatted(absentAccount()));
        assertBlocked(manifest);
        assertThat(output).contains("SERVER_MISSING");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldPreserveASubjectOnAnotherServerWhenTheExactServerIsMissing(boolean signedIn) throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        String name = "Listed at the former address";
        long person =
                Objects.requireNonNull(accounts.saveAndFlush(signedIn ? new Account(name) : Account.unclaimed(name))
                        .getId());
        String host = UUID.randomUUID() + ".example.test";
        long former = Objects.requireNonNull(beans.getBean(IdentityProviderRepository.class)
                .saveAndFlush(new IdentityProvider(IdentityProviderType.OUTLINE, "https://former-" + host))
                .getId());
        String subject = UUID.randomUUID().toString();
        var link = new Identity();
        link.setAccount(accounts.findById(person).orElseThrow());
        link.setServerId(former);
        link.setProviderUserKey(subject);
        link.setProviderTeamId("team-moved");
        beans.getBean(IdentityRepository.class).saveAndFlush(link);
        Path manifest = factsManifest(administratorId, """
                {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[{"providerType":"OUTLINE",
                 "serverId":9000000000003,"subject":"%s","teamId":"team-moved"}],
                 "externalCopiesRemoved":false}}""".formatted(absentAccount(), subject));
        assertBlocked(manifest);

        assertThat(accounts.findById(person).orElseThrow().getStatus())
                .isEqualTo(signedIn ? Account.Status.ACTIVE : Account.Status.UNCLAIMED);
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM identity_restriction WHERE server_id = ? AND provider_user_key = ?"
                                + " AND provider_team_id = 'team-moved' AND kind = 'ERASED' AND active_request_id IS NULL",
                        Long.class,
                        former,
                        subject))
                .isZero();
    }

    @Test
    void shouldRefuseAMissingServerBeforeErasingTheNamedAccount() throws Exception {
        String host = UUID.randomUUID() + ".example.test";
        long person = Objects.requireNonNull(accounts.saveAndFlush(Account.unclaimed("Listed at the former address"))
                .getId());
        String subject = UUID.randomUUID().toString();
        var link = new Identity();
        link.setAccount(accounts.findById(person).orElseThrow());
        link.setServerId(Objects.requireNonNull(beans.getBean(IdentityProviderRepository.class)
                .saveAndFlush(new IdentityProvider(IdentityProviderType.OUTLINE, "https://former-" + host))
                .getId()));
        link.setProviderUserKey(subject);
        link.setProviderTeamId("team-moved");
        beans.getBean(IdentityRepository.class).saveAndFlush(link);

        Path manifest = factsManifest(-1, """
                {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[{"providerType":"OUTLINE",
                 "serverId":9000000000003,"subject":"%s","teamId":"team-moved"}],
                 "externalCopiesRemoved":false}}""".formatted(person, subject));
        assertBlocked(manifest);

        assertThat(accounts.findById(person).orElseThrow().getStatus()).isEqualTo(Account.Status.UNCLAIMED);
    }

    @Test
    void shouldLeaveOtherServersUnrestricted() throws Exception {
        String host = UUID.randomUUID() + ".example.test";
        long former = Objects.requireNonNull(beans.getBean(IdentityProviderRepository.class)
                .saveAndFlush(new IdentityProvider(IdentityProviderType.OUTLINE, "https://former-" + host))
                .getId());
        String subject = UUID.randomUUID().toString();

        Path manifest = factsManifest(-1, """
                {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[{"providerType":"OUTLINE",
                 "serverId":9000000000003,"subject":"%s","teamId":"team-moved"}],
                 "externalCopiesRemoved":false}}""".formatted(absentAccount(), subject));
        assertBlocked(manifest);

        assertThat(fixtureRows.queryForList(
                        "SELECT provider_team_id FROM identity_restriction WHERE server_id = ? AND provider_user_key = ?"
                                + " AND kind = 'ERASED' AND active_request_id IS NULL",
                        String.class,
                        former,
                        subject))
                .isEmpty();
    }

    /**
     * The admission hold restricts a person's processing, not every read of their data. So an erasure that the restored
     * database left unfinished finishes before the first read, also when no replayed fact names the person.
     */
    @ParameterizedTest
    @CsvSource({"FAILED,STORE_ERASURE_FAILED", "FAILED,OPEN_WRITES_NOT_ENDED", "ERASING,STORE_ERASURE_FAILED"})
    void shouldFinishAnUnfinishedRestoredErasureBeforeTheFirstRead(String state, String failureCode) throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long personId = account("Erasure unfinished in the restored database");
        var request = service.preview(administratorId, personId, List.of()).request();
        service.requestErasure(request.getId(), administratorId, false, false);
        fixtureRows.update(
                "UPDATE person_data_request SET state = ?, failure_code = ? WHERE id = ?",
                state,
                failureCode,
                request.getId());
        resumable.add(request.getId());
        Path manifest = noFacts();
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.registerBean("finishedBeforeProcessing", Runnable.class, () -> () -> {
                assertThat(service.get(request.getId()).request().getState())
                        .isEqualTo(PersonDataRequest.State.COMPLETE);
                assertThat(accounts.findById(personId).orElseThrow().getStatus())
                        .isEqualTo(Account.Status.DELETED);
            });
            context.refresh();
            assertThat(processing).isTrue();
        }
    }

    /**
     * An identity that the restored account does not link, or an identity of an account that the restore lacks, needs
     * the administrator path: the account path would give it no hold.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldNeedTheAdministratorForAnIdentityThatNoRestoredAccountLinks(
            boolean accountRestored, CapturedOutput output) throws Exception {
        var inventory = beans.getBean(IdentityProviderRepository.class);
        if (inventory
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .isEmpty())
            inventory.saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com"));
        long accountId = accountRestored ? account("Restored account with an unlinked identity") : absentAccount();
        assertBlocked(manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[
                  {"providerType":"GITHUB","serverId":%d,"subject":"%d"}],
                  "externalCopiesRemoved":false}}]}
                """.formatted(accountId, githubProvider(), 4_000_000 + accountId % 1_000_000)));
        assertThat(output).contains("MANIFEST_INVALID");
        if (accountRestored)
            assertThat(accounts.findById(accountId).orElseThrow().getStatus())
                    .as("no step ran before the missing administrator was found")
                    .isEqualTo(Account.Status.ACTIVE);
    }

    /**
     * Recovery resumes a stopped erasure as Resume does (#5824): it rebuilds the selection first. A row that matched the
     * person after the admission is erased too, and one that did not grow completes exactly as before.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRebuildAStoppedRestoredErasureBeforeItResumes(boolean grown) throws Exception {
        var store = new GrowingStore();
        var growing = growingService(store);
        store.add("before admission", null);
        var stopped = stoppedErasure(growing, "FAILED", "STORE_ERASURE_FAILED");
        resumable.add(stopped.request());
        if (grown) store.add("after admission", null);

        var events = recover(noFacts(), growing);

        assertThat(store.erased())
                .extracting(row -> row.columns().get("key"))
                .containsExactlyInAnyOrderElementsOf(
                        grown ? List.of("before admission", "after admission") : List.of("before admission"));
        assertStopped(stopped, "COMPLETE", null, false);
        assertThat(waitingForAdministrator(events)).isEqualTo(0);
    }

    /**
     * A named account whose frozen selection lacked data, or whose wait for open writes reached its limit, resumes with
     * the rebuilt selection, as Resume does.
     */
    @ParameterizedTest
    @ValueSource(strings = {PersonDataSelectionIncomplete.FAILURE_CODE, PersonDataOpenWrites.NOT_ENDED})
    void shouldResumeANamedAccountThatStoppedForAReasonThatResumeSettles(String failureCode) throws Exception {
        var store = new GrowingStore();
        var growing = growingService(store);
        store.add("before admission", null);
        var stopped = stoppedErasure(growing, "FAILED", failureCode);
        store.add("after admission", null);

        // The request is newer than the recovery point, so only the fact reaches it, through the account's admission.
        var events = recover(manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[],"externalCopiesRemoved":false}}]}
                """.formatted(stopped.person())), growing);

        assertThat(store.erased())
                .extracting(row -> row.columns().get("key"))
                .containsExactlyInAnyOrder("before admission", "after admission");
        assertStopped(stopped, "COMPLETE", null, false);
        assertThat(waitingForAdministrator(events)).isEqualTo(0);
    }

    /**
     * Resume refuses a copy outside Hephaestus that the rebuild found, because no confirmation covers it. Recovery leaves
     * the erasure waiting for an administrator with its hold and starts. A later start does not resume it either.
     */
    @Test
    void shouldLeaveAnErasureWaitingWhenItsRebuildFindsAnUnlistedExternalCopy() throws Exception {
        var store = new GrowingStore();
        var growing = growingService(store);
        store.add("before admission", null);
        var stopped = stoppedErasure(growing, "FAILED", "STORE_ERASURE_FAILED");
        resumable.add(stopped.request());
        store.add("delivered after admission", "https://chat.example.test/copy/1");

        var events = recover(noFacts(), growing);

        assertThat(store.erased()).isEmpty();
        assertStopped(stopped, "FAILED", RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR, true);
        assertThat(waitingForAdministrator(events)).isEqualTo(1);
        assertThat(growing.get(stopped.request()).externalDeliveries())
                .as("the request lists the copy for the administrator's confirmation")
                .extracting(ExternalDelivery::locator)
                .containsExactly("https://chat.example.test/copy/1");

        recover(noFacts(), growing);
        assertThat(store.erased()).isEmpty();
        assertStopped(stopped, "FAILED", RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR, true);
    }

    /** An older fact gives no evidence that the administrator saw the copy. */
    @ParameterizedTest
    @CsvSource({
        "STORE_ERASURE_FAILED,true",
        "STORE_ERASURE_FAILED,false",
        RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR + ",true"
    })
    void shouldKeepTheHoldWhenALegacyDecisionDoesNotNameTheRebuiltCopy(String failureCode, boolean resolved)
            throws Exception {
        var store = new GrowingStore();
        var growing = growingService(store);
        store.add("before admission", null);
        var stopped = stoppedErasure(growing, "FAILED", failureCode);
        store.add("delivered after admission", "https://chat.example.test/copy/2");

        var events = recover(manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"administratorAccountIds":{"ORG_ID":%d},
                 "facts":[{"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[],"externalCopiesRemoved":%b}}]}
                """.formatted(stopped.administrator(), stopped.person(), resolved)), growing);

        assertThat(fixtureRows.queryForObject(
                        "SELECT selections_json FROM person_data_request WHERE id = ?",
                        String.class,
                        stopped.request()))
                .as("the request lists the copy that the rebuild found")
                .contains("https://chat.example.test/copy/2");
        assertThat(store.erased()).isEmpty();
        assertStopped(stopped, "FAILED", RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR, true);
        assertThat(waitingForAdministrator(events)).isEqualTo(1);
    }

    /** Restore the request after a real Resume. The locator can stay the same when the provider write changes. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldReplayOnlyTheReviewedRevisionAndKeepTheUnconfirmedOutcome(boolean changed) throws Exception {
        var store = new GrowingStore();
        List<Map<String, Object>> decisions = new ArrayList<>();
        var growing = advisedService(TestDataOwner.registry(store), (kind, refs) -> {
            if (refs.containsKey("copyDigests")) decisions.add(refs);
        });
        var stopped = stoppedErasure(growing, "FAILED", "STORE_ERASURE_FAILED");
        String locator = "https://chat.example.test/copy/3";
        store.add("comment", locator);
        store.revision = "original";
        assertThatThrownBy(() -> growing.requestErasure(stopped.request(), stopped.administrator(), false, true))
                .isInstanceOf(ExternalCopiesFoundOnResume.class);
        growing.requestErasure(stopped.request(), stopped.administrator(), false, true);
        assertThat(decisions).singleElement().satisfies(refs -> {
            assertThat(refs).containsEntry("externalCopiesUnconfirmed", true);
            assertThat(refs.get("externalCopiesRemoved")).isNotEqualTo(true);
            assertThat(refs.toString()).doesNotContain(locator);
        });
        var digests = mapper.writeValueAsString(decisions.getFirst().get("copyDigests"));
        fixtureRows.update(
                "UPDATE person_data_request SET state='FAILED', failure_code=? WHERE id=?",
                RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR,
                stopped.request());
        if (changed) store.revision = "edited";
        String fact = """
                {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[],"externalCopiesRemoved":false,
                  "externalCopiesUnconfirmed":true,"copyDigests":%s}}""".formatted(stopped.person(), digests);
        var events = recover(factsManifest(stopped.administrator(), fact), growing);

        assertThat(waitingForAdministrator(events)).isEqualTo(changed ? 1 : 0);
        if (changed) {
            assertStopped(stopped, "FAILED", RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR, true);
            assertThat(store.erased()).isEmpty();
        } else {
            assertStopped(stopped, "COMPLETE", null, false);
            assertThat(store.erased()).hasSize(1);
        }
        assertThat(decisions).hasSize(1);
    }

    /**
     * A replayed account erasure that meets a copy whose provider write is unresolved is admitted and waits for an
     * administrator with its hold. Only a running server can check the copy's delivery, so startup goes on. The request
     * page names the copy, Resume names it again while it is unresolved, and the erasure finishes once it is settled.
     */
    @Test
    void shouldStartAndHoldARestoredAccountErasureThatMeetsAnUnresolvedCopy() throws Exception {
        var store = new GrowingStore();
        var growing = growingService(store);
        store.add("before the restore", null);
        store.unresolved(true);
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long person = account("Person with an unresolved copy");
        long provider = githubProvider();
        String subject = Long.toString(7_000_000 + person % 1_000_000);
        fixtureRows.update(
                "INSERT INTO identity(account_id,server_id,provider_user_key,provider_team_id,linked_at,linked_via)"
                        + " VALUES (?,?,?,'',now(),'MANUAL')",
                person,
                provider,
                subject);

        var events = recover(
                manifest(personFacts(
                        administratorId,
                        "{\"accountId\":%d,\"identities\":[],\"externalCopiesRemoved\":false}".formatted(person))),
                growing);

        UUID request = fixtureRows.queryForObject(
                "SELECT id FROM person_data_request WHERE (scope_json::jsonb)->>'accountId' = ?",
                UUID.class,
                Long.toString(person));
        var stopped = new StoppedErasure(Objects.requireNonNull(request), administratorId, person, provider, subject);
        assertStopped(stopped, "FAILED", RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR, true);
        assertThat(waitingForAdministrator(events)).isEqualTo(1);
        assertThat(store.erased()).isEmpty();
        assertThat(accounts.findById(person).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETING);
        assertThat(growing.get(stopped.request()).copies())
                .as("the request page names the copy for the administrator")
                .contains(new PersonDataService.ListedCopy(
                        0, GrowingStore.UNRESOLVED_COPY, PersonDataService.CopyHandler.ADMINISTRATOR));

        assertThatThrownBy(() -> growing.requestErasure(stopped.request(), administratorId, false, true))
                .isInstanceOf(PersonDataCopyUnresolved.class)
                .hasMessageContaining(GrowingStore.UNRESOLVED_REASON);
        assertStopped(stopped, "FAILED", RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR, true);

        store.unresolved(false);
        growing.requestErasure(stopped.request(), administratorId, false, false);
        growing.run(stopped.request());

        assertStopped(stopped, "COMPLETE", null, false);
        assertThat(store.erased()).extracting(row -> row.columns().get("key")).containsExactly("before the restore");
    }

    /** A replayed erasure of identities without an account waits the same way, and startup goes on. */
    @Test
    void shouldStartAndHoldARestoredIdentityErasureThatMeetsAnUnresolvedCopy() throws Exception {
        var store = new GrowingStore();
        var growing = growingService(store);
        store.add("before the restore", null);
        store.unresolved(true);
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long provider = githubProvider();
        String subject = Long.toString(5_000_000 + administratorId % 1_000_000);

        var events = recover(factsManifest(administratorId, """
                        {"kind":"PERSON_ERASED","refs":{"identities":[
                         {"providerType":"GITHUB","serverId":%d,"subject":"%s"}],
                         "externalCopiesRemoved":false}}""".formatted(provider, subject)), growing);

        UUID request = fixtureRows.queryForObject(
                "SELECT id FROM person_data_request WHERE administrator_account_id = ?", UUID.class, administratorId);
        var stopped = new StoppedErasure(Objects.requireNonNull(request), administratorId, 0, provider, subject);
        assertStopped(stopped, "FAILED", RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR, true);
        assertThat(waitingForAdministrator(events)).isEqualTo(1);
        assertThat(store.erased()).isEmpty();
        assertThat(growing.get(stopped.request()).copies())
                .contains(new PersonDataService.ListedCopy(
                        0, GrowingStore.UNRESOLVED_COPY, PersonDataService.CopyHandler.ADMINISTRATOR));
    }

    /**
     * A restored erasure that is still erasing selects the person's data again before its first step, once (#6793).
     * One that did so before the recovery point finds the later row when it looks a second time at its end. One that
     * stopped for an administrator stays as it is.
     */
    @ParameterizedTest
    @CsvSource({"ERASING,false", "ERASING,true", "FAILED,false"})
    void shouldSelectAgainOnceForARestoredErasureThatStillErases(String state, boolean selectedAgain) throws Exception {
        var store = new GrowingStore();
        var growing = growingService(store);
        store.add("before admission", null);
        boolean erasing = state.equals("ERASING");
        var stopped = stoppedErasure(growing, state, erasing ? null : RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR);
        resumable.add(stopped.request());
        if (selectedAgain) ErasureFixtures.pastTheOpenWrites(fixtureRows, stopped.request());
        store.add("after admission", null);

        recover(noFacts(), growing);

        if (erasing) {
            assertThat(store.erased())
                    .extracting(row -> row.columns().get("key"))
                    .containsExactly("before admission", "after admission");
            assertStopped(stopped, "COMPLETE", null, false);
        } else {
            assertThat(store.erased()).isEmpty();
            assertStopped(stopped, "FAILED", RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR, true);
        }
    }

    /** The replayed facts about a person whose stopped erasure froze a Slack reply with no delete outcome. */
    enum ReplyFacts {
        /** #5979 R3: a resolution alone, often the admission's, does not cover a reply that no delete settled. */
        RESOLUTION,
        /** #5979 R2: the original timeline passed the reply gate after the recovery point. */
        RESOLUTION_AND_SETTLED,
        /** #5979 R4: no fact names the person. */
        NONE,
        /** #5979 R2, the common restore: the admission predates the recovery point, so only the settled fact replays. */
        SETTLED
    }

    /**
     * A reply that recovery's rebuild finds and freezes for deletion needs no confirmation, as in Resume (#5865): the
     * found check leaves it out, so the erasure resumes. Recovery runs no outbox and never waits. It settles the reply
     * only on a replayed fact that the original timeline passed the reply gate; otherwise the request waits for an
     * administrator, and startup goes on (#5979). The gate's reply row shows that the erasure resumed.
     */
    @ParameterizedTest
    @EnumSource(ReplyFacts.class)
    void shouldResumeAStoppedErasureWithAFrozenReplyThroughTheReplyGate(ReplyFacts facts) throws Exception {
        long workspace = Objects.requireNonNull(workspace("recovery-replies").getId());
        String locator = "slack:T0RECOVERY/C0REPLIES/1700000000.000100?question=" + UUID.randomUUID();
        var store = new GrowingStore();
        var replies = new FrozenReplies();
        var service = advisedService(TestDataOwner.registry(store, replies), (kind, refs) -> {});
        store.add("before admission", null);
        var stopped = stoppedErasure(service, "FAILED", "STORE_ERASURE_FAILED");
        replies.add(workspace, locator);
        String resolution = """
                {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[],"externalCopiesRemoved":true}}""".formatted(stopped.person());
        // As the live gate writes it: the account, the identities of the request's scope and the reply's digest.
        String settled = """
                {"kind":"SLACK_REPLIES_SETTLED","refs":{"accountId":%d,"identities":[
                 {"providerType":"GITHUB","serverId":%d,"subject":"%s"}],"replyDigests":["%s"]}}""".formatted(
                        stopped.person(),
                        githubProvider(),
                        stopped.subject(),
                        PersonDataReplyDeletions.digest(workspace, locator));
        // A request that the restore holds as unfinished resumes in the unnamed loop; otherwise the account's admission
        // resumes it. The loop takes only a request admitted at or before the restore point, so NONE and SETTLED
        // restore
        // to now, and the settled fact alone separates their outcomes.
        if (facts == ReplyFacts.NONE || facts == ReplyFacts.SETTLED) resumable.add(stopped.request());
        Path manifest = switch (facts) {
            case RESOLUTION -> factsManifest(stopped.administrator(), resolution);
            case RESOLUTION_AND_SETTLED -> factsManifest(stopped.administrator(), resolution, settled);
            case NONE -> noFacts();
            case SETTLED ->
                manifest("""
                        {"version":1,"restorePoint":"%s","noLaterFacts":false,"administratorAccountIds":{"ORG_ID":%d},
                         "facts":[%s]}
                        """.formatted(Instant.now().truncatedTo(ChronoUnit.MICROS), stopped.administrator(), settled));
        };

        var events = recover(manifest, service);

        var recorded = fixtureRows.queryForList(
                "SELECT outcome, resolved_at FROM person_data_reply_deletion WHERE request_id = ? AND locator = ?",
                stopped.request(),
                locator);
        if (facts == ReplyFacts.RESOLUTION_AND_SETTLED || facts == ReplyFacts.SETTLED) {
            assertThat(replies.erased()).hasSize(1);
            assertThat(recorded).as("a completed erasure forgets its replies").isEmpty();
            assertStopped(stopped, "COMPLETE", null, false);
            assertThat(waitingForAdministrator(events)).isEqualTo(0);
        } else {
            assertThat(replies.erased()).isEmpty();
            assertThat(recorded)
                    .as("the reply gate ran, so the found check let the erasure resume")
                    .singleElement()
                    .satisfies(reply -> {
                        assertThat(reply.get("outcome")).isNull();
                        assertThat(reply.get("resolved_at")).isNull();
                    });
            assertStopped(stopped, "FAILED", RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR, true);
            assertThat(waitingForAdministrator(events)).isEqualTo(1);
        }
    }

    /**
     * #5979 R1: recovery admits an account whose erasure started after the recovery point, and freezes its reply. The
     * admission's resolution does not cover a reply that Hephaestus deletes, so the request waits for an administrator.
     */
    @Test
    void shouldWaitForAnAdministratorWhenRecoveryAdmitsAnAccountWithAReplyThatNoDeleteSettled() throws Exception {
        long workspace =
                Objects.requireNonNull(workspace("recovery-admitted-replies").getId());
        String locator = "slack:T0RECOVERY/C0ADMITTED/1700000000.000200?question=" + UUID.randomUUID();
        var replies = new FrozenReplies();
        var service = advisedService(TestDataOwner.registry(new GrowingStore(), replies), (kind, refs) -> {});
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long person = account("Person whose erasure started after the recovery point");
        replies.add(workspace, locator);

        var events = recover(factsManifest(administratorId, """
                        {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[],"externalCopiesRemoved":true}}""".formatted(person)), service);

        UUID request = fixtureRows.queryForObject(
                "SELECT id FROM person_data_request WHERE (scope_json::jsonb)->>'accountId' = ?",
                UUID.class,
                Long.toString(person));
        var waiting = service.get(Objects.requireNonNull(request)).request();
        assertThat(waiting.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(waiting.getFailureCode()).isEqualTo(RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR);
        assertThat(replies.erased()).isEmpty();
        assertThat(fixtureRows.queryForList(
                        "SELECT resolved_at FROM person_data_reply_deletion WHERE request_id = ?",
                        Timestamp.class,
                        request))
                .containsExactly((Timestamp) null);
        assertThat(waitingForAdministrator(events)).isEqualTo(1);
    }

    /**
     * #5979 R11: a person without an account whose erasure freezes a reply. Without a settled fact the request waits for
     * an administrator and startup goes on, with one request for the identities. A settled fact matches the identities
     * that this restore knows, so an identity of an unknown provider in either fact changes nothing.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldSettleOrHoldAReplyOfAPersonWithoutAnAccount(boolean settledFact) throws Exception {
        long workspace =
                Objects.requireNonNull(workspace("recovery-identity-replies").getId());
        String locator = "slack:T0RECOVERY/C0IDENTITY/1700000000.000300?question=" + UUID.randomUUID();
        var replies = new FrozenReplies();
        var service = advisedService(TestDataOwner.registry(new GrowingStore(), replies), (kind, refs) -> {});
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        githubProvider();
        String subject = Long.toString(6_000_000 + administratorId % 1_000_000);
        replies.add(workspace, locator);
        String identities = """
                [{"providerType":"GITHUB","serverId":%d,"subject":"%s"}]""".formatted(githubProvider(), subject);
        String person = """
                {"kind":"PERSON_ERASED","refs":{"identities":%s,"externalCopiesRemoved":true}}""".formatted(identities);
        String settled = """
                {"kind":"SLACK_REPLIES_SETTLED","refs":{"identities":%s,"replyDigests":["%s"]}}""".formatted(identities, PersonDataReplyDeletions.digest(workspace, locator));

        var events = recover(
                settledFact ? factsManifest(administratorId, person, settled) : factsManifest(administratorId, person),
                service);

        var requests = fixtureRows.queryForList(
                "SELECT state, failure_code FROM person_data_request WHERE administrator_account_id = ?",
                administratorId);
        assertThat(requests)
                .as("one request for the identities, and no second admission")
                .hasSize(1);
        if (settledFact) {
            assertThat(requests.getFirst().get("state")).isEqualTo("COMPLETE");
            assertThat(replies.erased()).hasSize(1);
            assertThat(waitingForAdministrator(events)).isEqualTo(0);
        } else {
            assertThat(requests.getFirst().get("state")).isEqualTo("FAILED");
            assertThat(requests.getFirst().get("failure_code"))
                    .isEqualTo(RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR);
            assertThat(replies.erased()).isEmpty();
            assertThat(waitingForAdministrator(events)).isEqualTo(1);
        }
    }

    /**
     * #5979: a person without an account is erased twice, the second time with one more identity, and neither erasure
     * has a settled fact. The first request waits for an administrator and holds only the first identity, so recovery
     * erases the added identity in a request of its own, and startup goes on. The facts carry their journal times, so
     * they replay in that order; recent times stay above the shared database's prune floor.
     */
    @Test
    void shouldEraseTheIdentitiesThatAWaitingRequestDoesNotHold() throws Exception {
        long workspace =
                Objects.requireNonNull(workspace("recovery-identity-added").getId());
        String locator = "slack:T0RECOVERY/C0ADDED/1700000000.000500?question=" + UUID.randomUUID();
        var replies = new FrozenReplies();
        var service = advisedService(TestDataOwner.registry(new GrowingStore(), replies), (kind, refs) -> {});
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long provider = githubProvider();
        String first = Long.toString(7_000_000 + administratorId % 1_000_000);
        String added = Long.toString(8_000_000 + administratorId % 1_000_000);
        replies.add(workspace, locator);
        String identity = """
                {"providerType":"GITHUB","serverId":%d,"subject":"%s"}""";
        Instant now = Instant.now();
        String fact = """
                {"kind":"PERSON_ERASED","refs":{"identities":[%s],"externalCopiesRemoved":true},"recordedAt":"%s"}""";
        String once = fact.formatted(identity.formatted(provider, first), now.minusSeconds(120));
        String again = fact.formatted(
                identity.formatted(provider, first) + "," + identity.formatted(provider, added), now.minusSeconds(60));

        var events = recover(factsManifest(administratorId, once, again), service);

        var requests = fixtureRows.queryForList(
                "SELECT id, state, failure_code FROM person_data_request WHERE administrator_account_id = ?"
                        + " ORDER BY created_at",
                administratorId);
        assertThat(requests)
                .as("the waiting request, and one request for the added identity")
                .hasSize(2);
        assertThat(requests)
                .extracting(request -> request.get("state"), request -> request.get("failure_code"))
                .containsOnly(tuple("FAILED", RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR));
        var holders = fixtureRows.queryForList("""
                SELECT provider_user_key, active_request_id FROM identity_restriction
                WHERE server_id = ? AND provider_user_key IN (?, ?) AND provider_team_id = '' AND kind = 'ERASED'
                ORDER BY provider_user_key
                """, provider, first, added);
        assertThat(holders)
                .extracting(holder -> holder.get("provider_user_key"), holder -> holder.get("active_request_id"))
                .containsExactly(
                        tuple(first, requests.get(0).get("id")),
                        tuple(added, requests.get(1).get("id")));
        assertThat(waitingForAdministrator(events))
                .as("each waiting request counts once, also when two facts name it")
                .isEqualTo(2);
    }

    /**
     * #5979: a settled fact covers only the replies that it names. Account A's first erasure settled its reply. A second
     * erasure of A added an identity that A does not link, and its reply gate never passed. Recovery completes A with the
     * settled fact, but no fact names the added identity's reply, so its request waits for an administrator.
     */
    @Test
    void shouldNotSettleTheReplyOfALaterErasureWithAnEarlierErasuresSettledFact() throws Exception {
        long workspace =
                Objects.requireNonNull(workspace("recovery-settled-scope").getId());
        String accountReply = "slack:T0RECOVERY/C0SCOPE/1700000000.000600?question=" + UUID.randomUUID();
        String addedReply = "slack:T0RECOVERY/C0SCOPE/1700000000.000700?question=" + UUID.randomUUID();
        var replies = new FrozenReplies();
        var service = advisedService(TestDataOwner.registry(new GrowingStore(), replies), (kind, refs) -> {});
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long person = account("Person erased again with an added identity");
        long provider = githubProvider();
        String added = Long.toString(9_000_000 + person % 1_000_000);
        replies.addFor(workspace, accountReply, scope -> Objects.equals(scope.accountId(), person));
        replies.addFor(
                workspace,
                addedReply,
                scope -> scope.identities().stream()
                        .anyMatch(identity -> identity.subject().equals(added)));
        Instant now = Instant.now();
        String first = """
                {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[],"externalCopiesRemoved":false},
                 "recordedAt":"%s"}""".formatted(person, now.minusSeconds(180));
        String settled =
                """
                {"kind":"SLACK_REPLIES_SETTLED","refs":{"accountId":%d,"identities":[],"replyDigests":["%s"]},
                 "recordedAt":"%s"}""".formatted(person, PersonDataReplyDeletions.digest(workspace, accountReply), now.minusSeconds(120));
        String again = """
                {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[
                 {"providerType":"GITHUB","serverId":%d,"subject":"%s"}],
                 "externalCopiesRemoved":false},"recordedAt":"%s"}""".formatted(person, provider, added, now.minusSeconds(60));

        var events = recover(factsManifest(administratorId, first, settled, again), service);

        // A completed request keeps no scope, so the account's erasure shows as no unfinished request and an erased
        // account reply. This test registers no account store, so the account itself stays DELETING.
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM person_data_request WHERE (scope_json::jsonb)->>'accountId' = ?",
                        Long.class,
                        Long.toString(person)))
                .as("the account's erasure completes with its settled fact")
                .isZero();
        UUID holder = fixtureRows.queryForObject("""
                SELECT active_request_id FROM identity_restriction
                WHERE server_id = ? AND provider_user_key = ? AND provider_team_id = '' AND kind = 'ERASED'
                """, UUID.class, provider, added);
        assertThat(holder)
                .as("the added identity stays held by its waiting request")
                .isNotNull();
        var waiting =
                fixtureRows.queryForMap("SELECT state, failure_code FROM person_data_request WHERE id = ?", holder);
        assertThat(waiting.get("state")).isEqualTo("FAILED");
        assertThat(waiting.get("failure_code")).isEqualTo(RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR);
        var reply = fixtureRows.queryForMap(
                "SELECT outcome, resolved_at FROM person_data_reply_deletion WHERE request_id = ? AND locator = ?",
                holder,
                addedReply);
        assertThat(reply.get("outcome")).as("no delete ran").isNull();
        assertThat(reply.get("resolved_at"))
                .as("nothing settled the added identity's reply")
                .isNull();
        assertThat(replies.erased())
                .extracting(row -> row.columns().get("locator"))
                .containsExactly(accountReply);
        assertThat(waitingForAdministrator(events)).isEqualTo(1);
    }

    /**
     * #5979: the restore holds two replies, X and Y. Before the original erasure ran, retention removed X's rows, so that
     * erasure froze and settled only Y, and its fact names only Y. X can still be in Slack: recovery resolves Y and the
     * request waits for an administrator for X.
     */
    @Test
    void shouldWaitForAReplyThatTheOriginalErasureNeverFroze() throws Exception {
        long workspace =
                Objects.requireNonNull(workspace("recovery-retained-replies").getId());
        String retained = "slack:T0RECOVERY/C0RETAINED/1700000000.000800?question=" + UUID.randomUUID();
        String settledReply = "slack:T0RECOVERY/C0RETAINED/1700000000.000900?question=" + UUID.randomUUID();
        var replies = new FrozenReplies();
        var service = advisedService(TestDataOwner.registry(new GrowingStore(), replies), (kind, refs) -> {});
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long person = account("Person whose earlier reply retention removed");
        replies.add(workspace, retained);
        replies.add(workspace, settledReply);
        String erased = """
                {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[],"externalCopiesRemoved":false}}""".formatted(person);
        String settled = """
                {"kind":"SLACK_REPLIES_SETTLED","refs":{"accountId":%d,"identities":[],"replyDigests":["%s"]}}""".formatted(person, PersonDataReplyDeletions.digest(workspace, settledReply));

        var events = recover(factsManifest(administratorId, erased, settled), service);

        UUID request = fixtureRows.queryForObject(
                "SELECT id FROM person_data_request WHERE (scope_json::jsonb)->>'accountId' = ?",
                UUID.class,
                Long.toString(person));
        var waiting = service.get(Objects.requireNonNull(request)).request();
        assertThat(waiting.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(waiting.getFailureCode()).isEqualTo(RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR);
        Map<String, Map<String, Object>> rows = new HashMap<>();
        fixtureRows
                .queryForList(
                        "SELECT locator, outcome, resolved_at FROM person_data_reply_deletion WHERE request_id = ?",
                        request)
                .forEach(row -> rows.put((String) row.get("locator"), row));
        assertThat(rows.get(retained))
                .as("no fact names the retained reply")
                .containsEntry("outcome", null)
                .containsEntry("resolved_at", null);
        assertThat(rows.get(settledReply)).as("the fact names this reply").doesNotContainEntry("resolved_at", null);
        assertThat(replies.erased()).isEmpty();
        assertThat(waitingForAdministrator(events)).isEqualTo(1);
    }

    /**
     * #5979: a newer release can write a fact of a kind that this release does not know. Recovery refuses the manifest
     * before any step, so it never replays part of what the journal says.
     */
    @ParameterizedTest
    @ValueSource(strings = {"\"A_KIND_FROM_A_NEWER_RELEASE\"", "0", "\"0\""})
    void shouldRefuseAFactWithoutAKnownKindNameBeforeAnyStep(String kind, CapturedOutput output) throws Exception {
        long person = account("Person named next to a fact of an unknown kind");

        assertBlocked(manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"ACCOUNT_ERASED","refs":{"accountId":%d}},
                 {"kind":%s,"refs":{"accountId":%d}}]}
                """.formatted(person, kind, person)));

        assertThat(output).contains("MANIFEST_INVALID");
        assertThat(accounts.findById(person).orElseThrow().getStatus()).isEqualTo(Account.Status.ACTIVE);
    }

    /**
     * #5979: the reply gate's first passing pass records that the person's replies are settled, in its own transaction.
     * A pass that rolls back records nothing, so the fact never claims replies that no committed pass settled.
     */
    @Test
    void shouldRecordThatTheRepliesAreSettledOnlyWithAPassThatCommits() {
        long workspace =
                Objects.requireNonNull(workspace("recovery-settled-fact").getId());
        String locator = "slack:T0RECOVERY/C0SETTLED/1700000000.000400?question=" + UUID.randomUUID();
        var replies = new FrozenReplies();
        var service = advisedService(
                TestDataOwner.registry(new GrowingStore(), replies), beans.getBean(PrivacyJournal.class));
        replies.add(workspace, locator);
        var stopped = stoppedErasure(service, "ERASING", null);
        service.run(stopped.request());
        fixtureRows.update(
                "UPDATE person_data_reply_deletion SET outcome = 'DELETED' WHERE request_id = ?", stopped.request());

        replies.failNextErase();
        service.run(stopped.request());

        assertThat(settledFacts(stopped.request()))
                .as("the failed pass rolled back its fact")
                .isZero();
        assertThat(service.get(stopped.request()).request().getState()).isNotEqualTo(PersonDataRequest.State.COMPLETE);

        service.requestErasure(stopped.request(), stopped.administrator(), false, false);
        service.run(stopped.request());

        assertThat(service.get(stopped.request()).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(settledFacts(stopped.request())).isEqualTo(1);
    }

    /** An erasure without frozen replies has no reply gate to settle, so it records no settled fact. */
    @Test
    void shouldRecordNoSettledFactForAnErasureWithoutReplies() {
        var service = advisedService(
                TestDataOwner.registry(new GrowingStore(), new FrozenReplies()), beans.getBean(PrivacyJournal.class));
        var stopped = stoppedErasure(service, "ERASING", null);

        service.run(stopped.request());

        assertThat(service.get(stopped.request()).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(settledFacts(stopped.request())).isZero();
    }

    private long settledFacts(UUID request) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT count(*) FROM privacy_journal WHERE kind = 'SLACK_REPLIES_SETTLED' AND erasure_request_id = ?",
                Long.class,
                request));
    }

    /** A version 1 manifest with these facts, after a recovery point that every test request postdates. */
    private Path factsManifest(long administratorId, String... facts) throws Exception {
        return manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"administratorAccountIds":{"ORG_ID":%d},
                 "facts":[%s]}
                """.formatted(administratorId, String.join(",", facts)));
    }

    /**
     * A restored erasure that no fact names and that fails again keeps its hold, as on main, and startup goes on: an
     * administrator resolves it on the person data requests page.
     */
    @Test
    void shouldStartWhileARestoredErasureThatNoFactNamesStillFails() throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long personId = account("Restored erasure that fails again");
        var failing =
                new JdbcPersonDataStore(
                        beans.getBean(NamedParameterJdbcTemplate.class),
                        mapper,
                        "recovery_failing_store",
                        "account",
                        "t.id=:account",
                        "id",
                        "id",
                        "display_name='erased'") {
                    @Override
                    public long erase(PersonDataSelection selection, PersonScope person) {
                        throw new IllegalStateException("store still unavailable");
                    }
                };
        var failingService = advisedService(TestDataOwner.registry(failing), (kind, refs) -> {});
        UUID request = failingService
                .preview(administratorId, personId, List.of())
                .request()
                .getId();
        failingService.requestErasure(request, administratorId, false, false);
        resumable.add(request);
        Path manifest = noFacts();
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing, failingService)) {
            context.refresh();
            assertThat(processing).isTrue();
        }

        assertThat(fixtureRows.queryForObject(
                        "SELECT state FROM person_data_request WHERE id = ?", String.class, request))
                .isEqualTo("FAILED");
    }

    /**
     * A restart of an interrupted recovery finds the account erased, without its identity rows. An identity that the
     * erasure restricted needs nothing more. One that the account never linked has no hold yet, and still needs the
     * administrator path.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldNeedTheAdministratorAgainOnlyForAnUnheldIdentityOfAnErasedAccount(
            boolean restricted, CapturedOutput output) throws Exception {
        var inventory = beans.getBean(IdentityProviderRepository.class);
        if (inventory
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .isEmpty())
            inventory.saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com"));
        long provider = Objects.requireNonNull(inventory
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseThrow()
                .getId());
        long person = account("Erased by an earlier start of the recovery");
        fixtureRows.update(
                "UPDATE account SET status = 'DELETED', deleted_at = CURRENT_TIMESTAMP WHERE id = ?", person);
        String subject = Long.toString(5_000_000 + person % 1_000_000);
        if (restricted)
            fixtureRows.update(
                    "INSERT INTO identity_restriction(id, server_id, provider_user_key, provider_team_id, kind)"
                            + " VALUES (gen_random_uuid(), ?, ?, '', 'ERASED')",
                    provider,
                    subject);
        Path manifest = manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[
                  {"providerType":"GITHUB","serverId":%d,"subject":"%s"}],
                  "externalCopiesRemoved":false}}]}
                """.formatted(person, provider, subject));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            if (restricted) {
                context.refresh();
                assertThat(processing).isTrue();
            } else {
                assertThatThrownBy(context::refresh).hasStackTraceContaining("Erasure recovery is incomplete");
                assertThat(output).contains("MANIFEST_INVALID");
            }
        }
    }

    /** A resolved erasure of an account that the restore lacks has nothing to erase under the account. */
    @Test
    void shouldStartWhenTheRestoreLacksTheAccountOfAResolvedErasure() throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        Path manifest = manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"administratorAccountIds":{"ORG_ID":%d},
                 "facts":[{"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[],
                  "externalCopiesRemoved":true}}]}
                """.formatted(administratorId, absentAccount()));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }
    }

    /**
     * Progress comes only from the request. A start that stops at any store leaves the request unfinished, also after the
     * account store already set the account {@code DELETED}; the next start resumes it. Once it finished, admission
     * starts nothing new.
     */
    @ParameterizedTest
    @ValueSource(strings = {"recovery_restart_account", "recovery_restart_later"})
    void shouldResumeAnInterruptedAccountErasureFromItsRequestAtEveryRestartPoint(
            String failingStore, CapturedOutput output) throws Exception {
        long person = account("Erasure interrupted at " + failingStore);
        var failures = new AtomicInteger(1);
        var named = beans.getBean(NamedParameterJdbcTemplate.class);
        var accountStore = restartStore(named, "recovery_restart_account", "status='DELETED'", failingStore, failures);
        var laterStore = restartStore(named, "recovery_restart_later", "display_name='erased'", failingStore, failures);
        var journal = new RecordingPrivacyJournal();
        var restartService = advisedService(TestDataOwner.registry(accountStore, laterStore), journal);
        String manifest = """
                {"version":1,"restorePoint":"%s","noLaterFacts":false,"facts":[
                 {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[],"externalCopiesRemoved":false}}]}
                """;

        try (var context = context(
                manifest(manifest.formatted("2026-01-01T00:00:00Z", person)), new AtomicBoolean(), restartService)) {
            assertThatThrownBy(context::refresh).hasStackTraceContaining("ERASURE_INCOMPLETE");
        }
        if (failingStore.equals("recovery_restart_later"))
            assertThat(accounts.findById(person).orElseThrow().getStatus())
                    .as("the account store ran before the later one failed")
                    .isEqualTo(Account.Status.DELETED);

        var processing = new AtomicBoolean();
        try (var context =
                context(manifest(manifest.formatted("2026-01-01T00:00:00Z", person)), processing, restartService)) {
            context.refresh();
            assertThat(processing).isTrue();
        }
        assertThat(accounts.findById(person).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETED);

        // A later recovery names the same account again: its erasure finished, so admission starts nothing new.
        int recorded = journal.facts().size();
        try (var context = context(
                manifest(manifest.formatted("2026-01-02T00:00:00Z", person)), new AtomicBoolean(), restartService)) {
            context.refresh();
        }
        assertThat(journal.facts())
                .as("a new erasure would record its person fact")
                .hasSize(recorded);
    }

    private JdbcPersonDataStore restartStore(
            NamedParameterJdbcTemplate named,
            String name,
            String redaction,
            String failingStore,
            AtomicInteger failures) {
        return new JdbcPersonDataStore(
                named, mapper, name, "account", "t.id=:account AND NOT (" + redaction + ")", "id", "id", redaction) {
            @Override
            public long erase(PersonDataSelection selection, PersonScope person) {
                if (name.equals(failingStore) && failures.getAndDecrement() > 0)
                    throw new IllegalStateException("store unavailable on the first start");
                return super.erase(selection, person);
            }
        };
    }

    /**
     * A listed identity that the account does not link is done only when its restriction's request finished or is the
     * account's own. An address restriction or another person's request leaves it to the administrator.
     */
    @ParameterizedTest
    @ValueSource(strings = {"OWN_REQUEST", "OTHER_REQUEST", "ERASED_ADDRESS"})
    void shouldTakeAnUnlinkedIdentityAsDoneOnlyFromItsRestrictionsRequest(String restriction, CapturedOutput output)
            throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long provider = githubProvider();
        long person = account("Person whose identity a restriction names");
        long other = account("Another person with an erasure");
        UUID own = service.preview(administratorId, person, List.of()).request().getId();
        service.requestErasure(own, administratorId, false, false);
        UUID foreign =
                service.preview(administratorId, other, List.of()).request().getId();
        service.requestErasure(foreign, administratorId, false, false);
        String subject = Long.toString(6_000_000 + person % 1_000_000);
        fixtureRows.update(
                "INSERT INTO identity_restriction(id, server_id, provider_user_key, provider_team_id, kind, active_request_id)"
                        + " VALUES (gen_random_uuid(), ?, ?, '', ?, ?)",
                provider,
                subject,
                restriction.equals("ERASED_ADDRESS") ? "ERASED_ADDRESS" : "ERASED",
                switch (restriction) {
                    case "OWN_REQUEST" -> own;
                    case "OTHER_REQUEST" -> foreign;
                    default -> null;
                });
        Path manifest = manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[
                  {"providerType":"GITHUB","serverId":%d,"subject":"%s"}],
                  "externalCopiesRemoved":false}}]}
                """.formatted(person, provider, subject));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            if (restriction.equals("OWN_REQUEST")) {
                context.refresh();
                assertThat(processing).isTrue();
                assertThat(service.get(own).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
            } else {
                assertThatThrownBy(context::refresh).hasStackTraceContaining("Erasure recovery is incomplete");
                assertThat(output).contains("MANIFEST_INVALID");
            }
        }
    }

    /** An earlier start of the recovery erased the link already, so only the open request still names the account. */
    @Test
    void shouldFinishTheErasureOfTheUnclaimedAccountThatAnEarlierStartBegan() throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long provider = githubProvider();
        long unclaimed = Objects.requireNonNull(
                accounts.saveAndFlush(Account.unclaimed("Synced member")).getId());
        String subject = Long.toString(8_000_000 + unclaimed % 1_000_000);
        fixtureRows.update(
                "INSERT INTO identity(account_id,server_id,provider_user_key,provider_team_id,linked_at,linked_via)"
                        + " VALUES (?,?,?,'',now(),'ROSTER')",
                unclaimed,
                provider,
                subject);
        UUID begun =
                service.preview(administratorId, unclaimed, List.of()).request().getId();
        service.requestErasure(begun, administratorId, false, false);
        fixtureRows.update("DELETE FROM identity WHERE account_id = ?", unclaimed);
        Path manifest = manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[
                  {"providerType":"GITHUB","serverId":%d,"subject":"%s"}],
                  "externalCopiesRemoved":false}}]}
                """.formatted(account("Person who used another account"), provider, subject));
        try (var context = context(manifest, new AtomicBoolean())) {
            context.refresh();
        }
        assertThat(service.get(begun).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    /** An identity that another restored account links names a different person: main stopped on the conflict too. */
    @Test
    void shouldStopWhenAListedIdentityBelongsToAnotherRestoredAccount(CapturedOutput output) throws Exception {
        long provider = githubProvider();
        long person = account("Person who deleted their account");
        long other = account("Person who still links the identity");
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        String subject = Long.toString(7_000_000 + person % 1_000_000);
        fixtureRows.update(
                "INSERT INTO identity(account_id,server_id,provider_user_key,provider_team_id,linked_at,linked_via)"
                        + " VALUES (?,?,?,'',now(),'MANUAL')",
                other,
                provider,
                subject);
        assertBlocked(manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"administratorAccountIds":{"ORG_ID":%d},
                 "facts":[{"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[
                  {"providerType":"GITHUB","serverId":%d,"subject":"%s"}],
                  "externalCopiesRemoved":false}}]}
                """.formatted(administratorId, person, provider, subject)));
        assertThat(output).contains("IDENTITY_INVALID");
        assertThat(accounts.findById(other).orElseThrow().getStatus()).isEqualTo(Account.Status.ACTIVE);
    }

    private long githubProvider() {
        return serverId(IdentityProviderType.GITHUB, "https://github.com");
    }

    private long serverId(IdentityProviderType type, String url) {
        var inventory = beans.getBean(IdentityProviderRepository.class);
        return Objects.requireNonNull(inventory
                .findByTypeAndServerUrl(type, url)
                .orElseGet(() -> inventory.saveAndFlush(new IdentityProvider(type, url)))
                .getId());
    }

    private Workspace workspace(String slug) {
        return beans.getBean(WorkspaceRepository.class)
                .save(WorkspaceTestFixtures.activeWorkspace(
                        slug + "-" + UUID.randomUUID().toString().substring(0, 8)));
    }

    private long account(String name) {
        return Objects.requireNonNull(accounts.saveAndFlush(new Account(name)).getId());
    }

    /**
     * An account ID that no row holds, just above the account sequence and table. Recovery moves the shared sequence
     * past every account that a fact names, so a far ID would move the account IDs of every later test with it.
     */
    private long absentAccount() {
        return Objects.requireNonNull(fixtureRows.queryForObject("""
                SELECT GREATEST((SELECT last_value FROM public.account_id_seq),
                                (SELECT COALESCE(max(id), 0) FROM public.account)) + 10000
                """, Long.class));
    }

    /** The confirmation of an end that shortens one version and does not end it at once. */
    @Test
    void shouldExportAndEraseThePublicationForTheExactUnlinkedSlackSubject() {
        var subject = new PersonIdentity(19, "UMEMBER", "TRECOVERY");
        var person = new PersonScope(null, List.of(subject), List.of());
        UUID target = UUID.randomUUID();
        UUID unrelated = UUID.randomUUID();
        for (var publication : Map.of(target, subject, unrelated, new PersonIdentity(19, "UMEMBER", "TOTHER"))
                .entrySet()) {
            fixtureRows.update(
                    """
                    INSERT INTO event_publication(id, listener_id, event_type, publication_date, serialized_event)
                    VALUES (?, 'slack-withdrawal-test', 'SlackOptOutConfirmation', clock_timestamp(), ?)
                    """,
                    publication.getKey(),
                    mapper.writeValueAsString(Map.of("subjectIdentity", publication.getValue())));
        }
        var store = publications();
        var selection = store.select(person);
        assertThat(selection.rows())
                .singleElement()
                .satisfies(row -> assertThat(row.columns().get("id")).isEqualTo(target.toString()));
        assertThat(PersonDataBundles.records(store, selection, person)).hasSize(1);
        assertThat(store.erase(selection, person)).isEqualTo(1);
        assertThat(fixtureRows.queryForList(
                        "SELECT id FROM event_publication WHERE id IN (?,?)", UUID.class, target, unrelated))
                .containsExactly(unrelated);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PUBLISHED", "FAILED"})
    void shouldExportTheReviewCommandsOfThePersonThatStillWait(String status) {
        var commands = new WaitingCommands(status);
        try {
            var store = publications();
            assertThat(PersonDataBundles.records(store, store.select(commands.person), commands.person))
                    .singleElement()
                    .satisfies(row -> {
                        assertThat(row.path("id").asString()).isEqualTo(commands.own.toString());
                        assertThat(row.path("status").asString()).isEqualTo(status);
                    });
        } finally {
            commands.remove();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"PUBLISHED", "FAILED"})
    void shouldEraseTheReviewCommandsOfThePersonThatStillWait(String status) {
        var commands = new WaitingCommands(status);
        try {
            var store = publications();
            assertThat(store.erase(store.select(commands.person), commands.person))
                    .isEqualTo(1);
            assertThat(commands.stored()).containsExactlyInAnyOrderElementsOf(commands.others);
        } finally {
            commands.remove();
        }
    }

    private PersonDataContributor publications() {
        return beans.getBean(PublicationPersonDataCatalog.class).contributors().stream()
                .filter(contributor -> contributor.store().equals("event_publication"))
                .findFirst()
                .orElseThrow();
    }

    /** One command that the person wrote, and rows that each differ from it in one part of the match. */
    private final class WaitingCommands {
        private final String status;
        private final String listener = "waiting-command-" + UUID.randomUUID();
        private final PersonScope person = new PersonScope(
                null,
                List.of(new PersonIdentity(9_000_019L, "4711", null), new PersonIdentity(9_000_019L, "4713", "TEAM")),
                List.of());
        private final UUID own;
        private final List<UUID> others;

        WaitingCommands(String status) {
            this.status = status;
            own = store(BotCommandReceivedEvent.class.getName(), 9_000_019L, 4711L);
            others = List.of(
                    store(BotCommandReceivedEvent.class.getName(), 9_000_020L, 4711L),
                    store(BotCommandReceivedEvent.class.getName(), 9_000_019L, 4712L),
                    store(BotCommandReceivedEvent.class.getName(), 9_000_019L, 4713L),
                    store("test.AnotherEvent", 9_000_019L, 4711L));
        }

        private UUID store(String type, long provider, long author) {
            var id = UUID.randomUUID();
            var command = new BotCommandReceivedEvent(IntegrationKind.GITHUB, 1L, 2L, provider, author, 3L, null);
            fixtureRows.update("""
                    INSERT INTO event_publication(id, listener_id, event_type, publication_date, serialized_event, status)
                    VALUES (?, ?, ?, clock_timestamp(), ?, ?)
                    """, id, listener, type, mapper.writeValueAsString(command), status);
            return id;
        }

        List<UUID> stored() {
            return fixtureRows.query(
                    "SELECT id FROM event_publication WHERE listener_id = ?",
                    (row, index) -> Objects.requireNonNull(row.getObject(1, UUID.class)),
                    listener);
        }

        void remove() {
            fixtureRows.update("DELETE FROM event_publication WHERE listener_id = ?", listener);
        }
    }

    @Test
    void shouldResumeRecoveryWhenTheJournalBucketReturns() throws Exception {
        var operator = new Account("Journal recovery operator");
        operator.setOrganizationAdmin(true);
        var administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(operator).getId());
        var accountId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Restored person")).getId());
        var available = new AtomicBoolean();
        PrivacyJournalObjectStore bucket = new PrivacyJournalObjectStore() {
            @Override
            public boolean store(String key, byte[] bytes) {
                return available.get();
            }

            @Override
            public boolean verified() {
                return available.get();
            }
        };
        var shipping = new PrivacyJournalShipping(
                jdbc,
                mapper,
                Optional.of(bucket),
                beans.getBean(MeterRegistry.class),
                beans.getBean(TransactionTemplate.class));
        var journal = new DatabasePrivacyJournal(jdbc, mapper, Optional.of(resolver), shipping);
        var recoveryService = advisedService(beans.getBean(PersonDataRegistry.class), journal, shipping);
        Path manifest = manifest(personFacts(
                administratorId,
                mapper.writeValueAsString(
                        Map.of("accountId", accountId, "identities", List.of(), "externalCopiesRemoved", false))));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing, recoveryService)) {
            assertThatThrownBy(context::refresh).hasStackTraceContaining("Erasure recovery is incomplete");
            assertThat(processing).isFalse();
        }
        assertThat(accounts.findById(accountId).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETING);

        available.set(true);
        try (var context = context(manifest, processing, recoveryService)) {
            context.refresh();
            assertThat(processing).isTrue();
        }
        assertThat(accounts.findById(accountId).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETED);
        assertThat(fixtureRows.queryForObject("""
                SELECT count(*) FROM privacy_journal
                WHERE refs ->> 'accountId' = ? AND requires_shipping AND shipped_at IS NULL
                """, Long.class, accountId.toString()))
                .isZero();
    }

    @Test
    void shouldReapplyAnErasureLostByARestoreBeforeProcessingStarts() throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var person = new Account("Restored personal name");
        person.setPrimaryEmail("restored-person@example.test");
        long personId = Objects.requireNonNull(accounts.saveAndFlush(person).getId());
        // Save the journal fact outside the transaction, then restore the database state from before admission.
        var transactions = new TransactionTemplate(beans.getBean(PlatformTransactionManager.class));
        var recovery = Objects.requireNonNull(transactions.execute(status -> {
            var service = beans.getBean(PersonDataService.class);
            var id = service.preview(administratorId, personId, List.of())
                    .request()
                    .getId();
            service.requestErasure(id, administratorId, false, false);
            var refs = Objects.requireNonNull(beans.getBean(JdbcTemplate.class)
                    .queryForObject(
                            "SELECT refs::text FROM privacy_journal WHERE entry_id = ? AND kind = 'PERSON_ERASED'",
                            String.class,
                            id));
            status.setRollbackOnly();
            return refs;
        }));
        assertThat(accounts.findById(personId).orElseThrow().getStatus()).isEqualTo(Account.Status.ACTIVE);
        Path manifest = manifest(personFacts(administratorId, recovery));
        var journal = new RecordingPrivacyJournal();
        var recordingService = advisedService(beans.getBean(PersonDataRegistry.class), journal);
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing, recordingService)) {
            context.registerBean("erasureBeforeProcessing", Runnable.class, () -> () -> {
                Account erased = accounts.findById(personId).orElseThrow();
                assertThat(erased.getStatus()).isEqualTo(Account.Status.DELETED);
                assertThat(erased.getPrimaryEmail()).isNull();
                assertThat(erased.getDisplayName()).doesNotContain("Restored personal name");
            });
            context.refresh();
            assertThat(processing).isTrue();
        }
        assertThat(journal.facts()).singleElement().satisfies(fact -> {
            assertThat(fact.kind()).isEqualTo(PrivacyJournalKind.PERSON_ERASED);
            assertThat(fact.refs()).containsEntry("accountId", personId).containsKey("identities");
        });
        // The same recovery configuration is safe after a restart.
        try (var context = context(manifest, new AtomicBoolean())) {
            context.refresh();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"FAILED", "ERASING"})
    void shouldResumeAnInterruptedErasureBeforeProcessingStarts(String state) throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long personId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Interrupted person")).getId());
        var request = service.preview(administratorId, personId, List.of()).request();
        service.requestErasure(request.getId(), administratorId, false, false);
        fixtureRows.update(
                "UPDATE person_data_request SET state=?,failure_code='STORE_ERASURE_FAILED' WHERE id=?",
                state,
                request.getId());
        Path manifest = manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"administratorAccountIds":{"ORG_ID":%d},"facts":[
                 {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[],"externalCopiesRemoved":false}}]}
                """.formatted(administratorId, personId));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.registerBean(
                    "resumedBeforeProcessing",
                    Runnable.class,
                    () -> () -> assertThat(
                                    service.get(request.getId()).request().getState())
                            .isEqualTo(PersonDataRequest.State.COMPLETE));
            context.refresh();
            assertThat(processing).isTrue();
        }
    }

    @Test
    void shouldKeepProcessingStoppedWhenReapplicationCannotComplete(CapturedOutput output) throws Exception {
        long personId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Restored person")).getId());
        // The removed copies of a restored account need the administrator that the manifest lacks.
        assertBlocked(manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[],"externalCopiesRemoved":true}}]}
                """.formatted(personId)));
        assertThat(output).contains("MANIFEST_INVALID").doesNotContain("ERASURE_INCOMPLETE");
        assertThat(fixtureRows.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM person_data_request WHERE (scope_json::jsonb) ->> 'accountId' = ?)",
                        Boolean.class,
                        Long.toString(personId)))
                .isFalse();
    }

    /** An erasure of an account that the restore lacks needs no administrator: nothing is erased under the account. */
    @Test
    void shouldStartWithoutAnAdministratorWhenTheRestoreLacksTheErasedAccount() throws Exception {
        long absentAccountId = absentAccount();
        Path manifest = manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[],"externalCopiesRemoved":false}}]}
                """.formatted(absentAccountId));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }
        assertThat(fixtureRows.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM person_data_request WHERE (scope_json::jsonb) ->> 'accountId' = ?)",
                        Boolean.class,
                        Long.toString(absentAccountId)))
                .isFalse();
    }

    /** #5447 B2: a person whose copies are both removed and not confirmed gone stops recovery before any step. */
    @Test
    void shouldRefuseBothExternalCopyResolutionsBeforeAnyErasure(CapturedOutput output) throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long personId = Objects.requireNonNull(accounts.saveAndFlush(new Account("Person with two resolutions"))
                .getId());

        assertBlocked(manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"administratorAccountIds":{"ORG_ID":%d},"facts":[
                 {"kind":"PERSON_ERASED",
                  "refs":{"accountId":%d,"identities":[],"externalCopiesRemoved":true,"externalCopiesUnconfirmed":true}}]}
                """.formatted(administratorId, personId)));

        assertThat(output).contains("MANIFEST_INVALID").doesNotContain("ERASURE_INCOMPLETE");
        assertThat(accounts.findById(personId).orElseThrow().getStatus()).isEqualTo(Account.Status.ACTIVE);
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM person_data_request WHERE (scope_json::jsonb)->>'accountId'=?",
                        Long.class,
                        Long.toString(personId)))
                .isZero();
    }

    @Test
    void shouldRejectDisplayNamesAndHideManifestContentFromStartupFailures() throws Exception {
        assertBlocked(manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"administratorAccountIds":{"ORG_ID":1},"facts":[
                 {"kind":"PERSON_ERASED","refs":{"identities":[{"providerType":"GITHUB","serverId":1,"subject":"private-display-name-canary"}],"externalCopiesRemoved":false}}]}
                """));
    }

    @Test
    void shouldReapplyNativeIdentitySuppressionForAllAdaptersBeforeProcessingStarts() throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        List<PersonDataRecovery.NativeIdentity> identities = List.of(
                new PersonDataRecovery.NativeIdentity("GITHUB", githubProvider(), "424242", null),
                new PersonDataRecovery.NativeIdentity(
                        "GITLAB",
                        serverId(IdentityProviderType.GITLAB, "https://recovery-gitlab.example.test"),
                        "434343",
                        null),
                new PersonDataRecovery.NativeIdentity(
                        "SLACK", serverId(IdentityProviderType.SLACK, "https://slack.com"), "URECOVERY", "TRECOVERY"),
                new PersonDataRecovery.NativeIdentity(
                        "OIDC",
                        serverId(IdentityProviderType.OIDC, "https://login.example.test/realms/school"),
                        "ada",
                        null),
                new PersonDataRecovery.NativeIdentity(
                        "OUTLINE",
                        serverId(IdentityProviderType.OUTLINE, "https://recovery-outline.example.test"),
                        "00000000-0000-4000-8000-000000000042",
                        null));
        Path manifest = manifest(personFacts(
                administratorId,
                mapper.writeValueAsString(Map.of("identities", identities, "externalCopiesRemoved", false))));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }
        var removals = beans.getBean(Removals.class);
        for (var identity : identities) {
            long serverId = identity.serverId();
            assertThat(removals.isRemoved(serverId, identity.subject(), identity.teamId()))
                    .isTrue();
        }
        // A person without an account still leaves a fact: the erasure by native identity alone.
        assertThat(fixtureRows.queryForList(
                        """
                        SELECT refs::text FROM privacy_journal WHERE kind = ?
                            AND entry_id IN (SELECT id FROM person_data_request WHERE administrator_account_id = ?)
                        """, String.class, PrivacyJournalKind.PERSON_ERASED.name(), administratorId))
                .singleElement()
                .satisfies(refs -> {
                    var fact = mapper.readTree(refs);
                    assertThat(fact.size()).isEqualTo(2);
                    assertThat(fact.path("externalCopiesRemoved")).isEqualTo(mapper.readTree("false"));
                    assertThat(fact.path("identities").values())
                            .containsExactlyInAnyOrderElementsOf(mapper.readTree(mapper.writeValueAsString(identities))
                                    .values());
                });
    }

    /**
     * A restore brings back an Outline document that names a person whose erasure came after the backup. The replay
     * takes the person off it again: no creator, editor or collaborator subject and no name. The document is the team's,
     * so its title and words stay, and Hephaestus still reads it.
     */
    @Test
    void shouldTakeAnErasedPersonOffARestoredOutlineDocumentAndKeepTheTeamsWords() throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        String server = "https://recovery-team-wiki.example.test";
        String team = "team-" + UUID.randomUUID();
        String erased = UUID.randomUUID().toString();
        String colleague = UUID.randomUUID().toString();
        long wiki = serverId(IdentityProviderType.OUTLINE, server);
        Workspace workspace = workspace("recovery-team-wiki");
        var outline = new Connection(workspace.getId(), IntegrationKind.OUTLINE, new OutlineConfig(server, team));

        ConnectionFixtures.bindServer(outline, wiki);
        ConnectionFixtures.reachState(outline, ConnectionState.ACTIVE);
        long connectionId = Objects.requireNonNull(
                beans.getBean(ConnectionRepository.class).saveAndFlush(outline).getId());
        var documents = beans.getBean(OutlineDocumentRepository.class);
        var restored = new OutlineDocument();
        restored.setWorkspaceId(workspace.getId());
        restored.setConnectionId(connectionId);
        restored.setDocumentId(UUID.randomUUID().toString());
        restored.setItemId(WorkFixtures.supply(
                        restored.getWorkspaceId(),
                        restored.getConnectionId(),
                        new ItemKind(ItemKind.DOCUMENT),
                        restored.getDocumentId(),
                        null)
                .itemId());
        restored.setCollectionId("collection");
        restored.setTitle("Onboarding guide");
        restored.setSlug("onboarding-guide");
        restored.setBodyMarkdown("Clone the repository, then run the setup script.");
        restored.setContentHash("hash");
        restored.setCreatedBySubject(erased);
        restored.setCreatedByName("Ada");
        restored.setUpdatedBySubject(erased);
        restored.setUpdatedByName("Ada");
        restored.setCollaboratorSubjects(List.of(erased, colleague));
        long documentId = Objects.requireNonNull(OrganizationJobs.workspace(workspace.getId())
                .call(() -> documents.saveAndFlush(restored))
                .getId());
        Path manifest = manifest(personFacts(
                administratorId,
                mapper.writeValueAsString(Map.of(
                        "identities",
                        List.of(new PersonDataRecovery.NativeIdentity("OUTLINE", wiki, erased, team)),
                        "externalCopiesRemoved",
                        false))));

        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }

        long workspaceId = Objects.requireNonNull(workspace.getId());
        var outlineSources = beans.getBean(Outline.class);
        var reading = new TransactionTemplate(beans.getBean(PlatformTransactionManager.class));
        OrganizationJobs.workspace(workspaceId)
                .run(() -> reading.executeWithoutResult(status -> {
                    OutlineDocument row = documents
                            .findByWorkspaceIdAndIdForProjection(
                                    workspaceId,
                                    outlineSources.active(workspaceId).getFirst(),
                                    documentId)
                            .orElseThrow();
                    assertThat(row.getCreatedBySubject()).isNull();
                    assertThat(row.getCreatedByName()).isNull();
                    assertThat(row.getUpdatedBySubject()).isNull();
                    assertThat(row.getUpdatedByName()).isNull();
                    assertThat(row.getCollaboratorSubjects()).containsExactly(colleague);
                    assertThat(row.getTitle()).isEqualTo("Onboarding guide");
                    assertThat(row.getSlug()).isEqualTo("onboarding-guide");
                    assertThat(row.getBodyMarkdown()).isEqualTo("Clone the repository, then run the setup script.");
                }));
    }

    @Test
    void shouldKeepProcessingStoppedAndHidePrivateInputWhenAStoreFails(CapturedOutput output) throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long personId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Store failure person")).getId());
        var failing =
                new JdbcPersonDataStore(
                        beans.getBean(NamedParameterJdbcTemplate.class),
                        mapper,
                        "recovery_failing_store",
                        "account",
                        "t.id=:account",
                        "id",
                        "id",
                        "display_name='erased'") {
                    @Override
                    public long erase(PersonDataSelection selection, PersonScope person) {
                        throw new IllegalStateException("private-display-name-canary");
                    }
                };
        var advisedService = advisedService(TestDataOwner.registry(failing), (kind, refs) -> {});
        Path manifest = manifest("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"administratorAccountIds":{"ORG_ID":%d},"facts":[
                 {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[],"externalCopiesRemoved":false}}]}
                """.formatted(administratorId, personId));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing, advisedService)) {
            assertThatThrownBy(context::refresh).hasStackTraceContaining("ERASURE_INCOMPLETE");
            assertThat(processing).isFalse();
        }
        assertThat(fixtureRows.queryForObject(
                        "SELECT state FROM person_data_request WHERE scope_json::jsonb->>'accountId'=?",
                        String.class,
                        Long.toString(personId)))
                .isEqualTo("FAILED");
        assertThat(output).contains("ERASURE_INCOMPLETE").doesNotContain("private-display-name-canary");
    }

    /**
     * A service with its own stores, and a suppression that records into the journal, with the production transaction
     * advice on each operation.
     */
    private PersonDataService advisedService(PersonDataRegistry registry, PrivacyJournal journal) {
        return advisedService(registry, journal, beans.getBean(PrivacyJournalShipping.class));
    }

    private PersonDataService advisedService(
            PersonDataRegistry registry, PrivacyJournal journal, PrivacyJournalShipping shipping) {
        var unadvised = new PersonDataService(
                new PersonDataScopeResolver(resolver, registry, new AccountOwnerScope(jdbc)),
                registry,
                beans.getBean(PersonDataRequestRepository.class),
                new PersonDataErasureHold(
                        new IdentityRestrictionService(
                                jdbc,
                                journal,
                                beans.getBean(ErasedAddressHashes.class),
                                beans.getBeanProvider(PersonAddresses.class).stream()
                                        .toList()),
                        beans.getBean(PersonRemovals.class),
                        beans.getBean(PersonDataCopyFence.class),
                        beans.getBean(AdministratorWorkspaceHold.class)),
                beans.getBean(AccountDeletion.class),
                beans.getBean(PlatformTransactionManager.class),
                mapper,
                jdbc,
                beans.getBean(MeterRegistry.class),
                journal,
                shipping,
                replyDeletions,
                mock(TextErasure.class));
        var initialized = beans.getAutowireCapableBeanFactory()
                .initializeBean(unadvised, "recoveryService" + System.identityHashCode(unadvised));
        return PersonDataService.class.cast(initialized);
    }

    /** The reply store: one row for each of Hephaestus's replies that the erasure deletes, added after admission. */
    private static final class FrozenReplies implements PersonDataCatalog.Store {
        private final List<ScopedReply> rows = new CopyOnWriteArrayList<>();
        private final List<PersonDataSelection.RowKey> erased = new CopyOnWriteArrayList<>();

        private record ScopedReply(PersonDataSelection.RowKey row, Predicate<PersonScope> selects) {}

        void add(long workspaceId, String locator) {
            addFor(workspaceId, locator, person -> true);
        }

        /** A reply that only a scope that the predicate accepts selects. */
        void addFor(long workspaceId, String locator, Predicate<PersonScope> selects) {
            rows.add(new ScopedReply(
                    new PersonDataSelection.RowKey(
                            Map.of("workspace_id", Long.toString(workspaceId), "locator", locator)),
                    selects));
        }

        List<PersonDataSelection.RowKey> erased() {
            return List.copyOf(erased);
        }

        @Override
        public String store() {
            return SlackReplyDeletion.STORE;
        }

        @Override
        public PersonDataSelection select(PersonScope person) {
            return new PersonDataSelection(rows.stream()
                    .filter(reply -> reply.selects().test(person))
                    .map(ScopedReply::row)
                    .toList());
        }

        /** None, as in the real store. */
        @Override
        public PersonDataSelection left(PersonScope person) {
            return new PersonDataSelection(List.of());
        }

        @Override
        public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
            return List.of();
        }

        private final AtomicBoolean failNext = new AtomicBoolean();

        /** The next erase throws, so its pass rolls back. */
        void failNextErase() {
            failNext.set(true);
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            if (failNext.getAndSet(false)) throw new IllegalStateException("The reply store failed");
            erased.addAll(selection.rows());
            return selection.rows().size();
        }
    }

    /**
     * A store whose rows a test adds after the admission. A row with a locator is a copy outside Hephaestus. While a test
     * marks a copy unresolved, the store refuses as a copy whose provider write nothing settled does.
     */
    private static final class GrowingStore implements PersonDataCatalog.Store {
        static final String UNRESOLVED_COPY = "Copy 1: unresolved provider write. Check its delivery.";
        static final String UNRESOLVED_REASON = "Copy 1 has an unresolved provider write.";

        private final List<PersonDataSelection.RowKey> rows = new CopyOnWriteArrayList<>();
        private final List<PersonDataSelection.RowKey> erased = new CopyOnWriteArrayList<>();
        private final AtomicBoolean unresolved = new AtomicBoolean();
        private @Nullable String revision;

        void unresolved(boolean unresolved) {
            this.unresolved.set(unresolved);
        }

        void add(String key, @Nullable String locator) {
            rows.add(new PersonDataSelection.RowKey(
                    locator == null ? Map.of("key", key) : Map.of("key", key, "locator", locator)));
        }

        List<PersonDataSelection.RowKey> erased() {
            return List.copyOf(erased);
        }

        @Override
        public String store() {
            return "recovery_growing_store";
        }

        @Override
        public PersonDataSelection select(PersonScope person) {
            return new PersonDataSelection(rows, revision);
        }

        @Override
        public PersonDataSelection left(PersonScope person) {
            return new PersonDataSelection(
                    rows.stream().filter(row -> !erased.contains(row)).toList());
        }

        @Override
        public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
            return List.of();
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            erased.addAll(selection.rows());
            return selection.rows().size();
        }

        @Override
        public void prepareErasure(PersonDataSelection selection, PersonScope frozenScope) {
            if (unresolved.get()) throw new PersonDataCopyUnresolved(UNRESOLVED_REASON, List.of());
        }

        @Override
        public List<ExternalDelivery> externalDeliveries(PersonDataSelection selection) {
            var copies = selection.rows().stream()
                    .map(row -> row.columns().get("locator"))
                    .filter(Objects::nonNull)
                    .map(locator -> new ExternalDelivery(0, locator))
                    .toList();
            if (!unresolved.get()) return copies;
            var listed = new ArrayList<>(copies);
            listed.add(new ExternalDelivery(0, UNRESOLVED_COPY));
            throw new PersonDataCopyUnresolved(UNRESOLVED_REASON, listed);
        }
    }

    /** An erasure that the restored database holds stopped, of a person whose linked identity it holds. */
    private record StoppedErasure(UUID request, long administrator, long person, long provider, String subject) {}

    private PersonDataService growingService(GrowingStore store) {
        return advisedService(TestDataOwner.registry(store), (kind, refs) -> {});
    }

    private StoppedErasure stoppedErasure(PersonDataService stopping, String state, @Nullable String failureCode) {
        var administrator = new Account("Recovery administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long person = account("Person whose erasure is " + state + " with " + failureCode);
        long provider = githubProvider();
        String subject = Long.toString(8_000_000 + person % 1_000_000);
        fixtureRows.update(
                "INSERT INTO identity(account_id,server_id,provider_user_key,provider_team_id,linked_at,linked_via)"
                        + " VALUES (?,?,?,'',now(),'MANUAL')",
                person,
                provider,
                subject);
        UUID request =
                stopping.preview(administratorId, person, List.of()).request().getId();
        stopping.requestErasure(request, administratorId, false, false);
        fixtureRows.update(
                "UPDATE person_data_request SET state = ?, failure_code = ? WHERE id = ?", state, failureCode, request);
        return new StoppedErasure(request, administratorId, person, provider, subject);
    }

    private Path noFacts() throws Exception {
        return restoreManifest(Instant.now().truncatedTo(ChronoUnit.MICROS).toString());
    }

    /** Starts recovery, which must let processing start, and returns its log events. */
    private List<ILoggingEvent> recover(Path manifest, PersonDataService recoveryService) {
        var logger = (Logger) LoggerFactory.getLogger(PersonDataRecovery.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing, recoveryService)) {
            context.refresh();
            assertThat(processing).isTrue();
        } finally {
            logger.detachAppender(appender);
        }
        return List.copyOf(appender.list);
    }

    private static Object waitingForAdministrator(List<ILoggingEvent> events) {
        return events.stream()
                .filter(event -> event.getFormattedMessage().equals("Erasure recovery completed"))
                .flatMap(event -> event.getKeyValuePairs().stream())
                .filter(pair -> pair.key.equals("person_data.recovery.erasures.waiting_for_administrator"))
                .map(pair -> pair.value)
                .findFirst()
                .orElseThrow();
    }

    /** The request's state and code, and whether it still holds the person's identity. */
    private void assertStopped(
            StoppedErasure stopped, String state, @Nullable String failureCode, boolean holdsIdentity) {
        var request = fixtureRows.queryForMap(
                "SELECT state, failure_code FROM person_data_request WHERE id = ?", stopped.request());
        assertThat(request.get("state")).isEqualTo(state);
        assertThat(request.get("failure_code")).isEqualTo(failureCode);
        var holder = fixtureRows.queryForList("""
                SELECT active_request_id FROM identity_restriction
                WHERE server_id = ? AND provider_user_key = ? AND provider_team_id = '' AND kind = 'ERASED'
                """, UUID.class, stopped.provider(), stopped.subject());
        assertThat(holder).hasSize(1);
        if (holdsIdentity) assertThat(holder.getFirst()).isEqualTo(stopped.request());
        else assertThat(holder.getFirst()).isNull();
    }

    /** A version 1 manifest whose facts erase the given people, written as the journal writes their references. */
    private String personFacts(long administratorId, String... refs) {
        return """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"administratorAccountIds":{"ORG_ID":%d},
                 "facts":[%s]}
                """.formatted(
                        administratorId,
                        String.join(
                                ",",
                                Arrays.stream(refs)
                                        .map(person -> "{\"kind\":\"PERSON_ERASED\",\"refs\":" + person + "}")
                                        .toList()));
    }

    private Path restoreManifest(String restorePoint) throws Exception {
        return manifest("""
                {"version":1,"restorePoint":"%s","noLaterFacts":true,"facts":[]}
                """.formatted(restorePoint));
    }

    private void clearRestore() {
        fixtureRows.update("DELETE FROM database_restore WHERE id = 1");
    }

    private Timestamp restoredAt() {
        return Objects.requireNonNull(
                fixtureRows.queryForObject("SELECT restored_at FROM database_restore WHERE id = 1", Timestamp.class));
    }

    private Path manifest(String content) throws Exception {
        return Files.writeString(directory.resolve("recovery.json"), RecoveryTestManifest.owned(mapper, content));
    }

    private void assertBlocked(Path manifest) {
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            assertThatThrownBy(context::refresh)
                    .hasStackTraceContaining("Erasure recovery is incomplete")
                    .satisfies(failure -> {
                        var trace = new StringWriter();
                        failure.printStackTrace(new PrintWriter(trace));
                        assertThat(trace.toString()).doesNotContain("private-display-name-canary");
                    });
            assertThat(processing).isFalse();
        }
    }

    private GenericApplicationContext context(Path manifest, AtomicBoolean processing) {
        return context(manifest, processing, service);
    }

    private GenericApplicationContext context(
            Path manifest, AtomicBoolean processing, PersonDataService recoveryService) {
        return context(manifest, processing, recoveryService, "false");
    }

    private GenericApplicationContext context(
            Path manifest, AtomicBoolean processing, PersonDataService recoveryService, String backgroundWork) {
        var context = new GenericApplicationContext();
        var environment = new MockEnvironment()
                .withProperty(RuntimeRole.SERVER_PROPERTY, "true")
                .withProperty(ConditionalOnBackgroundWork.PROPERTY, backgroundWork);
        context.registerBean(
                PersonDataRecovery.class,
                () -> new PersonDataRecovery(
                        recoveryService,
                        resolver,
                        mapper,
                        environment,
                        new RecoverySteps(
                                beans.getBean(RestoredDisconnects.class),
                                beans.getBean(RestoredWorkspacePurges.class),
                                beans.getBean(RestoredCollectionErasures.class),
                                new RestoredOwnerContent(jdbc, beans.getBean(TransactionTemplate.class), List.of()),
                                beans.getBean(RestoredSessionDeletions.class),
                                beans.getBean(RestoredSlackChannelErasures.class),
                                beans.getBean(RestoredSlackMessageChanges.class),
                                beans.getBean(RestoredAccounts.class),
                                beans.getBean(RestoredNotificationPreferences.class),
                                new RecoveryPeople(
                                        resolver, beans.getBean(Removals.class), beans.getBean(RestoredPeople.class))),
                        new RecoveryWorkspaceSteps(
                                beans.getBean(RestoredWorkspacePurges.class),
                                beans.getBean(RestoredSlackParticipants.class),
                                beans.getBean(RestoredRepositoryRemovals.class),
                                beans.getBean(RestoredMemberships.class),
                                beans.getBean(RestoredNamespaceErasures.class)),
                        new RecoveryResearchSteps(
                                beans.getBean(RestoredResearch.class), beans.getBean(MeterRegistry.class)),
                        new RecoveryJournal(
                                jdbc,
                                new TransactionTemplate(beans.getBean(PlatformTransactionManager.class)),
                                beans.getBean(PrivacyJournalShipping.class),
                                mapper,
                                beans.getBean(OrganizationJobs.class),
                                beans.getBean(OrganizationErasure.class)),
                        new RestoredPersonErasures(
                                recoveryService,
                                jdbc,
                                beans.getBean(AccountDeletion.class),
                                new TransactionTemplate(beans.getBean(PlatformTransactionManager.class)),
                                beans.getBean(RestoredPeople.class)) {
                            // The shared test database holds other tests' unfinished requests; a restore would not.
                            @Override
                            List<UUID> unfinished(Instant restorePoint) {
                                return super.unfinished(restorePoint).stream()
                                        .filter(resumable::contains)
                                        .toList();
                            }
                        },
                        beans.getBeanProvider(RestrictedRowRepair.class)
                                .orderedStream()
                                .toList(),
                        new PersonDataRecoveryProperties(manifest.toString())));
        context.registerBean("processing", SmartLifecycle.class, () -> new SmartLifecycle() {
            @Override
            public void start() {
                context.getBeansOfType(Runnable.class).values().forEach(Runnable::run);
                processing.set(true);
            }

            @Override
            public void stop() {
                processing.set(false);
            }

            @Override
            public boolean isRunning() {
                return processing.get();
            }

            @Override
            public int getPhase() {
                return 0;
            }
        });
        return context;
    }
}
