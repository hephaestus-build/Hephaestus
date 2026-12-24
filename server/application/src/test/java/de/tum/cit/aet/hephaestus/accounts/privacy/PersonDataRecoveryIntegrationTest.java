package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.AdministratorWorkspaceHold;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonEvidenceErasure;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceIdentityContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredAccounts;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredCollectionErasures;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredConversationDeletions;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredDisconnects;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredMemberships;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredMessageDeletions;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredNamespaceErasures;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredPeople;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredPersonalContextGrants;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredRepositoryRemovals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredResearch;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredSlackChannelErasures;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredSlackMessageChanges;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredSlackParticipants;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredTeamProjects;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredTeamWork;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredWorkspacePurges;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestrictedRowRepair;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineSources;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnBackgroundWork;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.RecordingPrivacyJournal;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabMergeRequestReadiness;
import de.tum.cit.aet.hephaestus.work.submission.TeamProjectWorkEndService;
import de.tum.cit.aet.hephaestus.work.submission.TeamWorkRetentionService;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneOffset;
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
    private ApplicationContext beans;

    /** The unfinished requests that a test's restored database holds. */
    private final Set<UUID> resumable = new HashSet<>();

    @Test
    void shouldKeepProcessingStoppedWhenTheRecoveryManifestIsMissing() {
        assertBlocked(directory.resolve("missing.json"));
    }

    @Test
    void shouldKeepProcessingStoppedWhenAnEmptyManifestDoesNotDeclareNoLaterFacts() throws Exception {
        assertBlocked(manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[]}
                """));
    }

    @Test
    void shouldRefuseAVersionSixManifestWithoutItsFacts(CapturedOutput output) throws Exception {
        assertBlocked(manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":true}
                """));
        assertThat(output).contains("MANIFEST_INVALID");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "\"2026-01-01T00:00:00.1234567Z\"",
                "1767225600.0000001",
                "1767225600",
                "\"1767225600\"",
                "\"1767225600.1234560001\""
            })
    void shouldRefuseARestorePointThatIsANumberOrFinerThanAMicrosecond(String point, CapturedOutput output)
            throws Exception {
        Path manifest = manifest("""
                {"version":6,"restorePoint":%s,"noLaterFacts":true,"facts":[]}
                """.formatted(point));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            assertThatThrownBy(context::refresh)
                    .hasStackTraceContaining("Give restorePoint as an ISO 8601 time, to the microsecond at most.");
            assertThat(processing).isFalse();
        }
        assertThat(output).contains("RESTORE_POINT_FORMAT");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4, 5})
    void shouldRefuseAnEarlierManifestBeforeAnyStep(int version, CapturedOutput output) throws Exception {
        // An earlier manifest lists erasures by kind. It cannot name every journal kind, so no list of it replays.
        assertBlocked(manifest("""
                {"version":%d,"workspacePurges":[],"disconnects":[],"restorePoint":"2026-01-01T00:00:00Z",
                 "noLaterErasures":true,"people":[]}
                """.formatted(version)));
        assertThat(output).contains("MANIFEST_VERSION").doesNotContain("MANIFEST_INVALID");
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", ""})
    void shouldRefuseToRecoverBesideBackgroundWork(String backgroundWork, CapturedOutput output) throws Exception {
        Path manifest = manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":true,"facts":[]}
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
                "{\"version\":6,\"restorePoint\":\"2026-01-01T00:00:00Z\",\"noLaterFacts\":true,\"facts\":[]}");
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }
    }

    /** #4968 U5: the recovery tells each client that the data it cached may be from before the restore. */
    @Test
    void shouldRecordTheRestoreWhenRecoveryCompletes() throws Exception {
        clearRestore();
        Instant before = Instant.now().minusSeconds(1);

        recover(restoreManifest("2026-01-01T00:00:00Z"), service);

        var row = jdbc.queryForMap("SELECT restored_at, restore_point FROM instance_settings WHERE id = 1");
        assertThat(((Timestamp) Objects.requireNonNull(row.get("restored_at"))).toInstant())
                .isAfter(before);
        assertThat(((Timestamp) Objects.requireNonNull(row.get("restore_point"))).toInstant())
                .isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
    }

    @Test
    void shouldAcceptTrailingZerosThatNameTheSameMicrosecond() throws Exception {
        clearRestore();

        recover(restoreManifest("2026-01-01T00:00:00.1234560Z"), service);

        var point = jdbc.queryForObject("SELECT restore_point FROM instance_settings WHERE id = 1", Timestamp.class);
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
        assertThat(Objects.requireNonNull(jdbc.queryForObject(
                                "SELECT restore_point FROM instance_settings WHERE id = 1", Timestamp.class))
                        .toInstant())
                .isEqualTo(Instant.parse("2026-01-02T00:00:00Z"));
    }

    @Test
    void shouldRecordNoRestoreWhenRecoveryFails() throws Exception {
        clearRestore();

        assertBlocked(manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[]}
                """));

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM instance_settings WHERE id = 1 AND restored_at IS NOT NULL", Long.class))
                .isZero();
    }

    @Test
    void shouldSweepTheScmDataASyncStoredAgainForAnErasedPersonBeforeProcessingStarts() throws Exception {
        long provider =
                Objects.requireNonNull(IdentityProviderFixtures.gitHub(beans.getBean(IdentityProviderRepository.class))
                        .getId());
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        long userId = Objects.requireNonNull(
                jdbc.queryForObject("""
                INSERT INTO "user"(native_id,provider_id,login,name,email,avatar_url,html_url,type)
                VALUES (?,?,?,'Restored Person','restored@example.com','https://avatars.example.com/r','','USER')
                RETURNING id
                """, Long.class, nativeId, provider, "restored-" + nativeId));
        // The restore holds the profile that a sync stored again after the person's erasure.
        databaseTestUtils.erase(provider, Long.toString(nativeId), null);
        Path manifest = manifest(
                "{\"version\":6,\"restorePoint\":\"2026-01-01T00:00:00Z\",\"noLaterFacts\":true,\"facts\":[]}");
        var processing = new AtomicBoolean();
        var tombstonedAtStart = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.registerBean(
                    "observeRestoredProfile",
                    Runnable.class,
                    () -> () -> tombstonedAtStart.set(Boolean.TRUE.equals(jdbc.queryForObject(
                            "SELECT login='erased:'||id::text AND name IS NULL AND email IS NULL"
                                    + " FROM \"user\" WHERE id=?",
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
                jdbc.queryForObject("""
                INSERT INTO "user"(native_id,provider_id,login,name,email,avatar_url,html_url,type)
                VALUES (?,?,?,'Restored Person','restored@example.com','https://avatars.example.com/r','','USER')
                RETURNING id
                """, Long.class, nativeId, provider, "restored-" + nativeId));
        databaseTestUtils.erase(provider, Long.toString(nativeId), null);
        Path manifest = manifest(
                "{\"version\":6,\"restorePoint\":\"2026-01-01T00:00:00Z\",\"noLaterFacts\":true,\"facts\":[]}");
        var processing = new AtomicBoolean();
        try (var _ = new RefusingTrigger("\"user\"", "UPDATE", "id", userId);
                var context = context(manifest, processing)) {
            assertThatThrownBy(context::refresh).hasStackTraceContaining("ERASURE_INCOMPLETE");
            assertThat(processing)
                    .as("access stays closed while a restored row is unrepaired")
                    .isFalse();
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                """
                false,[{"kind":"TEAM_VERSION_WITHDRAWN",
                 "refs":{"workspaceId":0,"versionId":"7c1e2f4a-9b3d-4e6f-8a10-5c2d7e9f1b34"}}]""",
                """
                false,[{"kind":"TEAM_VERSION_WITHDRAWN","refs":{"workspaceId":3}}]""",
                """
                false,[{"kind":"MEMBERSHIP_ENDED","refs":{"workspaceId":0,"accountId":57}}]""",
                """
                false,[{"kind":"MEMBERSHIP_ENDED","refs":{"workspaceId":3,"accountId":0}}]""",
                """
                false,[{"kind":"MEMBERSHIP_ENDED","refs":{"workspaceId":3,"accountId":57.9}}]""",
                """
                false,[{"kind":"MEMBERSHIP_ENDED","refs":{"workspaceId":3,"accountId":"57.9"}}]""",
                """
                false,[{"kind":"TEAM_VERSION_WITHDRAWN",
                 "refs":{"workspaceId":3.9,"versionId":"7c1e2f4a-9b3d-4e6f-8a10-5c2d7e9f1b34"}}]""",
                """
                true,[{"kind":"MEMBERSHIP_ENDED","refs":{"workspaceId":3,"accountId":57}}]""",
                """
                false,[{"kind":"TEAM_REMOVED","refs":{"workspaceId":3}}]""",
                """
                false,[{"kind":"TEAM_REMOVED","refs":{"workspaceId":0,"teamId":"2f0b9c41-6d2a-4b7e-9f35-1a8c4d6e0b92"}}]""",
                """
                false,[{"kind":"TEAM_MEMBER_REMOVED",
                 "refs":{"workspaceId":3,"teamId":"2f0b9c41-6d2a-4b7e-9f35-1a8c4d6e0b92","accountId":0}}]""",
                """
                false,[{"kind":"TEAM_MEMBER_REMOVED","refs":{"workspaceId":3,"accountId":57}}]""",
                """
                true,[{"kind":"TEAM_REMOVED","refs":{"workspaceId":3,"teamId":"2f0b9c41-6d2a-4b7e-9f35-1a8c4d6e0b92"}}]""",
                """
                false,[{"kind":"TEAM_REMOVED",
                 "refs":{"workspaceId":3,"teamId":"2f0b9c41-6d2a-4b7e-9f35-1a8c4d6e0b92","name":"Private team"}}]""",
                """
                false,[{"kind":"NO_SUCH_KIND","refs":{"workspaceId":3}}]""",
                """
                false,[{"kind":"TEAM_WORK_END_CHANGED","refs":{"workspaceId":3,"endScope":"WORKSPACE","cleared":true}}]""",
                """
                false,[{"kind":"TEAM_WORK_END_CHANGED","recordedAt":"2026-01-01T00:00:01Z",
                 "refs":{"workspaceId":3,"endScope":"WORKSPACE","cleared":false}}]""",
                """
                false,[{"kind":"TEAM_WORK_END_CHANGED","recordedAt":"2026-01-01T00:00:01Z",
                 "refs":{"workspaceId":3,"endScope":"WORKSPACE","cleared":false,"endsOnDay":"2027-02-28","keepUntilDay":21062}}]""",
                """
                false,[{"kind":"TEAM_WORK_END_CHANGED","recordedAt":"2026-01-01T00:00:01Z",
                 "refs":{"workspaceId":3,"cleared":true}}]""",
                """
                false,[{"kind":"TEAM_REMOVED","refs":{"workspaceId":3,"teamId":"2f0b9c41-6d2a-4b7e-9f35-1a8c4d6e0b92"},
                 "recordedAt":"2999-01-01T00:00:00Z"}]"""
            })
    void shouldKeepProcessingStoppedForAFactItCannotApply(String noLaterFactsAndFacts, CapturedOutput output)
            throws Exception {
        String[] parts = noLaterFactsAndFacts.split(",", 2);
        assertBlocked(manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":%s,"facts":%s}
                """.formatted(parts[0], parts[1])));
        assertThat(output).contains("MANIFEST_INVALID");
    }

    /** A kind with no writer has no step, and a fact of it stops recovery before any step runs. */
    @ParameterizedTest
    @ValueSource(strings = {"SCOPE_ERASED", "GROWTH_DELETED"})
    void shouldStopBeforeAnyStepWhenAReplayedFactHasNoStep(String kind, CapturedOutput output) throws Exception {
        Workspace purged = workspace("recovery-step-missing");
        String refs = kind.equals("SCOPE_ERASED")
                ? "{\"workspaceId\":%d,\"scopeId\":7}".formatted(purged.getId())
                : "{\"growthPointId\":7}";
        assertBlocked(manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"WORKSPACE_PURGED","refs":{"workspaceId":%d}},
                 {"kind":"%s","refs":%s}]}
                """.formatted(purged.getId(), kind, refs)));
        assertThat(output).contains("JOURNAL_STEP_MISSING");
        assertThat(beans.getBean(WorkspaceRepository.class).findById(Objects.requireNonNull(purged.getId())))
                .as("no step ran before the missing one was found")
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
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"ACCOUNT_SUSPENDED","refs":{"accountId":%1$d}},
                 {"kind":"SESSION_REVOKED","refs":{"accountId":%1$d,"through":"2026-01-02T00:00:00Z","target":"ACCOUNT"}}]}
                """.formatted(blocked));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }

        assertThat(accounts.findById(blocked).orElseThrow().getStatus()).isEqualTo(Account.Status.BLOCKED);
        assertThat(jdbc.queryForObject(
                        "SELECT revoked_at IS NOT NULL FROM issued_jwt WHERE jti = ?", Boolean.class, token))
                .isTrue();
    }

    /**
     * A runtime role that cannot move an ID sequence stops the recovery before its first fact. The monitor sequence
     * stands for every sequence that a fact can name: the application role keeps its use of the sequence meanwhile.
     */
    @Test
    void shouldReplayNothingWhenTheRuntimeRoleCannotMoveAnIdSequence(CapturedOutput output) throws Exception {
        long blocked = account("Blocked after the recovery point, before a sequence that cannot move");
        Path manifest = manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"ACCOUNT_SUSPENDED","refs":{"accountId":%d}}]}
                """.formatted(blocked));
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.execute("REVOKE UPDATE ON SEQUENCE public.repository_to_monitor_id_seq FROM "
                + PostgreSQLTestContainer.APP_USER);
        try {
            assertBlocked(manifest);
        } finally {
            owner.execute("GRANT UPDATE ON SEQUENCE public.repository_to_monitor_id_seq TO "
                    + PostgreSQLTestContainer.APP_USER);
        }

        assertThat(output).contains("ID_SEQUENCES").doesNotContain("ERASURE_INCOMPLETE");
        assertThat(accounts.findById(blocked).orElseThrow().getStatus()).isEqualTo(Account.Status.ACTIVE);
    }

    /** #4968 B1: a self-deletion after the recovery point is erased before the first read, with no administrator. */
    @Test
    void shouldEraseAnAccountAgainWithoutAnAdministrator() throws Exception {
        long person = account("Deleted their own account after the recovery point");
        Path manifest = manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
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
    void shouldReplaceARestoredGitLabReviewIdWhenItReplaysTheAuthorErasure() throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        String origin = "https://gitlab.restored-review.example.test";
        var provider = beans.getBean(IdentityProviderRepository.class)
                .saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, origin));
        long providerId = Objects.requireNonNull(provider.getId());
        var author = beans.getBean(UserRepository.class)
                .saveAndFlush(TestUserFactory.createUser(4242L, "restored-reviewer", provider));
        long pullId = 996960L;
        long reviewId = 996961L;
        long nativeId = GitLabMergeRequestReadiness.generateApprovalNativeId(777L, author.getNativeId());
        var rows = new SchemaRowSeeder(jdbc);
        rows.insert(
                "issue",
                Map.of("id", pullId, "issue_type", "PULL_REQUEST", "native_id", 777L, "provider_id", providerId));
        rows.insert(
                "pull_request_review",
                Map.of(
                        "id",
                        reviewId,
                        "pull_request_id",
                        pullId,
                        "provider_id",
                        providerId,
                        "author_id",
                        Objects.requireNonNull(author.getId()),
                        "native_id",
                        nativeId,
                        "state",
                        "APPROVED",
                        "body",
                        "Restored review words"));
        Path manifest = factsManifest(administratorId, """
                {"kind":"PERSON_ERASED","refs":{"identities":[{"providerType":"GITLAB",
                 "serverUrl":"%s","subject":"4242"}],"externalCopiesRemoved":false}}
                """.formatted(origin));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }

        assertThat(jdbc.queryForObject("""
                SELECT native_id FROM pull_request_review WHERE id=? AND author_id IS NULL AND body IS NULL
                """, Long.class, reviewId)).isEqualTo(-reviewId);
    }

    /** #4968 B1: a delivered copy waits for an administrator, as a live erasure does, and startup goes on. */
    @Test
    void shouldStartWhileAnErasureWaitsForAnAdministratorToRemoveADeliveredCopy() throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long person = account("Person with a delivered copy");
        UUID waiting =
                service.preview(administratorId, person, List.of()).request().getId();
        jdbc.update(
                "UPDATE person_data_request SET state = 'FAILED', failure_code = 'EXTERNAL_COPIES_REQUIRE_REMOVAL'"
                        + " WHERE id = ?",
                waiting);
        Path manifest = manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[],"externalCopiesRemoved":false}}]}
                """.formatted(person));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }

        assertThat(service.get(waiting).request().getFailureCode()).isEqualTo("EXTERNAL_COPIES_REQUIRE_REMOVAL");
    }

    /** #4968 B1: an account or a provider that the restore lacks has no data under it, so recovery goes on. */
    @Test
    void shouldStartWhenTheRestoreLacksTheAccountOrTheProviderOfAnErasure() throws Exception {
        Path manifest = manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"ACCOUNT_ERASED","refs":{"accountId":%d}},
                 {"kind":"PERSON_ERASED","refs":{"identities":[{"providerType":"GITLAB",
                  "serverUrl":"https://gitlab.added-after-the-restore.example.test","subject":"4242"},
                  {"providerType":"FIGMA","serverUrl":"https://figma.example.test","subject":"opaque-42"}],
                  "externalCopiesRemoved":false}}]}
                """.formatted(absentAccount()));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }
    }

    /**
     * A fact that names a team's later address still finds the person at the address that the restore has. An account that
     * someone signed in to there is another person's decision, so it stays.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldEraseThePersonAtTheAddressThatTheRestoreHasWhenTheFactNamesALaterOne(boolean signedIn) throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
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
        link.setProviderId(former);
        link.setProviderUserKey(subject);
        link.setProviderTeamId("team-moved");
        beans.getBean(IdentityRepository.class).saveAndFlush(link);
        // The same address in a second spelling is a second row, which has no link.
        beans.getBean(IdentityProviderRepository.class)
                .saveAndFlush(new IdentityProvider(IdentityProviderType.OUTLINE, "https://former-" + host + "/"));

        Path manifest = factsManifest(administratorId, """
                {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[{"providerType":"OUTLINE",
                 "serverUrl":"https://present-%s","subject":"%s","teamId":"team-moved"}],
                 "externalCopiesRemoved":false}}""".formatted(absentAccount(), host, subject));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }

        assertThat(accounts.findById(person).orElseThrow().getStatus())
                .isEqualTo(signedIn ? Account.Status.ACTIVE : Account.Status.DELETED);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM identity_restriction WHERE provider_id = ? AND provider_user_key = ?"
                                + " AND provider_team_id = 'team-moved' AND kind = 'ERASED' AND active_request_id IS NULL",
                        Long.class,
                        former,
                        subject))
                .isEqualTo(signedIn ? 0L : 1L);
    }

    /** The erasure of the account covers its link at the earlier address, so no administrator has to authorize that one. */
    @Test
    void shouldNeedNoAdministratorWhenTheAccountOfTheFactLinksTheEarlierAddress() throws Exception {
        String host = UUID.randomUUID() + ".example.test";
        long person = Objects.requireNonNull(accounts.saveAndFlush(Account.unclaimed("Listed at the former address"))
                .getId());
        String subject = UUID.randomUUID().toString();
        var link = new Identity();
        link.setAccount(accounts.findById(person).orElseThrow());
        link.setProviderId(Objects.requireNonNull(beans.getBean(IdentityProviderRepository.class)
                .saveAndFlush(new IdentityProvider(IdentityProviderType.OUTLINE, "https://former-" + host))
                .getId()));
        link.setProviderUserKey(subject);
        link.setProviderTeamId("team-moved");
        beans.getBean(IdentityRepository.class).saveAndFlush(link);

        Path manifest = factsManifest(-1, """
                {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[{"providerType":"OUTLINE",
                 "serverUrl":"https://present-%s","subject":"%s","teamId":"team-moved"}],
                 "externalCopiesRemoved":false}}""".formatted(person, host, subject));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }

        assertThat(accounts.findById(person).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETED);
    }

    /** Nothing of the person is there, so no administrator has to authorize anything, and a later sync stores nothing. */
    @Test
    void shouldOnlyRestrictThePersonAtAnAddressThatHasNothingOfThem() throws Exception {
        String host = UUID.randomUUID() + ".example.test";
        long former = Objects.requireNonNull(beans.getBean(IdentityProviderRepository.class)
                .saveAndFlush(new IdentityProvider(IdentityProviderType.OUTLINE, "https://former-" + host))
                .getId());
        String subject = UUID.randomUUID().toString();

        Path manifest = factsManifest(-1, """
                {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[{"providerType":"OUTLINE",
                 "serverUrl":"https://present-%s","subject":"%s","teamId":"team-moved"}],
                 "externalCopiesRemoved":false}}""".formatted(absentAccount(), host, subject));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }

        assertThat(jdbc.queryForList(
                        "SELECT provider_team_id FROM identity_restriction WHERE provider_id = ? AND provider_user_key = ?"
                                + " AND kind = 'ERASED' AND active_request_id IS NULL",
                        String.class,
                        former,
                        subject))
                .containsExactly("team-moved");
    }

    /**
     * The admission hold restricts a person's processing, not every read of their data. So an erasure that the restored
     * database left unfinished finishes before the first read, also when no replayed fact names the person.
     */
    @ParameterizedTest
    @CsvSource({"FAILED,STORE_ERASURE_FAILED", "FAILED,OPEN_WRITES_NOT_ENDED", "ERASING,STORE_ERASURE_FAILED"})
    void shouldFinishAnUnfinishedRestoredErasureBeforeTheFirstRead(String state, String failureCode) throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long personId = account("Erasure unfinished in the restored database");
        var request = service.preview(administratorId, personId, List.of()).request();
        service.requestErasure(request.getId(), administratorId, false, false);
        jdbc.update(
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
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[
                  {"providerType":"GITHUB","serverUrl":"https://github.com","subject":"%d"}],
                  "externalCopiesRemoved":false}}]}
                """.formatted(accountId, 4_000_000 + accountId % 1_000_000)));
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
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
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
                .extracting(PersonDataContributor.ExternalDelivery::locator)
                .containsExactly("https://chat.example.test/copy/1");

        recover(noFacts(), growing);
        assertThat(store.erased()).isEmpty();
        assertStopped(stopped, "FAILED", RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR, true);
    }

    /**
     * A replayed resolution covers a copy that recovery's rebuild found, also in an erasure that waited for an
     * administrator before the restore. Without a resolution, the erasure waits for one.
     */
    @ParameterizedTest
    @CsvSource({
        "STORE_ERASURE_FAILED,true",
        "STORE_ERASURE_FAILED,false",
        RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR + ",true"
    })
    void shouldApplyAReplayedResolutionToACopyThatTheRebuildFound(String failureCode, boolean resolved)
            throws Exception {
        var store = new GrowingStore();
        var growing = growingService(store);
        store.add("before admission", null);
        var stopped = stoppedErasure(growing, "FAILED", failureCode);
        store.add("delivered after admission", "https://chat.example.test/copy/2");

        var events = recover(manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"administratorAccountId":%d,
                 "facts":[{"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[],"externalCopiesRemoved":%b}}]}
                """.formatted(stopped.administrator(), stopped.person(), resolved)), growing);

        if (resolved) {
            // A completed request keeps no selection; the erased copy shows that the rebuilt selection listed it.
            assertThat(store.erased())
                    .extracting(row -> row.columns().get("key"))
                    .containsExactlyInAnyOrder("before admission", "delivered after admission");
            assertStopped(stopped, "COMPLETE", null, false);
            assertThat(waitingForAdministrator(events)).isEqualTo(0);
        } else {
            assertThat(jdbc.queryForObject(
                            "SELECT selections_json FROM person_data_request WHERE id = ?",
                            String.class,
                            stopped.request()))
                    .as("the request lists the copy that the rebuild found")
                    .contains("https://chat.example.test/copy/2");
            assertThat(store.erased()).isEmpty();
            assertStopped(stopped, "FAILED", RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR, true);
            assertThat(waitingForAdministrator(events)).isEqualTo(1);
        }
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
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long person = account("Person with an unresolved copy");
        long provider = githubProvider();
        String subject = Long.toString(7_000_000 + person % 1_000_000);
        jdbc.update(
                "INSERT INTO identity(account_id,provider_id,provider_user_key,provider_team_id,linked_at,linked_via)"
                        + " VALUES (?,?,?,'',now(),'MANUAL')",
                person,
                provider,
                subject);

        var events = recover(
                manifest(personFacts(
                        administratorId,
                        "{\"accountId\":%d,\"identities\":[],\"externalCopiesRemoved\":false}".formatted(person))),
                growing);

        UUID request = jdbc.queryForObject(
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
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long provider = githubProvider();
        String subject = Long.toString(5_000_000 + administratorId % 1_000_000);

        var events = recover(factsManifest(administratorId, """
                        {"kind":"PERSON_ERASED","refs":{"identities":[
                         {"providerType":"GITHUB","serverUrl":"https://github.com","subject":"%s"}],
                         "externalCopiesRemoved":false}}""".formatted(subject)), growing);

        UUID request = jdbc.queryForObject(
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
     * One that did so before the recovery point finishes on its frozen selection. One that stopped for an
     * administrator stays as it is.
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
        if (selectedAgain) ErasureFixtures.pastTheOpenWrites(jdbc, stopped.request());
        store.add("after admission", null);

        recover(noFacts(), growing);

        if (erasing) {
            assertThat(store.erased())
                    .extracting(row -> row.columns().get("key"))
                    .containsExactlyElementsOf(
                            selectedAgain
                                    ? List.of("before admission")
                                    : List.of("before admission", "after admission"));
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
        var service = advisedService(
                new PersonDataRegistry(List.of(new ReplyStores(List.of(store, replies)))),
                List.of(),
                (kind, refs) -> {});
        store.add("before admission", null);
        var stopped = stoppedErasure(service, "FAILED", "STORE_ERASURE_FAILED");
        replies.add(workspace, locator);
        String resolution = """
                {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[],"externalCopiesRemoved":true}}""".formatted(stopped.person());
        // As the live gate writes it: the account, the identities of the request's scope and the reply's digest.
        String settled =
                """
                {"kind":"SLACK_REPLIES_SETTLED","refs":{"accountId":%d,"identities":[
                 {"providerType":"GITHUB","serverUrl":"https://github.com","subject":"%s"}],"replyDigests":["%s"]}}""".formatted(stopped.person(), stopped.subject(), PersonDataReplyDeletions.digest(workspace, locator));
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
                        {"version":6,"restorePoint":"%s","noLaterFacts":false,"administratorAccountId":%d,
                         "facts":[%s]}
                        """.formatted(Instant.now().truncatedTo(ChronoUnit.MICROS), stopped.administrator(), settled));
        };

        var events = recover(manifest, service);

        var recorded = jdbc.queryForList(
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
        var service = advisedService(
                new PersonDataRegistry(List.of(new ReplyStores(List.of(new GrowingStore(), replies)))),
                List.of(),
                (kind, refs) -> {});
        var administrator = new Account("Recovery administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long person = account("Person whose erasure started after the recovery point");
        replies.add(workspace, locator);

        var events = recover(factsManifest(administratorId, """
                        {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[],"externalCopiesRemoved":true}}""".formatted(person)), service);

        UUID request = jdbc.queryForObject(
                "SELECT id FROM person_data_request WHERE (scope_json::jsonb)->>'accountId' = ?",
                UUID.class,
                Long.toString(person));
        var waiting = service.get(Objects.requireNonNull(request)).request();
        assertThat(waiting.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(waiting.getFailureCode()).isEqualTo(RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR);
        assertThat(replies.erased()).isEmpty();
        assertThat(jdbc.queryForList(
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
        var service = advisedService(
                new PersonDataRegistry(List.of(new ReplyStores(List.of(new GrowingStore(), replies)))),
                List.of(),
                (kind, refs) -> {});
        var administrator = new Account("Recovery administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        githubProvider();
        String subject = Long.toString(6_000_000 + administratorId % 1_000_000);
        replies.add(workspace, locator);
        String identities = """
                [{"providerType":"GITHUB","serverUrl":"https://github.com","subject":"%s"},
                 {"providerType":"GITLAB","serverUrl":"https://gitlab.added-after-the-restore.example.test",
                  "subject":"4242"}]""".formatted(subject);
        String person = """
                {"kind":"PERSON_ERASED","refs":{"identities":%s,"externalCopiesRemoved":true}}""".formatted(identities);
        String settled = """
                {"kind":"SLACK_REPLIES_SETTLED","refs":{"identities":%s,"replyDigests":["%s"]}}""".formatted(identities, PersonDataReplyDeletions.digest(workspace, locator));

        var events = recover(
                settledFact ? factsManifest(administratorId, person, settled) : factsManifest(administratorId, person),
                service);

        var requests = jdbc.queryForList(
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
        var service = advisedService(
                new PersonDataRegistry(List.of(new ReplyStores(List.of(new GrowingStore(), replies)))),
                List.of(),
                (kind, refs) -> {});
        var administrator = new Account("Recovery administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long provider = githubProvider();
        String first = Long.toString(7_000_000 + administratorId % 1_000_000);
        String added = Long.toString(8_000_000 + administratorId % 1_000_000);
        replies.add(workspace, locator);
        String identity = """
                {"providerType":"GITHUB","serverUrl":"https://github.com","subject":"%s"}""";
        Instant now = Instant.now();
        String fact = """
                {"kind":"PERSON_ERASED","refs":{"identities":[%s],"externalCopiesRemoved":true},"recordedAt":"%s"}""";
        String once = fact.formatted(identity.formatted(first), now.minusSeconds(120));
        String again =
                fact.formatted(identity.formatted(first) + "," + identity.formatted(added), now.minusSeconds(60));

        var events = recover(factsManifest(administratorId, once, again), service);

        var requests = jdbc.queryForList(
                "SELECT id, state, failure_code FROM person_data_request WHERE administrator_account_id = ?"
                        + " ORDER BY created_at",
                administratorId);
        assertThat(requests)
                .as("the waiting request, and one request for the added identity")
                .hasSize(2);
        assertThat(requests)
                .extracting(request -> request.get("state"), request -> request.get("failure_code"))
                .containsOnly(tuple("FAILED", RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR));
        var holders = jdbc.queryForList("""
                SELECT provider_user_key, active_request_id FROM identity_restriction
                WHERE provider_id = ? AND provider_user_key IN (?, ?) AND provider_team_id = '' AND kind = 'ERASED'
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
        var service = advisedService(
                new PersonDataRegistry(List.of(new ReplyStores(List.of(new GrowingStore(), replies)))),
                List.of(),
                (kind, refs) -> {});
        var administrator = new Account("Recovery administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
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
                 {"providerType":"GITHUB","serverUrl":"https://github.com","subject":"%s"}],
                 "externalCopiesRemoved":false},"recordedAt":"%s"}""".formatted(person, added, now.minusSeconds(60));

        var events = recover(factsManifest(administratorId, first, settled, again), service);

        // A completed request keeps no scope, so the account's erasure shows as no unfinished request and an erased
        // account reply. This test registers no account store, so the account itself stays DELETING.
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM person_data_request WHERE (scope_json::jsonb)->>'accountId' = ?",
                        Long.class,
                        Long.toString(person)))
                .as("the account's erasure completes with its settled fact")
                .isZero();
        UUID holder = jdbc.queryForObject("""
                SELECT active_request_id FROM identity_restriction
                WHERE provider_id = ? AND provider_user_key = ? AND provider_team_id = '' AND kind = 'ERASED'
                """, UUID.class, provider, added);
        assertThat(holder)
                .as("the added identity stays held by its waiting request")
                .isNotNull();
        var waiting = jdbc.queryForMap("SELECT state, failure_code FROM person_data_request WHERE id = ?", holder);
        assertThat(waiting.get("state")).isEqualTo("FAILED");
        assertThat(waiting.get("failure_code")).isEqualTo(RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR);
        var reply = jdbc.queryForMap(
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
        var service = advisedService(
                new PersonDataRegistry(List.of(new ReplyStores(List.of(new GrowingStore(), replies)))),
                List.of(),
                (kind, refs) -> {});
        var administrator = new Account("Recovery administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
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

        UUID request = jdbc.queryForObject(
                "SELECT id FROM person_data_request WHERE (scope_json::jsonb)->>'accountId' = ?",
                UUID.class,
                Long.toString(person));
        var waiting = service.get(Objects.requireNonNull(request)).request();
        assertThat(waiting.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(waiting.getFailureCode()).isEqualTo(RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR);
        Map<String, Map<String, Object>> rows = new HashMap<>();
        jdbc.queryForList(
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
    @Test
    void shouldRefuseAFactOfAKindThatThisReleaseDoesNotKnowBeforeAnyStep(CapturedOutput output) throws Exception {
        long person = account("Person named next to a fact of an unknown kind");

        assertBlocked(manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"ACCOUNT_ERASED","refs":{"accountId":%d}},
                 {"kind":"A_KIND_FROM_A_NEWER_RELEASE","refs":{"accountId":%d}}]}
                """.formatted(person, person)));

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
                new PersonDataRegistry(List.of(new ReplyStores(List.of(new GrowingStore(), replies)))),
                List.of(),
                beans.getBean(PrivacyJournal.class));
        replies.add(workspace, locator);
        var stopped = stoppedErasure(service, "ERASING", null);
        service.run(stopped.request());
        jdbc.update(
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
                new PersonDataRegistry(List.of(new ReplyStores(List.of(new GrowingStore(), new FrozenReplies())))),
                List.of(),
                beans.getBean(PrivacyJournal.class));
        var stopped = stoppedErasure(service, "ERASING", null);

        service.run(stopped.request());

        assertThat(service.get(stopped.request()).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(settledFacts(stopped.request())).isZero();
    }

    private long settledFacts(UUID request) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM privacy_journal WHERE kind = 'SLACK_REPLIES_SETTLED' AND erasure_request_id = ?",
                Long.class,
                request));
    }

    /** A version 6 manifest with these facts, after a recovery point that every test request postdates. */
    private Path factsManifest(long administratorId, String... facts) throws Exception {
        return manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"administratorAccountId":%d,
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
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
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
                        "display_name='erased'",
                        0) {
                    @Override
                    public long erase(PersonDataSelection selection, PersonScope person) {
                        throw new IllegalStateException("store still unavailable");
                    }
                };
        var failingService = advisedService(
                new PersonDataRegistry(List.of(new RecoveryStores(List.of(failing)))), List.of(), (kind, refs) -> {});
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

        assertThat(jdbc.queryForObject("SELECT state FROM person_data_request WHERE id = ?", String.class, request))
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
        jdbc.update("UPDATE account SET status = 'DELETED', deleted_at = CURRENT_TIMESTAMP WHERE id = ?", person);
        String subject = Long.toString(5_000_000 + person % 1_000_000);
        if (restricted)
            jdbc.update(
                    "INSERT INTO identity_restriction(id, provider_id, provider_user_key, provider_team_id, kind)"
                            + " VALUES (gen_random_uuid(), ?, ?, '', 'ERASED')",
                    provider,
                    subject);
        Path manifest = manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[
                  {"providerType":"GITHUB","serverUrl":"https://github.com","subject":"%s"}],
                  "externalCopiesRemoved":false}}]}
                """.formatted(person, subject));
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
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        Path manifest = manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"administratorAccountId":%d,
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
        var accountStore =
                restartStore(named, "recovery_restart_account", "status='DELETED'", 0, failingStore, failures);
        var laterStore =
                restartStore(named, "recovery_restart_later", "display_name='erased'", 1, failingStore, failures);
        var journal = new RecordingPrivacyJournal();
        var restartService = advisedService(
                new PersonDataRegistry(List.of(new RestartStores(List.of(accountStore, laterStore)))),
                List.of(),
                journal);
        String manifest = """
                {"version":6,"restorePoint":"%s","noLaterFacts":false,"facts":[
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
            int order,
            String failingStore,
            AtomicInteger failures) {
        return new JdbcPersonDataStore(named, mapper, name, "account", "t.id=:account", "id", "id", redaction, order) {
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
     * account's own. A restriction of another kind, or owned by another person's request, leaves it to the administrator.
     */
    @ParameterizedTest
    @ValueSource(strings = {"OWN_REQUEST", "OTHER_REQUEST", "HIDE_PUBLIC"})
    void shouldTakeAnUnlinkedIdentityAsDoneOnlyFromItsRestrictionsRequest(String restriction, CapturedOutput output)
            throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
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
        jdbc.update(
                "INSERT INTO identity_restriction(id, provider_id, provider_user_key, provider_team_id, kind, active_request_id)"
                        + " VALUES (gen_random_uuid(), ?, ?, '', ?, ?)",
                provider,
                subject,
                restriction.equals("HIDE_PUBLIC") ? "HIDE_PUBLIC" : "ERASED",
                switch (restriction) {
                    case "OWN_REQUEST" -> own;
                    case "OTHER_REQUEST" -> foreign;
                    default -> null;
                });
        Path manifest = manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[
                  {"providerType":"GITHUB","serverUrl":"https://github.com","subject":"%s"}],
                  "externalCopiesRemoved":false}}]}
                """.formatted(person, subject));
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
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long provider = githubProvider();
        long unclaimed = Objects.requireNonNull(
                accounts.saveAndFlush(Account.unclaimed("Synced member")).getId());
        String subject = Long.toString(8_000_000 + unclaimed % 1_000_000);
        jdbc.update(
                "INSERT INTO identity(account_id,provider_id,provider_user_key,provider_team_id,linked_at,linked_via)"
                        + " VALUES (?,?,?,'',now(),'ROSTER')",
                unclaimed,
                provider,
                subject);
        UUID begun =
                service.preview(administratorId, unclaimed, List.of()).request().getId();
        service.requestErasure(begun, administratorId, false, false);
        jdbc.update("DELETE FROM identity WHERE account_id = ?", unclaimed);
        Path manifest = manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[
                  {"providerType":"GITHUB","serverUrl":"https://github.com","subject":"%s"}],
                  "externalCopiesRemoved":false}}]}
                """.formatted(account("Person who used another account"), subject));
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
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        String subject = Long.toString(7_000_000 + person % 1_000_000);
        jdbc.update(
                "INSERT INTO identity(account_id,provider_id,provider_user_key,provider_team_id,linked_at,linked_via)"
                        + " VALUES (?,?,?,'',now(),'MANUAL')",
                other,
                provider,
                subject);
        assertBlocked(manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"administratorAccountId":%d,
                 "facts":[{"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[
                  {"providerType":"GITHUB","serverUrl":"https://github.com","subject":"%s"}],
                  "externalCopiesRemoved":false}}]}
                """.formatted(administratorId, person, subject)));
        assertThat(output).contains("IDENTITY_INVALID");
        assertThat(accounts.findById(other).orElseThrow().getStatus()).isEqualTo(Account.Status.ACTIVE);
    }

    private long githubProvider() {
        var inventory = beans.getBean(IdentityProviderRepository.class);
        if (inventory
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .isEmpty())
            inventory.saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com"));
        return Objects.requireNonNull(inventory
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseThrow()
                .getId());
    }

    /** K5: a departure deletes the person's notes in that workspace again and withdraws nothing. */
    @Test
    void shouldWithdrawAgainTheListedTeamWorkAndDeleteTheNotesOfADepartedPerson() throws Exception {
        Workspace teamWorkspace = workspace("recovery-team-work");
        Workspace otherWorkspace = workspace("recovery-other");
        long teamWorkspaceId = Objects.requireNonNull(teamWorkspace.getId());
        long other = Objects.requireNonNull(otherWorkspace.getId());
        long student = account("Student");
        long departed = account("Departed");
        var memberships = beans.getBean(MembershipService.class);
        memberships.createMembership(teamWorkspace, student, WorkspaceRole.MEMBER);
        memberships.createMembership(teamWorkspace, departed, WorkspaceRole.MEMBER);
        memberships.createMembership(otherWorkspace, departed, WorkspaceRole.MEMBER);
        UUID listed = teamVersion(teamWorkspaceId, student);
        UUID kept = teamVersion(teamWorkspaceId, student);
        UUID left = teamVersion(teamWorkspaceId, departed);
        UUID elsewhere = teamVersion(other, departed);
        UUID expired = teamVersion(teamWorkspaceId, student);
        jdbc.update(
                "UPDATE team_item_version SET state = 'EXPIRED', title = NULL WHERE id = ? AND workspace_id = ?",
                expired,
                teamWorkspaceId);
        Path manifest = manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"TEAM_VERSION_WITHDRAWN","refs":{"workspaceId":%1$d,"versionId":"%2$s"}},
                 {"kind":"TEAM_VERSION_WITHDRAWN","refs":{"workspaceId":%1$d,"versionId":"%3$s"}},
                 {"kind":"TEAM_VERSION_WITHDRAWN","refs":{"workspaceId":%4$d,"versionId":"%5$s"}},
                 {"kind":"MEMBERSHIP_ENDED","refs":{"workspaceId":%1$d,"accountId":%6$d}}]}
                """.formatted(teamWorkspaceId, listed, expired, other, kept, departed));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }

        assertThat(versionState(teamWorkspaceId, listed)).isEqualTo("WITHDRAWN");
        assertThat(versionState(teamWorkspaceId, left)).isEqualTo("AVAILABLE");
        assertThat(notes(teamWorkspaceId, left)).isZero();
        // A version that another workspace names, that expired, or that nothing lists keeps its state.
        assertThat(versionState(teamWorkspaceId, kept)).isEqualTo("AVAILABLE");
        assertThat(notes(teamWorkspaceId, kept)).isOne();
        assertThat(versionState(teamWorkspaceId, expired)).isEqualTo("EXPIRED");
        assertThat(versionState(other, elsewhere)).isEqualTo("AVAILABLE");
        assertThat(notes(other, elsewhere)).isOne();
        // The restore brought the departed person's team memberships back: the listed departure ends them again.
        assertThat(members(departed))
                .as("the team of the other workspace, which nobody left")
                .isEqualTo(1);
        assertThat(members(student)).isEqualTo(3);
    }

    /**
     * Workspace end facts replay in the order the journal recorded them, whatever order the manifest lists them in.
     * Every recorded keep-until caps every available version of the workspace, also a keep-until in the future, and the
     * last fact sets the workspace's end. Another workspace keeps its versions. The recorded keep-until counts, not one
     * from today's keep period.
     */
    @Test
    void shouldReplayWorkspaceEndFactsInRecordingOrderAndCapEveryVersionOfTheWorkspace() throws Exception {
        Workspace teamWorkspace = workspace("recovery-work-end");
        long teamWorkspaceId = Objects.requireNonNull(teamWorkspace.getId());
        Workspace otherWorkspace = workspace("recovery-work-end-other");
        long other = Objects.requireNonNull(otherWorkspace.getId());
        long student = account("Student");
        var memberships = beans.getBean(MembershipService.class);
        memberships.createMembership(teamWorkspace, student, WorkspaceRole.MEMBER);
        memberships.createMembership(otherWorkspace, student, WorkspaceRole.MEMBER);
        UUID version = teamVersion(teamWorkspaceId, student);
        UUID secondTeamVersion = teamVersion(teamWorkspaceId, student);
        UUID elsewhere = teamVersion(other, student);
        Instant otherEnd = expiresAt(elsewhere);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

        recoverDefaultProjectEnds(workEndFacts(teamWorkspaceId, now, today));

        Instant earliest = today.plusDays(5).atStartOfDay(ZoneOffset.UTC).toInstant();
        assertThat(defaultProjectEnd(teamWorkspaceId))
                .as("the last fact cleared the end")
                .isNull();
        assertThat(expiresAt(version)).isEqualTo(earliest);
        assertThat(expiresAt(secondTeamVersion))
                .as("the workspace fact caps every team's versions")
                .isEqualTo(earliest);
        assertThat(expiresAt(elsewhere)).isEqualTo(otherEnd);
    }

    /** A later end or a clear never moves a version's end later, and the last fact still sets the workspace's end. */
    @Test
    void shouldNeverMoveAnEndLaterWhenALaterEndOrAClearReplays() throws Exception {
        Workspace teamWorkspace = workspace("recovery-work-end-later");
        long teamWorkspaceId = Objects.requireNonNull(teamWorkspace.getId());
        long student = account("Student");
        beans.getBean(MembershipService.class).createMembership(teamWorkspace, student, WorkspaceRole.MEMBER);
        UUID version = teamVersion(teamWorkspaceId, student);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant early = today.plusDays(5).atStartOfDay(ZoneOffset.UTC).toInstant();

        recoverDefaultProjectEnds("""
                 {"kind":"TEAM_WORK_END_CHANGED","entryId":"%2$s","recordedAt":"%3$s",
                  "refs":{"workspaceId":%1$d,"endScope":"WORKSPACE","cleared":false,"endsOnDay":%4$d,"keepUntilDay":%5$d}},
                 {"kind":"TEAM_WORK_END_CHANGED","entryId":"%6$s","recordedAt":"%7$s",
                  "refs":{"workspaceId":%1$d,"endScope":"WORKSPACE","cleared":true}},
                 {"kind":"TEAM_WORK_END_CHANGED","entryId":"%8$s","recordedAt":"%9$s",
                  "refs":{"workspaceId":%1$d,"endScope":"WORKSPACE","cleared":false,"endsOnDay":%10$d,"keepUntilDay":%11$d}}
                """.formatted(
                        teamWorkspaceId,
                        UUID.randomUUID(),
                        now.minusSeconds(180),
                        today.plusDays(1).toEpochDay(),
                        today.plusDays(5).toEpochDay(),
                        UUID.randomUUID(),
                        now.minusSeconds(120),
                        UUID.randomUUID(),
                        now.minusSeconds(60),
                        today.plusDays(40).toEpochDay(),
                        today.plusDays(60).toEpochDay()));

        assertThat(defaultProjectEnd(teamWorkspaceId))
                .as("the last fact sets the end")
                .isEqualTo(today.plusDays(40));
        assertThat(expiresAt(version)).as("never a later end").isEqualTo(early);
    }

    /** The steps are idempotent: the same facts, replayed again after the journal lost them, leave the same rows. */
    @Test
    void shouldLeaveTheSameRowsWhenTheSameWorkspaceEndFactsReplayTwice() throws Exception {
        Workspace teamWorkspace = workspace("recovery-work-end-twice");
        long teamWorkspaceId = Objects.requireNonNull(teamWorkspace.getId());
        long student = account("Student");
        beans.getBean(MembershipService.class).createMembership(teamWorkspace, student, WorkspaceRole.MEMBER);
        UUID version = teamVersion(teamWorkspaceId, student);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        String facts = workEndFacts(teamWorkspaceId, Instant.now().truncatedTo(ChronoUnit.SECONDS), today);
        long mark = Objects.requireNonNull(
                jdbc.queryForObject("SELECT coalesce(max(id), 0) FROM privacy_journal", Long.class));

        recoverDefaultProjectEnds(facts);
        Instant expiry = today.plusDays(5).atStartOfDay(ZoneOffset.UTC).toInstant();
        assertThat(defaultProjectEnd(teamWorkspaceId))
                .as("the first replay cleared the end")
                .isNull();
        assertThat(expiresAt(version)).as("the first replay capped the version").isEqualTo(expiry);
        // The journal as before the first replay, so the second one runs every step again.
        assertThat(PostgreSQLTestContainer.ownerJdbc().update("DELETE FROM privacy_journal WHERE id > ?", mark))
                .as("the first replay recorded its three facts")
                .isEqualTo(3);
        recoverDefaultProjectEnds(facts);

        assertThat(defaultProjectEnd(teamWorkspaceId)).isNull();
        assertThat(expiresAt(version)).isEqualTo(expiry);
    }

    /** Set, set later, then clear, listed out of their recording order. */
    private static String workEndFacts(long workspace, Instant now, LocalDate today) {
        return """
                 {"kind":"TEAM_WORK_END_CHANGED","entryId":"%2$s","recordedAt":"%3$s",
                  "refs":{"workspaceId":%1$d,"endScope":"WORKSPACE","cleared":true}},
                 {"kind":"TEAM_WORK_END_CHANGED","entryId":"%4$s","recordedAt":"%5$s",
                  "refs":{"workspaceId":%1$d,"endScope":"WORKSPACE","cleared":false,"endsOnDay":%6$d,"keepUntilDay":%7$d}},
                 {"kind":"TEAM_WORK_END_CHANGED","entryId":"%8$s","recordedAt":"%9$s",
                  "refs":{"workspaceId":%1$d,"endScope":"WORKSPACE","cleared":false,"endsOnDay":%10$d,"keepUntilDay":%11$d}}
                """.formatted(
                        workspace,
                        UUID.randomUUID(),
                        now.minusSeconds(60),
                        UUID.randomUUID(),
                        now.minusSeconds(180),
                        today.plusDays(1).toEpochDay(),
                        today.plusDays(5).toEpochDay(),
                        UUID.randomUUID(),
                        now.minusSeconds(120),
                        today.plusDays(3).toEpochDay(),
                        today.plusDays(20).toEpochDay());
    }

    /**
     * The producer writes the facts, a restore loses the changes and the journal rows, and recovery replays the facts
     * that the journal recorded. The default project end and the version's end come back exactly as the live
     * installation had them.
     */
    @Test
    void shouldRestoreTheExactEndAndExpiryFromTheFactsThatTheServiceRecorded() throws Exception {
        Workspace teamWorkspace = workspace("recovery-work-end-live");
        long teamWorkspaceId = Objects.requireNonNull(teamWorkspace.getId());
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", teamWorkspaceId);
        long student = account("Student");
        beans.getBean(MembershipService.class).createMembership(teamWorkspace, student, WorkspaceRole.MEMBER);
        UUID backupVersion = teamVersion(teamWorkspaceId, student);
        Instant backupEnd = expiresAt(backupVersion);
        long mark = Objects.requireNonNull(
                jdbc.queryForObject("SELECT coalesce(max(id), 0) FROM privacy_journal", Long.class));
        var retention = beans.getBean(TeamWorkRetentionService.class);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        retention.set(teamWorkspaceId, today.minusMonths(6).plusDays(5), true);
        retention.set(teamWorkspaceId, today.minusMonths(6).plusDays(20), true);
        Instant liveEnd = expiresAt(backupVersion);
        LocalDate liveDefaultProjectEnd = defaultProjectEnd(teamWorkspaceId);
        assertThat(liveEnd).as("the first set shortened the version").isBefore(backupEnd);
        // The facts as the journal recorded them: the bucket object, or the log events without a bucket.
        String facts = String.join(
                ",",
                jdbc.query(
                        "SELECT entry_id, refs::text, recorded_at FROM privacy_journal"
                                + " WHERE id > ? AND kind = 'TEAM_WORK_END_CHANGED' ORDER BY id",
                        (row, index) -> """
                                {"kind":"TEAM_WORK_END_CHANGED","entryId":"%s","recordedAt":"%s","refs":%s}""".formatted(
                                row.getObject(1, UUID.class),
                                Objects.requireNonNull(row.getTimestamp(3)).toInstant(),
                                row.getString(2)),
                        mark));

        // The restore: the backup's journal, no default project end, and the version with the backup's end.
        PostgreSQLTestContainer.ownerJdbc().update("DELETE FROM privacy_journal WHERE id > ?", mark);
        jdbc.update("DELETE FROM team_work_retention WHERE workspace_id = ?", teamWorkspaceId);
        UUID restoredVersion = teamVersion(teamWorkspaceId, student);
        recoverDefaultProjectEnds(facts);

        assertThat(defaultProjectEnd(teamWorkspaceId)).isEqualTo(liveDefaultProjectEnd);
        assertThat(expiresAt(restoredVersion)).isEqualTo(liveEnd);
    }

    @Test
    void shouldApplyTheLoggedKeepUntilWithoutChangingTheRecoveredDefaultProjectEndOrJournal() throws Exception {
        Workspace teamWorkspace = workspace("recovery-project-end-logged");
        long teamWorkspaceId = Objects.requireNonNull(teamWorkspace.getId());
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", teamWorkspaceId);
        long student = account("Student");
        beans.getBean(MembershipService.class).createMembership(teamWorkspace, student, WorkspaceRole.MEMBER);
        UUID version = teamVersion(teamWorkspaceId, student);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Instant loggedKeepUntil = today.plusDays(5).atStartOfDay(ZoneOffset.UTC).toInstant();
        LocalDate recorded = today.plusDays(20);
        UUID entryId = UUID.randomUUID();
        recoverDefaultProjectEnds("""
                 {"kind":"TEAM_WORK_END_CHANGED","entryId":"%s","recordedAt":"%s",
                  "refs":{"workspaceId":%d,"endScope":"WORKSPACE","cleared":false,"endsOnDay":%d,"keepUntilDay":%d}}
                """.formatted(
                        entryId,
                        Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.SECONDS),
                        teamWorkspaceId,
                        recorded.toEpochDay(),
                        today.plusDays(25).toEpochDay()));
        assertThat(defaultProjectEnd(teamWorkspaceId)).isEqualTo(recorded);
        assertThat(expiresAt(version)).isAfter(loggedKeepUntil);

        // The erasure recovery guide uses the logged keep-until with these statements.
        Timestamp cutoff = Timestamp.from(loggedKeepUntil);
        new TransactionTemplate(beans.getBean(PlatformTransactionManager.class)).executeWithoutResult(status -> {
            List<UUID> locked =
                    jdbc.query("""
                    SELECT id, expires_at,
                           expires_at > statement_timestamp() AND ? <= statement_timestamp() AS ends_now
                      FROM team_item_version
                     WHERE workspace_id = ? AND state = 'AVAILABLE' AND expires_at > ?
                     ORDER BY id FOR NO KEY UPDATE
                    """, (row, index) -> row.getObject("id", UUID.class), cutoff, teamWorkspaceId, cutoff);
            assertThat(locked).containsExactly(version);
            int shortened = jdbc.update("""
                    UPDATE team_item_version SET expires_at = ?
                     WHERE workspace_id = ? AND state = 'AVAILABLE' AND expires_at > ?
                    """, cutoff, teamWorkspaceId, cutoff);
            assertThat(shortened).isEqualTo(locked.size());
        });

        assertThat(defaultProjectEnd(teamWorkspaceId)).isEqualTo(recorded);
        assertThat(expiresAt(version)).isEqualTo(loggedKeepUntil);
        assertThat(jdbc.queryForList(
                        "SELECT entry_id FROM privacy_journal WHERE refs ->> 'workspaceId' = ?",
                        UUID.class,
                        Long.toString(teamWorkspaceId)))
                .containsExactly(entryId);
    }

    @Test
    void shouldRecoverTheDefaultProjectEndAndKeepUntilFromLogEventsWithoutABucket() throws Exception {
        Workspace teamWorkspace = workspace("recovery-project-end-no-bucket");
        long teamWorkspaceId = Objects.requireNonNull(teamWorkspace.getId());
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", teamWorkspaceId);
        long student = account("Student");
        beans.getBean(MembershipService.class).createMembership(teamWorkspace, student, WorkspaceRole.MEMBER);
        UUID version = teamVersion(teamWorkspaceId, student);
        Instant backupExpiry = expiresAt(version);
        LocalDate date = LocalDate.now(ZoneOffset.UTC).minusMonths(6).plusDays(5);
        assertThat(beans.getBean(PrivacyJournalShipping.class).enabled()).isFalse();
        var retentionLogger = (Logger) LoggerFactory.getLogger(TeamWorkRetentionService.class);
        var journalLogger = (Logger) LoggerFactory.getLogger(DatabasePrivacyJournal.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        retentionLogger.addAppender(appender);
        journalLogger.addAppender(appender);
        try {
            beans.getBean(TeamWorkRetentionService.class).set(teamWorkspaceId, date, true);
        } finally {
            retentionLogger.detachAppender(appender);
            journalLogger.detachAppender(appender);
            appender.stop();
        }
        Instant liveExpiry = expiresAt(version);
        assertThat(liveExpiry).isBefore(backupExpiry);

        var change = logAttributes(appender.list, "team_work.retention.changed", "workspace.id", teamWorkspaceId);
        var entryId = Objects.requireNonNull(change.get("privacy.journal.entry.id"));
        var journal = logAttributes(appender.list, "privacy.journal.recorded", "privacy.journal.entry.id", entryId);
        var recordedAt = Objects.requireNonNull(journal.get("privacy.journal.recorded.at"));
        String fact = mapper.writeValueAsString(Map.of(
                "kind", journal.get("privacy.journal.kind"),
                "entryId", entryId,
                "recordedAt", recordedAt.toString(),
                "refs",
                        Map.of(
                                "workspaceId", change.get("workspace.id"),
                                "endScope", change.get("team_work.end_scope"),
                                "cleared", change.get("team_work.cleared"),
                                "endsOnDay", change.get("team_work.ends_on_day"),
                                "keepUntilDay", change.get("team_work.keep_until_day"))));

        PostgreSQLTestContainer.ownerJdbc().update("DELETE FROM privacy_journal WHERE entry_id = ?", entryId);
        jdbc.update("DELETE FROM team_work_retention WHERE workspace_id = ?", teamWorkspaceId);
        // A stored end never moves later, so a new version stands for the one with the backup's end.
        UUID restoredVersion = teamVersion(teamWorkspaceId, student);
        assertThat(expiresAt(restoredVersion)).isAfter(liveExpiry);
        recoverDefaultProjectEnds(fact);

        assertThat(defaultProjectEnd(teamWorkspaceId)).isEqualTo(date);
        assertThat(expiresAt(restoredVersion)).isEqualTo(liveExpiry);
    }

    private static Map<String, Object> logAttributes(
            List<ILoggingEvent> events, String eventName, String key, Object value) {
        for (var event : events) {
            var pairs = event.getKeyValuePairs();
            if (pairs == null) continue;
            var attributes = new HashMap<String, Object>();
            for (var pair : pairs) {
                if (pair.value != null) attributes.put(pair.key, pair.value);
            }
            if (eventName.equals(attributes.get("event.name")) && value.equals(attributes.get(key))) return attributes;
        }
        throw new AssertionError("Missing log event " + eventName);
    }

    /**
     * The workspace's end was set under a longer keep period, so T's version ends later than the workspace's keep-until
     * under today's period. Setting T's end moves the version to T's own keep-until, and the fact records that
     * keep-until. A restore of the older backup then gives the version exactly the live end, and keeps the workspace's
     * end.
     */
    @Test
    void shouldRestoreAProjectEndThatAKeepPeriodChangeLeftLaterThanTheWorkspaceEnd() throws Exception {
        Workspace teamWorkspace = workspace("recovery-project-end-period");
        long teamWorkspaceId = Objects.requireNonNull(teamWorkspace.getId());
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", teamWorkspaceId);
        long student = account("Student");
        beans.getBean(MembershipService.class).createMembership(teamWorkspace, student, WorkspaceRole.MEMBER);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        LocalDate workspaceEndsOn = today.plusDays(10);
        LocalDate endsOn = today.plusDays(20);
        jdbc.update(
                "INSERT INTO team_work_retention(workspace_id, default_project_ends_on, updated_at) VALUES (?, ?, now())",
                teamWorkspaceId,
                workspaceEndsOn);
        // As the workspace end left it under an earlier keep period of seven months.
        Instant olderEnd = TeamWorkRetentionService.keepUntil(workspaceEndsOn, Period.ofMonths(7));
        UUID ofT = teamVersion(teamWorkspaceId, student, olderEnd);
        UUID t = teamOf(ofT);
        long mark = Objects.requireNonNull(
                jdbc.queryForObject("SELECT coalesce(max(id), 0) FROM privacy_journal", Long.class));
        beans.getBean(TeamProjectWorkEndService.class).set(teamWorkspaceId, t, endsOn, true);
        Instant liveEnd = expiresAt(ofT);
        assertThat(liveEnd).isEqualTo(TeamWorkRetentionService.keepUntil(endsOn, Period.ofMonths(6)));
        String facts = String.join(
                ",",
                jdbc.query(
                        "SELECT entry_id, refs::text, recorded_at FROM privacy_journal"
                                + " WHERE id > ? AND kind = 'TEAM_WORK_END_CHANGED' ORDER BY id",
                        (row, index) -> """
                                {"kind":"TEAM_WORK_END_CHANGED","entryId":"%s","recordedAt":"%s","refs":%s}""".formatted(
                                row.getObject(1, UUID.class),
                                Objects.requireNonNull(row.getTimestamp(3)).toInstant(),
                                row.getString(2)),
                        mark));

        // The restore: the backup's journal, no project end, and a version of T with the backup's end.
        PostgreSQLTestContainer.ownerJdbc().update("DELETE FROM privacy_journal WHERE id > ?", mark);
        jdbc.update("DELETE FROM team_project_work_end WHERE workspace_id = ?", teamWorkspaceId);
        UUID restored = UUID.randomUUID();
        new TransactionTemplate(beans.getBean(PlatformTransactionManager.class))
                .executeWithoutResult(status -> insertVersionOfTeam(teamWorkspaceId, t, student, restored, olderEnd));
        recoverDefaultProjectEnds(facts);

        assertThat(expiresAt(restored)).isEqualTo(liveEnd);
        assertThat(projectEnd(teamWorkspaceId, t)).isEqualTo(endsOn);
        assertThat(defaultProjectEnd(teamWorkspaceId)).isEqualTo(workspaceEndsOn);
    }

    /** A workspace that the restore does not hold, or that is purged, gets no default project end: the fact has no target. */
    @Test
    void shouldSetNoDefaultProjectEndForAWorkspaceThatTheRestoreDoesNotHoldOrThatIsPurged() throws Exception {
        Workspace purgedWorkspace = workspace("recovery-project-end-purged");
        long purged = Objects.requireNonNull(purgedWorkspace.getId());
        beans.getBean(WorkspaceLifecycleService.class).purgeWorkspace(purgedWorkspace.getWorkspaceSlug());
        long absent = Objects.requireNonNull(jdbc.queryForObject("SELECT max(id) + 1000 FROM workspace", Long.class));
        long day = LocalDate.now(ZoneOffset.UTC).plusDays(10).toEpochDay();
        String recordedAt =
                Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.SECONDS).toString();

        recoverDefaultProjectEnds("""
                 {"kind":"WORKSPACE_PURGED","refs":{"workspaceId":%1$d}},
                 {"kind":"TEAM_WORK_END_CHANGED","recordedAt":"%3$s",
                  "refs":{"workspaceId":%1$d,"endScope":"WORKSPACE","cleared":false,"endsOnDay":%4$d,"keepUntilDay":%5$d}},
                 {"kind":"TEAM_WORK_END_CHANGED","recordedAt":"%3$s",
                  "refs":{"workspaceId":%2$d,"endScope":"WORKSPACE","cleared":false,"endsOnDay":%4$d,"keepUntilDay":%5$d}}
                """.formatted(purged, absent, recordedAt, day, day + 1));

        assertThat(defaultProjectEnd(purged)).isNull();
        assertThat(defaultProjectEnd(absent)).isNull();
    }

    /** A project fact sets that project's end and shortens its versions alone: the sibling and the workspace keep theirs. */
    @Test
    void shouldApplyAProjectEndFactToThatProjectAlone() throws Exception {
        Workspace teamWorkspace = workspace("recovery-project-end");
        long teamWorkspaceId = Objects.requireNonNull(teamWorkspace.getId());
        long student = account("Student");
        beans.getBean(MembershipService.class).createMembership(teamWorkspace, student, WorkspaceRole.MEMBER);
        UUID ofT = teamVersion(teamWorkspaceId, student);
        UUID ofV = teamVersion(teamWorkspaceId, student);
        UUID t = teamOf(ofT);
        Instant vEnd = expiresAt(ofV);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);

        recoverDefaultProjectEnds(
                projectFact(teamWorkspaceId, t, Instant.now().minusSeconds(60), today.plusDays(1), today.plusDays(5)));

        assertThat(expiresAt(ofT))
                .isEqualTo(today.plusDays(5).atStartOfDay(ZoneOffset.UTC).toInstant());
        assertThat(projectEnd(teamWorkspaceId, t)).isEqualTo(today.plusDays(1));
        assertThat(expiresAt(ofV)).isEqualTo(vEnd);
        assertThat(projectEnd(teamWorkspaceId, teamOf(ofV))).isNull();
        assertThat(defaultProjectEnd(teamWorkspaceId)).isNull();
    }

    /** A project fact, set or clear, changes neither a sibling's end nor the workspace's end, the ceiling. */
    @Test
    void shouldChangeNoSiblingAndNoWorkspaceEndWhenAProjectFactReplays() throws Exception {
        Workspace teamWorkspace = workspace("recovery-project-end-sibling");
        long teamWorkspaceId = Objects.requireNonNull(teamWorkspace.getId());
        long student = account("Student");
        beans.getBean(MembershipService.class).createMembership(teamWorkspace, student, WorkspaceRole.MEMBER);
        UUID ofT = teamVersion(teamWorkspaceId, student);
        UUID ofV = teamVersion(teamWorkspaceId, student);
        UUID t = teamOf(ofT);
        UUID v = teamOf(ofV);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        jdbc.update(
                "INSERT INTO team_work_retention(workspace_id, default_project_ends_on, updated_at) VALUES (?, ?, now())",
                teamWorkspaceId,
                today.plusDays(100));
        jdbc.update(
                "INSERT INTO team_project_work_end(workspace_id, team_id, ends_on, updated_at) VALUES (?, ?, ?, now())",
                teamWorkspaceId,
                v,
                today.plusDays(50));
        Instant vEnd = expiresAt(ofV);
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

        recoverDefaultProjectEnds("""
                 {"kind":"TEAM_WORK_END_CHANGED","entryId":"%2$s","recordedAt":"%3$s",
                  "refs":{"workspaceId":%1$d,"endScope":"TEAM_PROJECT","teamId":"%4$s","cleared":true}},
                 %5$s
                """.formatted(
                        teamWorkspaceId,
                        UUID.randomUUID(),
                        now.minusSeconds(120),
                        t,
                        projectFact(teamWorkspaceId, t, now.minusSeconds(60), today.plusDays(2), today.plusDays(4))));

        assertThat(defaultProjectEnd(teamWorkspaceId)).isEqualTo(today.plusDays(100));
        assertThat(projectEnd(teamWorkspaceId, v)).isEqualTo(today.plusDays(50));
        assertThat(expiresAt(ofV)).isEqualTo(vEnd);
        assertThat(projectEnd(teamWorkspaceId, t)).isEqualTo(today.plusDays(2));
    }

    /** A workspace fact still caps every project, also one whose own end is later, and keeps each project's row. */
    @Test
    void shouldCapEveryProjectWhenAWorkspaceFactReplays() throws Exception {
        Workspace teamWorkspace = workspace("recovery-project-end-ceiling");
        long teamWorkspaceId = Objects.requireNonNull(teamWorkspace.getId());
        long student = account("Student");
        beans.getBean(MembershipService.class).createMembership(teamWorkspace, student, WorkspaceRole.MEMBER);
        UUID ofT = teamVersion(teamWorkspaceId, student);
        UUID ofV = teamVersion(teamWorkspaceId, student);
        UUID t = teamOf(ofT);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        jdbc.update(
                "INSERT INTO team_project_work_end(workspace_id, team_id, ends_on, updated_at) VALUES (?, ?, ?, now())",
                teamWorkspaceId,
                t,
                today.plusDays(25));

        recoverDefaultProjectEnds("""
                 {"kind":"TEAM_WORK_END_CHANGED","entryId":"%2$s","recordedAt":"%3$s",
                  "refs":{"workspaceId":%1$d,"endScope":"WORKSPACE","cleared":false,"endsOnDay":%4$d,"keepUntilDay":%5$d}}
                """.formatted(
                        teamWorkspaceId,
                        UUID.randomUUID(),
                        Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.SECONDS),
                        today.plusDays(1).toEpochDay(),
                        today.plusDays(5).toEpochDay()));

        Instant ceiling = today.plusDays(5).atStartOfDay(ZoneOffset.UTC).toInstant();
        assertThat(expiresAt(ofT)).isEqualTo(ceiling);
        assertThat(expiresAt(ofV)).isEqualTo(ceiling);
        assertThat(projectEnd(teamWorkspaceId, t)).isEqualTo(today.plusDays(25));
    }

    /**
     * Workspace and project facts replay in the order the journal recorded them, whatever order the manifest lists
     * them in. The same facts replayed again, after the journal lost them, leave the same rows.
     */
    @Test
    void shouldReplayWorkspaceAndProjectFactsInRecordingOrderTwiceToTheSameRows() throws Exception {
        Workspace teamWorkspace = workspace("recovery-mixed-ends");
        long teamWorkspaceId = Objects.requireNonNull(teamWorkspace.getId());
        long student = account("Student");
        beans.getBean(MembershipService.class).createMembership(teamWorkspace, student, WorkspaceRole.MEMBER);
        UUID ofT = teamVersion(teamWorkspaceId, student);
        UUID ofV = teamVersion(teamWorkspaceId, student);
        UUID t = teamOf(ofT);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        String setT = projectFact(teamWorkspaceId, t, now.minusSeconds(300), today.plusDays(10), today.plusDays(40));
        String setWorkspace = """
                 {"kind":"TEAM_WORK_END_CHANGED","entryId":"%2$s","recordedAt":"%3$s",
                  "refs":{"workspaceId":%1$d,"endScope":"WORKSPACE","cleared":false,"endsOnDay":%4$d,"keepUntilDay":%5$d}}
                """.formatted(
                        teamWorkspaceId,
                        UUID.randomUUID(),
                        now.minusSeconds(240),
                        today.plusDays(2).toEpochDay(),
                        today.plusDays(20).toEpochDay());
        String clearT = """
                 {"kind":"TEAM_WORK_END_CHANGED","entryId":"%2$s","recordedAt":"%3$s",
                  "refs":{"workspaceId":%1$d,"endScope":"TEAM_PROJECT","teamId":"%4$s","cleared":true}}
                """.formatted(teamWorkspaceId, UUID.randomUUID(), now.minusSeconds(180), t);
        String setTAgain = projectFact(teamWorkspaceId, t, now.minusSeconds(120), today.plusDays(3), today.plusDays(8));
        String clearWorkspace = """
                 {"kind":"TEAM_WORK_END_CHANGED","entryId":"%2$s","recordedAt":"%3$s",
                  "refs":{"workspaceId":%1$d,"endScope":"WORKSPACE","cleared":true}}
                """.formatted(teamWorkspaceId, UUID.randomUUID(), now.minusSeconds(60));
        String facts = String.join(",", setTAgain, setWorkspace, clearWorkspace, setT, clearT);
        long mark = Objects.requireNonNull(
                jdbc.queryForObject("SELECT coalesce(max(id), 0) FROM privacy_journal", Long.class));

        recoverDefaultProjectEnds(facts);
        assertThat(projectEnd(teamWorkspaceId, t))
                .as("the last project fact sets T's end")
                .isEqualTo(today.plusDays(3));
        assertThat(defaultProjectEnd(teamWorkspaceId))
                .as("the last workspace fact cleared the end")
                .isNull();
        assertThat(expiresAt(ofT))
                .isEqualTo(today.plusDays(8).atStartOfDay(ZoneOffset.UTC).toInstant());
        assertThat(expiresAt(ofV))
                .isEqualTo(today.plusDays(20).atStartOfDay(ZoneOffset.UTC).toInstant());
        Instant tEnd = expiresAt(ofT);
        Instant vEnd = expiresAt(ofV);
        // The journal as before the first replay, so the second one runs every step again.
        PostgreSQLTestContainer.ownerJdbc().update("DELETE FROM privacy_journal WHERE id > ?", mark);
        recoverDefaultProjectEnds(facts);

        assertThat(projectEnd(teamWorkspaceId, t)).isEqualTo(today.plusDays(3));
        assertThat(defaultProjectEnd(teamWorkspaceId)).isNull();
        assertThat(expiresAt(ofT)).isEqualTo(tEnd);
        assertThat(expiresAt(ofV)).isEqualTo(vEnd);
    }

    /**
     * A project fact whose team the restore does not hold has no target: an unknown team, a removed team, a team of
     * another workspace and a team of a purged workspace get no end, and their versions keep theirs.
     */
    @Test
    void shouldSkipAProjectFactForATeamTheRestoreDoesNotHold() throws Exception {
        Workspace teamWorkspace = workspace("recovery-project-end-absent");
        long teamWorkspaceId = Objects.requireNonNull(teamWorkspace.getId());
        Workspace otherWorkspace = workspace("recovery-project-end-abroad");
        long other = Objects.requireNonNull(otherWorkspace.getId());
        Workspace purgedWorkspace = workspace("recovery-project-end-purged");
        long purged = Objects.requireNonNull(purgedWorkspace.getId());
        long student = account("Student");
        var memberships = beans.getBean(MembershipService.class);
        memberships.createMembership(teamWorkspace, student, WorkspaceRole.MEMBER);
        memberships.createMembership(otherWorkspace, student, WorkspaceRole.MEMBER);
        UUID ofRemoved = teamVersion(teamWorkspaceId, student);
        UUID removed = teamOf(ofRemoved);
        jdbc.update(
                "UPDATE project_team SET removed_at = now() WHERE id = ? AND workspace_id = ?",
                removed,
                teamWorkspaceId);
        Instant removedEnd = expiresAt(ofRemoved);
        UUID ofAbroad = teamVersion(other, student);
        UUID abroad = teamOf(ofAbroad);
        Instant abroadEnd = expiresAt(ofAbroad);
        UUID inPurged = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                inPurged,
                purged);
        beans.getBean(WorkspaceLifecycleService.class).purgeWorkspace(purgedWorkspace.getWorkspaceSlug());
        UUID unknown = UUID.randomUUID();
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Instant at = Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.SECONDS);

        recoverDefaultProjectEnds(String.join(
                ",",
                projectFact(teamWorkspaceId, unknown, at, today.plusDays(1), today.plusDays(5)),
                projectFact(teamWorkspaceId, removed, at, today.plusDays(1), today.plusDays(5)),
                projectFact(teamWorkspaceId, abroad, at, today.plusDays(1), today.plusDays(5)),
                projectFact(purged, inPurged, at, today.plusDays(1), today.plusDays(5))));

        for (UUID team : List.of(unknown, removed, abroad, inPurged)) {
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM team_project_work_end WHERE team_id = ?", Long.class, team))
                    .isZero();
        }
        assertThat(expiresAt(ofAbroad)).isEqualTo(abroadEnd);
        assertThat(versionState(teamWorkspaceId, ofRemoved)).isEqualTo("WITHDRAWN");
        assertThat(expiresAt(ofRemoved)).isEqualTo(removedEnd);
    }

    /** Recovery stops for a fact that does not say what it covers: no scope, or a project scope without its team. */
    @ParameterizedTest
    @ValueSource(strings = {"""
            {"workspaceId":3,"cleared":true}""", """
            {"workspaceId":3,"endScope":"TEAM_PROJECT","cleared":true}""", """
            {"workspaceId":3,"endScope":"TEAM_PROJECT","cleared":false,"endsOnDay":20877,"keepUntilDay":21062}""", """
            {"workspaceId":3,"endScope":"WORKSPACE","teamId":"2f0b9c41-6d2a-4b7e-9f35-1a8c4d6e0b92","cleared":true}"""})
    void shouldStopForAFactWithoutAScopeOrAProjectFactWithoutATeamId(String refs, CapturedOutput output)
            throws Exception {
        assertBlocked(manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"TEAM_WORK_END_CHANGED","recordedAt":"2026-01-01T00:00:01Z","refs":%s}]}
                """.formatted(refs)));
        assertThat(output).contains("MANIFEST_INVALID");
    }

    /** A recorded set of one team project's end. */
    private static String projectFact(
            long workspace, UUID team, Instant recordedAt, LocalDate endsOn, LocalDate keepUntilDay) {
        return """
                 {"kind":"TEAM_WORK_END_CHANGED","entryId":"%2$s","recordedAt":"%3$s",
                  "refs":{"workspaceId":%1$d,"endScope":"TEAM_PROJECT","teamId":"%4$s","cleared":false,
                   "endsOnDay":%5$d,"keepUntilDay":%6$d}}
                """.formatted(
                        workspace,
                        UUID.randomUUID(),
                        recordedAt.truncatedTo(ChronoUnit.SECONDS),
                        team,
                        endsOn.toEpochDay(),
                        keepUntilDay.toEpochDay());
    }

    private @Nullable LocalDate projectEnd(long workspace, UUID team) {
        List<LocalDate> ends = jdbc.query(
                "SELECT ends_on FROM team_project_work_end WHERE workspace_id = ? AND team_id = ?",
                (row, index) -> row.getObject(1, LocalDate.class),
                workspace,
                team);
        return ends.isEmpty() ? null : ends.getFirst();
    }

    private void recoverDefaultProjectEnds(String facts) throws Exception {
        Path manifest = manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[%s]}
                """.formatted(facts));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }
    }

    private @Nullable LocalDate defaultProjectEnd(long workspace) {
        List<LocalDate> ends = jdbc.query(
                "SELECT default_project_ends_on FROM team_work_retention WHERE workspace_id = ?",
                (row, index) -> row.getObject(1, LocalDate.class),
                workspace);
        return ends.isEmpty() ? null : ends.getFirst();
    }

    private Instant expiresAt(UUID version) {
        return Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT expires_at FROM team_item_version WHERE id = ?", Timestamp.class, version))
                .toInstant();
    }

    /** No record tells which links staff revoked after the restore point, so every start deletes every link. */
    @Test
    void shouldDeleteEveryJoinLinkWhateverTheManifestLists() throws Exception {
        for (String name : List.of("recovery-links", "recovery-links-other")) {
            long workspace = Objects.requireNonNull(workspace(name).getId());
            UUID team = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                    team,
                    workspace);
            jdbc.update(
                    "INSERT INTO project_team_join_link(team_id, workspace_id, token, created_at) VALUES (?, ?, ?, now())",
                    team,
                    workspace,
                    "T".repeat(42) + name.length() % 10);
        }
        Path manifest = manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":true,"facts":[]}
                """);
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM project_team_join_link WHERE token LIKE ?",
                        Long.class,
                        "T".repeat(42) + "%"))
                .isZero();
    }

    @Test
    void shouldRemoveAgainTheListedTeamsAndTeamMembers() throws Exception {
        Workspace teamWorkspace = workspace("recovery-teams");
        Workspace otherWorkspace = workspace("recovery-teams-other");
        long teamWorkspaceId = Objects.requireNonNull(teamWorkspace.getId());
        long other = Objects.requireNonNull(otherWorkspace.getId());
        long student = account("Student");
        long classmate = account("Classmate");
        var memberships = beans.getBean(MembershipService.class);
        memberships.createMembership(teamWorkspace, student, WorkspaceRole.MEMBER);
        memberships.createMembership(teamWorkspace, classmate, WorkspaceRole.MEMBER);
        memberships.createMembership(otherWorkspace, student, WorkspaceRole.MEMBER);
        UUID ofRemovedTeam = teamVersion(teamWorkspaceId, student);
        UUID ofRemovedMember = teamVersion(teamWorkspaceId, student);
        UUID kept = teamVersion(teamWorkspaceId, classmate);
        UUID elsewhere = teamVersion(other, student);
        UUID removed = teamOf(ofRemovedTeam);
        UUID left = teamOf(ofRemovedMember);
        // The restore holds an admin's removal of the classmate from the team that the manifest removes again.
        for (UUID blocked : List.of(removed, teamOf(kept))) {
            jdbc.update(
                    "INSERT INTO team_join_block(id, workspace_id, account_id, team_id)"
                            + " VALUES (gen_random_uuid(), ?, ?, ?)",
                    teamWorkspaceId,
                    classmate,
                    blocked);
        }
        // A team that the restore lacks, and a team or a member that another workspace names, change nothing.
        Path manifest = manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"TEAM_REMOVED","refs":{"workspaceId":%1$d,"teamId":"%2$s"}},
                 {"kind":"TEAM_REMOVED","refs":{"workspaceId":%1$d,"teamId":"%2$s"}},
                 {"kind":"TEAM_REMOVED","refs":{"workspaceId":%1$d,"teamId":"%3$s"}},
                 {"kind":"TEAM_REMOVED","refs":{"workspaceId":%1$d,"teamId":"%4$s"}},
                 {"kind":"TEAM_MEMBER_REMOVED","refs":{"workspaceId":%1$d,"teamId":"%5$s","accountId":%6$d}},
                 {"kind":"TEAM_MEMBER_REMOVED","refs":{"workspaceId":%1$d,"teamId":"%5$s","accountId":%6$d}},
                 {"kind":"TEAM_MEMBER_REMOVED","refs":{"workspaceId":%7$d,"teamId":"%8$s","accountId":%9$d}},
                 {"kind":"TEAM_MEMBER_REMOVED","refs":{"workspaceId":%1$d,"teamId":"%4$s","accountId":%6$d}}]}
                """.formatted(
                        teamWorkspaceId,
                        removed,
                        UUID.randomUUID(),
                        teamOf(elsewhere),
                        left,
                        student,
                        teamWorkspaceId,
                        teamOf(kept),
                        student));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }

        assertThat(versionState(teamWorkspaceId, ofRemovedTeam)).isEqualTo("WITHDRAWN");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM team_join_block WHERE team_id = ?", Long.class, removed))
                .as("the removed team's join blocks go with it")
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM team_join_block WHERE team_id = ?", Long.class, teamOf(kept)))
                .as("a team that the manifest does not list keeps its blocks")
                .isOne();
        // A removed member's work stays with the team, without their note.
        assertThat(versionState(teamWorkspaceId, ofRemovedMember)).isEqualTo("AVAILABLE");
        assertThat(notes(teamWorkspaceId, ofRemovedMember)).isZero();
        assertThat(notes(teamWorkspaceId, kept)).isOne();
        assertThat(versionState(teamWorkspaceId, kept)).isEqualTo("AVAILABLE");
        assertThat(versionState(other, elsewhere)).isEqualTo("AVAILABLE");
        assertThat(members(classmate)).isEqualTo(1);
        // The student keeps the memberships of the removed team, which grants nothing, and of the other workspace.
        assertThat(members(student)).isEqualTo(2);
    }

    private Long members(long account) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM project_team_member WHERE account_id = ?", Long.class, account));
    }

    private UUID teamOf(UUID version) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT i.team_id FROM team_item i JOIN team_item_version v ON v.item_id = i.id WHERE v.id = ?",
                UUID.class,
                version));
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
        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT GREATEST((SELECT last_value FROM public.account_id_seq),
                                (SELECT COALESCE(max(id), 0) FROM public.account)) + 10000
                """, Long.class));
    }

    /** A new version with a note in a new team of the workspace, written as a submission writes it. */
    private UUID teamVersion(long workspace, long account) {
        return teamVersion(workspace, account, null);
    }

    /** As {@link #teamVersion(long, long)}, ending at {@code expiresAt}, or in 30 days when it is null. */
    private UUID teamVersion(long workspace, long account, @Nullable Instant expiresAt) {
        UUID version = UUID.randomUUID();
        new TransactionTemplate(beans.getBean(PlatformTransactionManager.class))
                .executeWithoutResult(status -> insertTeamVersion(workspace, account, version, expiresAt));
        return version;
    }

    private void insertTeamVersion(long workspace, long account, UUID version, @Nullable Instant expiresAt) {
        UUID team = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, ?, now())",
                team,
                workspace,
                team.toString());
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                workspace,
                team,
                account);
        insertVersionOfTeam(workspace, team, account, version, expiresAt);
        jdbc.update(
                "INSERT INTO team_context(id, workspace_id, version_id, text, shared_with_review)"
                        + " VALUES (gen_random_uuid(), ?, ?, 'Why we chose this', false)",
                workspace,
                version);
    }

    /** A new item of the team with one version, ending at {@code expiresAt}, or in 30 days when it is null. */
    private void insertVersionOfTeam(
            long workspace, UUID team, long account, UUID version, @Nullable Instant expiresAt) {
        Long item = jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at)"
                        + " VALUES (?, ?, 'team.board', now()) RETURNING id",
                Long.class,
                workspace,
                team);
        String insert = "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by,"
                + " submitted_at, request_key, state, expires_at) VALUES (?, ?, ?, 1, ?, now(), gen_random_uuid(),"
                + " 'AVAILABLE', ";
        if (expiresAt == null) {
            jdbc.update(insert + "now() + interval '30 days')", version, workspace, item, account);
        } else {
            jdbc.update(insert + "?)", version, workspace, item, account, Timestamp.from(expiresAt));
        }
    }

    private long notes(long workspace, UUID version) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM team_context WHERE version_id = ? AND workspace_id = ?",
                Long.class,
                version,
                workspace));
    }

    private @Nullable String versionState(long workspace, UUID version) {
        return jdbc.queryForObject(
                "SELECT state FROM team_item_version WHERE id = ? AND workspace_id = ?",
                String.class,
                version,
                workspace);
    }

    @Test
    void shouldExportAndEraseThePublicationForTheExactUnlinkedSlackSubject() {
        var subject = new PersonIdentity(19, "UMEMBER", "TRECOVERY");
        var person = new PersonScope(null, List.of(subject), List.of());
        UUID target = UUID.randomUUID();
        UUID unrelated = UUID.randomUUID();
        for (var publication : Map.of(target, subject, unrelated, new PersonIdentity(19, "UMEMBER", "TOTHER"))
                .entrySet()) {
            jdbc.update(
                    """
                    INSERT INTO event_publication(id, listener_id, event_type, publication_date, serialized_event)
                    VALUES (?, 'slack-withdrawal-test', 'SlackOptOutConfirmation', clock_timestamp(), ?)
                    """,
                    publication.getKey(),
                    mapper.writeValueAsString(Map.of("subjectIdentity", publication.getValue())));
        }
        var store = beans.getBean(CorePrivacyPersonDataCatalog.class).contributors().stream()
                .filter(contributor -> contributor.store().equals("event_publication"))
                .findFirst()
                .orElseThrow();
        var selection = store.select(person);
        assertThat(selection.rows())
                .singleElement()
                .satisfies(row -> assertThat(row.columns().get("id")).isEqualTo(target.toString()));
        assertThat(store.export(selection, person)).hasSize(1);
        assertThat(store.erase(selection, person)).isEqualTo(1);
        assertThat(jdbc.queryForList(
                        "SELECT id FROM event_publication WHERE id IN (?,?)", UUID.class, target, unrelated))
                .containsExactly(unrelated);
    }

    @Test
    void shouldResumeRecoveryWhenTheJournalBucketReturns() throws Exception {
        var operator = new Account("Journal recovery operator");
        operator.setAppRole(Account.AppRole.APP_ADMIN);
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
        var shipping =
                new PrivacyJournalShipping(jdbc, mapper, Optional.of(bucket), beans.getBean(MeterRegistry.class));
        var journal = new DatabasePrivacyJournal(jdbc, mapper, Optional.of(resolver), shipping);
        var recoveryService = advisedService(beans.getBean(PersonDataRegistry.class), List.of(), journal, shipping);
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
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM privacy_journal
                WHERE refs ->> 'accountId' = ? AND requires_shipping AND shipped_at IS NULL
                """, Long.class, accountId.toString())).isZero();
    }

    @Test
    void shouldReapplyAnErasureLostByARestoreBeforeProcessingStarts() throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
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
        var recordingService = advisedService(
                beans.getBean(PersonDataRegistry.class),
                beans.getBeanProvider(PersonEvidenceErasure.class)
                        .orderedStream()
                        .toList(),
                journal);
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

    /**
     * A restore to a backup from before an erasure writes the mentor's retract of its Slack post again. No outbox runs
     * during recovery, so the erasure waits for the retract with its hold, and startup continues: the post must not stay
     * in Slack with no row that lists it.
     */
    @Test
    void shouldWriteTheMentorRetractOfADeliveredPostAgainBeforeProcessingStarts() throws Exception {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        var administrator = new Account("Recovery administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long personId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Mentor asker")).getId());
        long workspaceId = Objects.requireNonNull(workspace("mentor-restore").getId());
        UUID answer = deliveredMentorPost(owner, workspaceId, personId);
        // The erasure that the backup lacks: its retract commits in its own transaction, so a restore removes it again.
        var transactions = new TransactionTemplate(beans.getBean(PlatformTransactionManager.class));
        var recovery = Objects.requireNonNull(transactions.execute(status -> {
            var id = service.preview(administratorId, personId, List.of())
                    .request()
                    .getId();
            service.requestErasure(id, administratorId, false, false);
            var refs = Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT refs::text FROM privacy_journal WHERE entry_id = ? AND kind = 'PERSON_ERASED'",
                    String.class,
                    id));
            status.setRollbackOnly();
            return refs;
        }));
        String key = "retract:" + answer;
        owner.update("DELETE FROM mentor_effect WHERE retracts_effect_id = ?", answer);
        owner.update("DELETE FROM agent_action WHERE workspace_id = ? AND idempotency_key = ?", workspaceId, key);
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM agent_action WHERE workspace_id = ? AND idempotency_key = ?",
                        Integer.class,
                        workspaceId,
                        key))
                .as("the restore holds no retract of the post")
                .isZero();

        var processing = new AtomicBoolean();
        try (var context = context(manifest(personFacts(administratorId, recovery)), processing)) {
            context.registerBean(
                    "retractBeforeProcessing",
                    Runnable.class,
                    () -> () -> assertThat(owner.queryForObject(
                                    "SELECT count(*) FROM agent_action WHERE workspace_id = ? AND idempotency_key = ?",
                                    Integer.class,
                                    workspaceId,
                                    key))
                            .as("the replay wrote the retract before the first read, so a barrier raise marks it")
                            .isOne());
            context.refresh();
            assertThat(processing).isTrue();
        }
        assertThat(owner.queryForMap(
                        "SELECT state, waiting_for FROM person_data_request WHERE (scope_json::jsonb)->>'accountId' = ?",
                        Long.toString(personId)))
                .as("the erasure waits for the retract after start")
                .containsEntry("state", "ERASING")
                .containsEntry("waiting_for", "MENTOR_RETRACT");
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_effect WHERE id = ? OR retracts_effect_id = ?",
                        Integer.class,
                        answer,
                        answer))
                .as("the post and its retract keep their rows until the retract ends")
                .isEqualTo(2);
    }

    /**
     * A restored erasure that waits for the mentor's retract keeps a retry code that an earlier failed pass left. A
     * replayed fact names the person. Recovery counts it as waiting for the removal, and startup goes on; the code of
     * the earlier pass is no failure of this one.
     */
    @Test
    void shouldKeepStartingWhenAWaitingErasureCarriesTheRetryCodeOfAnEarlierPass() throws Exception {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        var administrator = new Account("Recovery administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long personId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Mentor asker")).getId());
        long workspaceId = Objects.requireNonNull(workspace("mentor-retry-code").getId());
        deliveredMentorPost(owner, workspaceId, personId);
        // The erasure that the backup holds: it waits for its retract, with the retry code of an earlier failed pass.
        UUID id =
                service.preview(administratorId, personId, List.of()).request().getId();
        service.requestErasure(id, administratorId, false, false);
        service.run(id);
        var refs = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT refs::text FROM privacy_journal WHERE entry_id = ? AND kind = 'PERSON_ERASED'",
                String.class,
                id));
        owner.update("UPDATE person_data_request SET failure_code = 'STORE_ERASURE_RETRY_PENDING' WHERE id = ?", id);
        assertThat(owner.queryForMap("SELECT state, waiting_for FROM person_data_request WHERE id = ?", id))
                .containsEntry("state", "ERASING")
                .containsEntry("waiting_for", "MENTOR_RETRACT");

        var processing = new AtomicBoolean();
        try (var context = context(manifest(personFacts(administratorId, refs)), processing)) {
            context.refresh();
            assertThat(processing).as("startup goes on").isTrue();
        }
        assertThat(owner.queryForMap("SELECT state, waiting_for FROM person_data_request WHERE id = ?", id))
                .as("the erasure still waits for its retract")
                .containsEntry("state", "ERASING")
                .containsEntry("waiting_for", "MENTOR_RETRACT");
    }

    /** A mentor answer in the person's Slack direct message, delivered, with the request it answers. */
    private static UUID deliveredMentorPost(JdbcTemplate owner, long workspaceId, long accountId) {
        UUID source = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_source(id, account_id, binding_id, workspace_id, container_id, native_message_id,
                    producer, revision, state, transport, owner_kind, team_id)
                VALUES (?, ?, 7, ?, 'D1', ?, 'MENTOR', '1700000000.000100', 'LIVE', 'SLACK', 'PERSONAL', NULL)
                """, source, accountId, workspaceId, UUID.randomUUID().toString());
        UUID request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                    audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                    scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref, delivery_generation,
                    owner_kind, team_id, workspace_id)
                VALUES (?, ?, ?, 1, 'OPEN', 'SLACK', 'D1', 1, 1, 1, 'PERSONAL', now(), now() + interval '1 hour',
                    '1700000000.000100', 'provider-event:1', 0, 'PERSONAL', NULL, ?)
                """, request, accountId, source, workspaceId);
        UUID effect = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO mentor_effect(id, account_id, owner_kind, team_id, workspace_id, request_id,
                    request_version, effect_key, kind, audience_transport, audience_container_id, transport,
                    route_team_id, route_channel_id, route_source_ts, route_connection_id, route_linked_account_id,
                    route_native_asker_id, route_fingerprint, scope_account_generation, scope_reader_epoch,
                    scope_consent_epoch, scope_authority, deadline, delivery_generation, created_at)
                VALUES (?, ?, 'PERSONAL', NULL, ?, ?, 1, ?, 'ANSWER', 'SLACK', 'D1', 'SLACK',
                    'T1', 'D1', '1700000000.000100', 7, ?, 'U1', ?, 1, 1, 1, 'SLACK', now() + interval '1 hour', 0,
                    now())
                """,
                effect,
                accountId,
                workspaceId,
                request,
                "request:" + request + ":terminal",
                accountId,
                "f".repeat(64));
        owner.update("""
                UPDATE mentor_effect SET outcome = 'DELIVERED', outcome_provider_ref = '1700000001.000200',
                    settled_at = now()
                WHERE id = ?
                """, effect);
        return effect;
    }

    @ParameterizedTest
    @ValueSource(strings = {"FAILED", "ERASING"})
    void shouldResumeAnInterruptedErasureBeforeProcessingStarts(String state) throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long personId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Interrupted person")).getId());
        var request = service.preview(administratorId, personId, List.of()).request();
        service.requestErasure(request.getId(), administratorId, false, false);
        jdbc.update(
                "UPDATE person_data_request SET state=?,failure_code='STORE_ERASURE_FAILED' WHERE id=?",
                state,
                request.getId());
        Path manifest = manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"administratorAccountId":%d,"facts":[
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
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"administratorAccountId":-1,"facts":[
                 {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[],"externalCopiesRemoved":true}}]}
                """.formatted(personId)));
        assertThat(output).contains("MANIFEST_INVALID").doesNotContain("ERASURE_INCOMPLETE");
        assertThat(jdbc.queryForObject(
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
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"administratorAccountId":-1,"facts":[
                 {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[],"externalCopiesRemoved":false}}]}
                """.formatted(absentAccountId));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }
        assertThat(jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM person_data_request WHERE (scope_json::jsonb) ->> 'accountId' = ?)",
                        Boolean.class,
                        Long.toString(absentAccountId)))
                .isFalse();
    }

    /** #5447 B2: a person whose copies are both removed and not confirmed gone stops recovery before any step. */
    @Test
    void shouldRefuseBothExternalCopyResolutionsBeforeAnyErasure(CapturedOutput output) throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long personId = Objects.requireNonNull(accounts.saveAndFlush(new Account("Person with two resolutions"))
                .getId());

        assertBlocked(manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"administratorAccountId":%d,"facts":[
                 {"kind":"PERSON_ERASED",
                  "refs":{"accountId":%d,"identities":[],"externalCopiesRemoved":true,"externalCopiesUnconfirmed":true}}]}
                """.formatted(administratorId, personId)));

        assertThat(output).contains("MANIFEST_INVALID").doesNotContain("ERASURE_INCOMPLETE");
        assertThat(accounts.findById(personId).orElseThrow().getStatus()).isEqualTo(Account.Status.ACTIVE);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM person_data_request WHERE (scope_json::jsonb)->>'accountId'=?",
                        Long.class,
                        Long.toString(personId)))
                .isZero();
    }

    @Test
    void shouldRejectDisplayNamesAndHideManifestContentFromStartupFailures() throws Exception {
        assertBlocked(manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"administratorAccountId":1,"facts":[
                 {"kind":"PERSON_ERASED","refs":{"identities":[{"providerType":"GITHUB","serverUrl":"https://github.com","subject":"private-display-name-canary"}],"externalCopiesRemoved":false}}]}
                """));
    }

    @Test
    void shouldReapplyNativeIdentitySuppressionForAllAdaptersBeforeProcessingStarts() throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var inventory = beans.getBean(IdentityProviderRepository.class);
        List<PersonDataRecovery.NativeIdentity> identities = List.of(
                new PersonDataRecovery.NativeIdentity("GITHUB", "https://github.com", "424242", null),
                new PersonDataRecovery.NativeIdentity("GITLAB", "https://recovery-gitlab.example.test", "434343", null),
                new PersonDataRecovery.NativeIdentity("SLACK", "https://slack.com", "URECOVERY", "TRECOVERY"),
                new PersonDataRecovery.NativeIdentity(
                        "OUTLINE",
                        "https://recovery-outline.example.test",
                        "00000000-0000-4000-8000-000000000042",
                        null));
        for (var identity : identities) {
            var type = IdentityProviderType.valueOf(identity.providerType());
            if (inventory.findByTypeAndServerUrl(type, identity.serverUrl()).isEmpty()) {
                inventory.saveAndFlush(new IdentityProvider(type, identity.serverUrl()));
            }
        }
        Path manifest = manifest(personFacts(
                administratorId,
                mapper.writeValueAsString(Map.of("identities", identities, "externalCopiesRemoved", false))));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }
        var suppression = beans.getBean(PersonProcessingSuppression.class);
        for (var identity : identities) {
            long providerId = Objects.requireNonNull(inventory
                    .findByTypeAndServerUrl(IdentityProviderType.valueOf(identity.providerType()), identity.serverUrl())
                    .orElseThrow()
                    .getId());
            assertThat(suppression.isSuppressed(providerId, identity.subject(), identity.teamId()))
                    .isTrue();
        }
        // A person without an account still leaves a fact: the erasure by native identity alone.
        assertThat(jdbc.queryForList("""
                        SELECT refs::text FROM privacy_journal WHERE kind = ?
                            AND entry_id IN (SELECT id FROM person_data_request WHERE administrator_account_id = ?)
                        """, String.class, PrivacyJournalKind.PERSON_ERASED.name(), administratorId))
                .singleElement()
                .satisfies(refs -> {
                    var fact = mapper.readTree(refs);
                    assertThat(fact.size()).isEqualTo(2);
                    assertThat(fact.path("externalCopiesRemoved")).isEqualTo(mapper.readTree("false"));
                    assertThat(fact.path("identities").values())
                            .containsExactlyInAnyOrderElementsOf(
                                    mapper.<JsonNode>valueToTree(identities).values());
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
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        String server = "https://recovery-team-wiki.example.test";
        String team = "team-" + UUID.randomUUID();
        String erased = UUID.randomUUID().toString();
        String colleague = UUID.randomUUID().toString();
        var inventory = beans.getBean(IdentityProviderRepository.class);
        if (inventory
                .findByTypeAndServerUrl(IdentityProviderType.OUTLINE, server)
                .isEmpty()) inventory.saveAndFlush(new IdentityProvider(IdentityProviderType.OUTLINE, server));
        Workspace workspace = workspace("recovery-team-wiki");
        var outline = new Connection(workspace.getId(), IntegrationKind.OUTLINE, new OutlineConfig(server, team));

        ConnectionFixtures.reachState(outline, ConnectionState.ACTIVE);
        long connectionId = Objects.requireNonNull(
                beans.getBean(ConnectionRepository.class).saveAndFlush(outline).getId());
        var documents = beans.getBean(OutlineDocumentRepository.class);
        var restored = new OutlineDocument();
        restored.setWorkspaceId(workspace.getId());
        restored.setConnectionId(connectionId);
        restored.setDocumentId(UUID.randomUUID().toString());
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
        long documentId =
                Objects.requireNonNull(documents.saveAndFlush(restored).getId());
        Path manifest = manifest(personFacts(
                administratorId,
                mapper.writeValueAsString(Map.of(
                        "identities",
                        List.of(new PersonDataRecovery.NativeIdentity("OUTLINE", server, erased, team)),
                        "externalCopiesRemoved",
                        false))));

        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing)) {
            context.refresh();
            assertThat(processing).isTrue();
        }

        long workspaceId = Objects.requireNonNull(workspace.getId());
        var outlineSources = beans.getBean(OutlineSources.class);
        OutlineDocument row = documents
                .findByWorkspaceIdAndIdForProjection(
                        workspaceId, outlineSources.findActive(workspaceId).getFirst(), documentId)
                .orElseThrow();
        assertThat(row.getCreatedBySubject()).isNull();
        assertThat(row.getCreatedByName()).isNull();
        assertThat(row.getUpdatedBySubject()).isNull();
        assertThat(row.getUpdatedByName()).isNull();
        assertThat(row.getCollaboratorSubjects()).containsExactly(colleague);
        assertThat(row.getTitle()).isEqualTo("Onboarding guide");
        assertThat(row.getSlug()).isEqualTo("onboarding-guide");
        assertThat(row.getBodyMarkdown()).isEqualTo("Clone the repository, then run the setup script.");
    }

    @Test
    void shouldKeepProcessingStoppedAndHidePrivateInputWhenAStoreFails(CapturedOutput output) throws Exception {
        var administrator = new Account("Recovery administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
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
                        "display_name='erased'",
                        0) {
                    @Override
                    public long erase(PersonDataSelection selection, PersonScope person) {
                        throw new IllegalStateException("private-display-name-canary");
                    }
                };
        var advisedService = advisedService(
                new PersonDataRegistry(List.of(new RecoveryStores(List.of(failing)))), List.of(), (kind, refs) -> {});
        Path manifest = manifest("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"administratorAccountId":%d,"facts":[
                 {"kind":"PERSON_ERASED","refs":{"accountId":%d,"identities":[],"externalCopiesRemoved":false}}]}
                """.formatted(administratorId, personId));
        var processing = new AtomicBoolean();
        try (var context = context(manifest, processing, advisedService)) {
            assertThatThrownBy(context::refresh).hasStackTraceContaining("ERASURE_INCOMPLETE");
            assertThat(processing).isFalse();
        }
        assertThat(jdbc.queryForObject(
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
    private PersonDataService advisedService(
            PersonDataRegistry registry, List<PersonEvidenceErasure> evidence, PrivacyJournal journal) {
        return advisedService(registry, evidence, journal, beans.getBean(PrivacyJournalShipping.class));
    }

    private PersonDataService advisedService(
            PersonDataRegistry registry,
            List<PersonEvidenceErasure> evidence,
            PrivacyJournal journal,
            PrivacyJournalShipping shipping) {
        var unadvised = new PersonDataService(
                new PersonDataScopeResolver(resolver, evidence, new OwnerScope(jdbc)),
                registry,
                beans.getBean(PersonDataRequestRepository.class),
                new PersonDataErasureHold(
                        new IdentityRestrictionService(
                                jdbc,
                                beans.getBeanProvider(PersonSourceIdentityContributor.class)
                                        .orderedStream()
                                        .toList(),
                                beans.getBean(PersonDataCopyFence.class),
                                journal),
                        beans.getBean(PersonDataWriteFence.class),
                        beans.getBean(PersonDataCopyFence.class),
                        beans.getBean(AdministratorWorkspaceHold.class)),
                beans.getBean(AccountDeletion.class),
                beans.getBean(PlatformTransactionManager.class),
                mapper,
                jdbc,
                beans.getBean(MeterRegistry.class),
                journal,
                shipping,
                replyDeletions);
        var initialized = beans.getAutowireCapableBeanFactory()
                .initializeBean(unadvised, "recoveryService" + System.identityHashCode(unadvised));
        return PersonDataService.class.cast(initialized);
    }

    @PersonDataStores({"recovery_growing_store", SlackReplyDeletion.STORE})
    private record ReplyStores(List<PersonDataContributor> contributors) implements PersonDataCatalog {}

    /** The reply store: one row for each of Hephaestus's replies that the erasure deletes, added after admission. */
    private static final class FrozenReplies implements PersonDataContributor {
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

        @Override
        public int getOrder() {
            return 1;
        }
    }

    @PersonDataStores({"recovery_growing_store"})
    private record GrowingStores(List<PersonDataContributor> contributors) implements PersonDataCatalog {}

    /**
     * A store whose rows a test adds after the admission. A row with a locator is a copy outside Hephaestus. While a test
     * marks a copy unresolved, the store refuses as a copy whose provider write nothing settled does.
     */
    private static final class GrowingStore implements PersonDataContributor {
        static final String UNRESOLVED_COPY = "Copy 1: unresolved provider write. Check its delivery.";
        static final String UNRESOLVED_REASON = "Copy 1 has an unresolved provider write.";

        private final List<PersonDataSelection.RowKey> rows = new CopyOnWriteArrayList<>();
        private final List<PersonDataSelection.RowKey> erased = new CopyOnWriteArrayList<>();
        private final AtomicBoolean unresolved = new AtomicBoolean();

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
            return new PersonDataSelection(rows);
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
        return advisedService(
                new PersonDataRegistry(List.of(new GrowingStores(List.of(store)))), List.of(), (kind, refs) -> {});
    }

    private StoppedErasure stoppedErasure(PersonDataService stopping, String state, @Nullable String failureCode) {
        var administrator = new Account("Recovery administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long person = account("Person whose erasure is " + state + " with " + failureCode);
        long provider = githubProvider();
        String subject = Long.toString(8_000_000 + person % 1_000_000);
        jdbc.update(
                "INSERT INTO identity(account_id,provider_id,provider_user_key,provider_team_id,linked_at,linked_via)"
                        + " VALUES (?,?,?,'',now(),'MANUAL')",
                person,
                provider,
                subject);
        UUID request =
                stopping.preview(administratorId, person, List.of()).request().getId();
        stopping.requestErasure(request, administratorId, false, false);
        jdbc.update(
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
        var request =
                jdbc.queryForMap("SELECT state, failure_code FROM person_data_request WHERE id = ?", stopped.request());
        assertThat(request.get("state")).isEqualTo(state);
        assertThat(request.get("failure_code")).isEqualTo(failureCode);
        var holder = jdbc.queryForList("""
                SELECT active_request_id FROM identity_restriction
                WHERE provider_id = ? AND provider_user_key = ? AND provider_team_id = '' AND kind = 'ERASED'
                """, UUID.class, stopped.provider(), stopped.subject());
        assertThat(holder).hasSize(1);
        if (holdsIdentity) assertThat(holder.getFirst()).isEqualTo(stopped.request());
        else assertThat(holder.getFirst()).isNull();
    }

    @PersonDataStores({"recovery_failing_store"})
    private record RecoveryStores(List<PersonDataContributor> contributors) implements PersonDataCatalog {}

    @PersonDataStores({"recovery_restart_account", "recovery_restart_later"})
    private record RestartStores(List<PersonDataContributor> contributors) implements PersonDataCatalog {}

    /** A version 6 manifest whose facts erase the given people, written as the journal writes their references. */
    private String personFacts(long administratorId, String... refs) {
        return """
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"administratorAccountId":%d,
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
                {"version":6,"restorePoint":"%s","noLaterFacts":true,"facts":[]}
                """.formatted(restorePoint));
    }

    private void clearRestore() {
        jdbc.update("UPDATE instance_settings SET restored_at = NULL, restore_point = NULL");
    }

    private Timestamp restoredAt() {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT restored_at FROM instance_settings WHERE id = 1", Timestamp.class));
    }

    private Path manifest(String content) throws Exception {
        return Files.writeString(directory.resolve("recovery.json"), content);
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
                        beans.getBean(PersonDataRequestRepository.class),
                        new RecoverySteps(
                                beans.getBean(RestoredDisconnects.class),
                                beans.getBean(RestoredWorkspacePurges.class),
                                beans.getBean(RestoredCollectionErasures.class),
                                new RestoredOwnerContent(
                                        jdbc,
                                        beans.getBean(RestoredMessageDeletions.class),
                                        beans.getBean(RestoredConversationDeletions.class),
                                        (owner, ids) -> {},
                                        beans.getBean(RestoredTeamWork.class),
                                        beans.getBean(RestoredTeamProjects.class)),
                                beans.getBean(RestoredSlackChannelErasures.class),
                                beans.getBean(RestoredSlackMessageChanges.class),
                                beans.getBean(RestoredAccounts.class),
                                beans.getBean(RestoredPersonalContextGrants.class),
                                new RecoveryPeople(
                                        resolver,
                                        beans.getBean(IdentityRestrictionService.class),
                                        beans.getBean(RestoredPeople.class))),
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
                                mapper),
                        new RestoredPersonErasures(
                                recoveryService,
                                beans.getBean(PersonDataRequestRepository.class),
                                jdbc,
                                beans.getBean(AccountDeletion.class),
                                new TransactionTemplate(beans.getBean(PlatformTransactionManager.class)),
                                beans.getBean(PersonDataScopeResolver.class),
                                beans.getBean(PersonDataRegistry.class),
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
