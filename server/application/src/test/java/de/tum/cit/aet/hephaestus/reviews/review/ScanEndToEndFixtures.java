package de.tum.cit.aet.hephaestus.reviews.review;

import static org.awaitility.Awaitility.await;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxGatewayProperties;
import de.tum.cit.aet.hephaestus.connections.provider.GitCredential;
import de.tum.cit.aet.hephaestus.connections.provider.GitCredentialFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.PracticeGuidance;
import de.tum.cit.aet.hephaestus.practices.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.ReviewOn;
import de.tum.cit.aet.hephaestus.practices.ReviewedBy;
import de.tum.cit.aet.hephaestus.practices.ScanDefinition;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.spi.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewedByKind;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanMembershipQueries;
import de.tum.cit.aet.hephaestus.reviews.review.setup.SetupReviewRequests;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanBudget;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanDriver;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanExportService;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanProperties;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanReportItemsService;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanService;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.ScanReportItemDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.ScanReportProblemDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueue;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewScanReuse;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewScanStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.spi.ScanExecutionSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.SetupReviewRequest;
import de.tum.cit.aet.hephaestus.testconfig.GitTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.OwnDoubles;
import de.tum.cit.aet.hephaestus.testconfig.OwnSpy;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCredentials;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackMode;
import io.fabric8.kubernetes.client.KubernetesClient;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import org.awaitility.core.ConditionTimeoutException;
import org.eclipse.jgit.api.Git;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Drives a repository scan from its request to its closed review, its report and its SARIF, with test doubles at two
 * boundaries only. The agent runtime is {@link ReviewSandboxStub}, which judges each file as {@link
 * ReviewSandboxStub#judgeFiles} says, behind the real gateway and a stub model provider. The SCM provider is a local
 * Git upstream: the mirror fetches from it instead of the provider's URL, with a stub credential. Everything between
 * them is the server's own path: the request, the pin, the planner, the scan driver, admission and the report.
 */
// The agent runtime without a cluster. Every class with these three annotations shares one application, and the lock on
// the replaced client keeps such classes apart, so one class at a time has the sandbox and the model provider.
@MockitoBean(name = "sandboxKubernetesClient", types = KubernetesClient.class, enforceOverride = true)
@Import({AgentRuntimeTestSupport.class, AgentRuntimeTestSupport.Sandbox.class})
@ContextConfiguration(initializers = AgentRuntimeTestSupport.Settings.class)
abstract class ScanEndToEndFixtures extends AbstractWorkspaceIntegrationTest {

    private static final ItemKind REPOSITORY = new ItemKind("scm.repository");

    /** The local upstream of each repository that a test created, by its id. A later test may scan it again. */
    private static final Map<Long, String> upstreams = new ConcurrentHashMap<>();

    /** A repository that a workspace monitors, on a local upstream at {@code source}, and the admin who scans it. */
    protected record Upstream(Workspace workspace, User admin, ItemRef repository, Path source, String commit) {}

    /** A scan that {@link ReviewService} started. */
    protected record Scan(long workspaceId, UUID id) {}

    @Autowired
    protected ReviewSandboxStub sandbox;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected ObjectMapper mapper;

    @OwnSpy
    private GitRepositoryManager mirrors;

    @OwnSpy
    private GitCredentials credentials;

    @Autowired
    private ReviewService reviewService;

    @Autowired
    private SetupReviewRequests setupReviews;

    @Autowired
    private ScanReportItemsService reports;

    @Autowired
    private ScanExportService exports;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    protected ApplicationContext beans;

    @Autowired
    private AgentRuntimeTestSupport runtime;

    @Autowired
    private ScanBudget budget;

    @Autowired
    private SandboxGatewayProperties gateway;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private ItemIndexService itemWriter;

    @Autowired
    private PracticeVersionService practiceVersions;

    @Autowired
    private PracticeRepository practices;

    /** The mirror of a repository that a test created fetches from its local upstream, with a stub credential. */
    @BeforeEach
    void fetchFromTheLocalUpstream() {
        runtime.reset();
        GitCredential nothing = GitCredentialFixtures.NOTHING;
        doReturn(Optional.of(nothing)).when(credentials).find(anyLong(), any(), anyString());
        doAnswer(call -> {
                    String upstream = upstream(call.getArgument(0), call.getArgument(1));
                    if (upstream == null) return OwnDoubles.real(call);
                    mirrors.ensureRepository(call.getArgument(0), upstream, call.getArgument(2));
                    return null;
                })
                .when(mirrors)
                .ensureRepository(any(), anyString(), any());
        doAnswer(call -> {
                    String upstream = upstream(call.getArgument(0), call.getArgument(1));
                    if (upstream == null) return OwnDoubles.real(call);
                    mirrors.ensureRepository(call.getArgument(0), upstream, call.getArgument(2), call.getArgument(3));
                    return null;
                })
                .when(mirrors)
                .ensureRepository(any(), anyString(), any(), any());
    }

    @AfterEach
    void clearContext() {
        WorkspaceContextHolder.clearContext();
    }

    /** The upstream to fetch instead, or null when the call already fetches it or names no repository of a test. */
    private @Nullable String upstream(RepositoryKey key, String cloneUrl) {
        String upstream = upstreams.get(key.repositoryId());
        return upstream == null || upstream.equals(cloneUrl) ? null : upstream;
    }

    /**
     * A workspace with a priced review model, monitoring a GitHub repository whose default branch holds {@code files}
     * (path to content) at one commit.
     */
    protected Upstream upstream(Map<String, String> files) throws Exception {
        var github = ensureGitHubProvider();
        String slug = "scan-end-to-end-" + System.nanoTime();
        User admin = persistUser(slug + "-admin");
        Workspace workspace = createWorkspace(slug, "Scan end to end", slug + "-org", AccountType.ORG, admin);
        workspace.getFeatures().setPracticesEnabled(true);
        workspace = workspaces.saveAndFlush(workspace);
        ensureMembership(workspace, admin, Membership.WorkspaceRole.ADMIN);
        connectActivitySource(workspace, github);
        runtime.bindReviewModel(workspace);

        var repository = new Repository();
        repository.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        repository.setProviderId(Objects.requireNonNull(github.getId()));
        repository.setName("scanned");
        repository.setNameWithOwner(workspace.getAccountLogin() + "/scanned");
        repository.setHtmlUrl(github.getServerUrl() + "/" + repository.getNameWithOwner());
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository = repositories.saveAndFlush(repository);
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId()));
        // A sync confirmed the repository public now, so its scans export (PublicRepositoryVisibility).
        jdbc.update(
                "UPDATE repository_to_monitor SET repository_visibility_confirmed_at=now(), public_observation_at=now()"
                        + " WHERE workspace_id=? AND name_with_owner=?",
                workspace.getId(),
                repository.getNameWithOwner());

        Path source = Files.createDirectories(AgentRuntimeTestSupport.ROOT.resolve("upstream-" + repository.getId()));
        String commit;
        try (var git = Git.init()
                .setInitialBranch("main")
                .setDirectory(source.toFile())
                .call()) {
            GitTestFixtures.disableSigning(git.getRepository());
            commit = commit(git, files);
        }
        upstreams.put(repository.getId(), source.toUri().toString());
        ItemRef item =
                itemWriter.upsert(new ItemRegistration(workspace.getId(), REPOSITORY, repository.getId(), null, null));
        return new Upstream(workspace, admin, item, source, commit);
    }

    /** Pushes {@code files} (path to content) to the default branch as one commit, which a later scan pins. */
    protected String push(Upstream upstream, Map<String, String> files) throws Exception {
        try (var git = Git.open(upstream.source().toFile())) {
            GitTestFixtures.disableSigning(git.getRepository());
            return commit(git, files);
        }
    }

    private static String commit(Git git, Map<String, String> files) throws Exception {
        Path source = git.getRepository().getWorkTree().toPath();
        for (var file : files.entrySet()) {
            Path path = source.resolve(file.getKey());
            Files.createDirectories(path.getParent());
            Files.writeString(path, file.getValue());
        }
        git.add().addFilepattern(".").call();
        return git.commit()
                .setSign(false)
                .setMessage("The scanned files")
                .setAuthor("Test", "test@example.com")
                .setCommitter("Test", "test@example.com")
                .call()
                .name();
    }

    /** A file-scope practice that scans the files that {@code include} matches and {@code exclude} does not. */
    protected Practice practice(Workspace workspace, String slug, List<String> include, List<String> exclude) {
        var reads = new PracticeReads(
                "3.1.0", List.of(new PracticeReadSource(new SourceKind("scm.repository.tree"), ReadNeed.COMPLETE)));
        var definition = new PracticeDefinition(
                "Keep each file clear",
                new ReviewOn(List.of(), Map.of()),
                null,
                null,
                reads,
                new ReviewedBy(ReviewedByKind.HEPHAESTUS, null, List.of()),
                "Each selected file clearly expresses its purpose.",
                null,
                new ScanDefinition(new ItemKind("scm.file"), include, exclude, List.of("**/*"), reads),
                false,
                new PracticeGuidance(null, null, null, null, null),
                null);
        Practice practice = practiceVersions.create(
                new PracticeVersionService.NewPractice(workspace.getId(), slug, REPOSITORY, definition, null, 0, null));
        practice.setFeedbackMode(FeedbackMode.OFF);
        return practices.saveAndFlush(practice);
    }

    /**
     * A practice of the repository itself, which a scan reviews once, on the repository at the scanned commit. It reads
     * the repository's tree.
     */
    protected Practice repositoryPractice(Workspace workspace, String slug) {
        var reads = new PracticeReads(
                "3.1.0", List.of(new PracticeReadSource(new SourceKind("scm.repository.tree"), ReadNeed.COMPLETE)));
        var definition = new PracticeDefinition(
                "State how a change merges",
                new ReviewOn(List.of(), Map.of()),
                null,
                null,
                reads,
                new ReviewedBy(ReviewedByKind.HEPHAESTUS, null, List.of()),
                "The repository states the rule that a change must pass before it merges.",
                null,
                null,
                false,
                new PracticeGuidance(null, null, null, null, null),
                null);
        Practice practice = practiceVersions.create(
                new PracticeVersionService.NewPractice(workspace.getId(), slug, REPOSITORY, definition, null, 0, null));
        practice.setFeedbackMode(FeedbackMode.OFF);
        return practices.saveAndFlush(practice);
    }

    /**
     * Requests a scan of the default branch as an admin does: of the {@code selected} practices, or of
     * every scan practice when none is selected. Without {@code reuse} the sandbox judges every file again.
     */
    protected Scan scan(Upstream upstream, boolean reuse, Practice... selected) {
        return scan(upstream, reuse, new BigDecimal("10"), selected);
    }

    /** As {@link #scan(Upstream, boolean, Practice...)}, with the budget {@code budgetUsd}. */
    protected Scan scan(Upstream upstream, boolean reuse, BigDecimal budgetUsd, Practice... selected) {
        long workspace = upstream.workspace().getId();
        var id = reviewService.request(ReviewRequest.builder()
                .workspaceId(workspace)
                .itemId(upstream.repository().itemId())
                .kind(ReviewKind.SCAN)
                .origin(ReviewOrigin.REQUEST)
                .requestedById(accountId(upstream.admin()))
                .budgetUsd(budgetUsd)
                .requestKey(UUID.randomUUID())
                .requestDigest("a".repeat(64))
                .practiceIds(Arrays.stream(selected).map(Practice::getId).toList())
                .reuse(reuse)
                .build());
        return new Scan(workspace, id);
    }

    /**
     * A review setup of {@code workspace} for items of {@code itemKind}, read by {@code audience}, that selects {@code
     * selected}. The rows are written with SQL, because nothing writes setups yet.
     */
    protected UUID setup(
            Workspace workspace,
            String itemKind,
            String audience,
            @Nullable BigDecimal budgetUsd,
            Practice... selected) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO review_setup(id, workspace_id, name, item_kind, audience, evidence_slots, budget_usd,"
                        + " enabled, created_at) VALUES (?, ?, 'Repository check', ?, ?, '[]'::jsonb, ?, true, now())",
                id,
                workspace.getId(),
                itemKind,
                audience,
                budgetUsd);
        for (Practice practice : selected)
            jdbc.update(
                    "INSERT INTO review_setup_practice(setup_id, practice_id, workspace_id) VALUES (?, ?, ?)",
                    id,
                    practice.getId(),
                    workspace.getId());
        return id;
    }

    /** Starts a review through {@link SetupReviewRequests}, as a request through the setup does. */
    protected Scan review(SetupReviewRequest request) {
        return new Scan(request.workspaceId(), setupReviews.request(request));
    }

    /**
     * A budget that admits one file of one practice and no more: what the scan driver reserves before it queues a file
     * ({@link ScanBudget#permits}), rounded up to the 4 decimals a budget holds. Each stub model call then reports
     * 1,000 prompt tokens, which cost 0.0001 at the review price, so the first file spends more than the rounding left.
     */
    protected BigDecimal oneFileBudget() {
        runtime.reportPromptTokens(1_000);
        long calls = budget.callCap(1);
        long input = Math.min(AgentRuntimeTestSupport.CONTEXT_WINDOW, gateway.maxRequestBytes());
        return AgentRuntimeTestSupport.PRICE
                .reservation(calls * input, calls * AgentRuntimeTestSupport.MAX_OUTPUT_TOKENS)
                .orElseThrow()
                .add(BigDecimal.valueOf(calls).movePointLeft(6))
                .setScale(4, RoundingMode.UP);
    }

    /**
     * Runs each pass that a scheduler runs outside the test profile until the scan closes: the driver enumerates and
     * queues the next file, the dispatcher starts a sandbox, the sandbox measures, and completion admits its results.
     * Each file's job also queues a composition on the sandbox's subject, which {@link
     * AgentRuntimeTestSupport#composeQueued} runs first.
     *
     * @return the closed review's status and stop reason
     */
    protected Map<String, @Nullable Object> awaitClosed(Scan scan) {
        var driver = driverOf(scan);
        try {
            await().atMost(Duration.ofMinutes(2)).until(() -> {
                driver.tick();
                // A sandbox whose scan just closed would wait out its pull of a next run (AgentNextWaits).
                if (closed(scan)) return true;
                runtime.dispatch(scan.workspaceId());
                runtime.composeQueued(scan.id());
                // A sandbox that asks while no file is due waits out its pull too.
                if (due(scan)) sandbox.drive(scan.id());
                runtime.composeQueued(scan.id());
                runtime.complete(scan.workspaceId());
                return closed(scan);
            });
        } catch (ConditionTimeoutException timeout) {
            throw new AssertionError("The scan did not close: " + state(scan) + " " + sandbox.calls, timeout);
        }
        return status(scan);
    }

    /**
     * The scan driver of this scan. A pass of the server's driver stops at an open scan that it cannot close, and other
     * tests leave scans that no request made.
     */
    private ScanDriver driverOf(Scan scan) {
        var scans = beans.getBean(ReviewScanStore.class);
        var own = mock(ReviewScanStore.class, delegatesTo(scans));
        var template = new TransactionTemplate(transactions);
        doAnswer(_ -> {
                    if (closed(scan)) return List.of();
                    ScanExecutionSnapshot open = template.execute(status -> scans.lock(scan.workspaceId(), scan.id()));
                    return List.of(Objects.requireNonNull(open));
                })
                .when(own)
                .active(anyInt());
        return new ScanDriver(
                own,
                beans.getBean(ReviewScanReuse.class),
                reviewService,
                beans.getBean(ReviewStart.class),
                beans.getBean(ScanService.class),
                budget,
                beans.getBean(ReviewQueue.class),
                beans.getBean(ReviewJobRepository.class),
                beans.getBean(ReviewJobLifecycleService.class),
                template,
                beans.getBean(ScanProperties.class),
                beans.getBean(Clock.class));
    }

    private boolean due(Scan scan) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT FROM agent_run r JOIN review_job j ON j.run_id = r.id WHERE j.review_id = ?"
                        + " AND r.kind = 'REVIEW' AND r.state = 'QUEUED' AND r.available_at <= clock_timestamp())",
                Boolean.class,
                scan.id()));
    }

    private boolean closed(Scan scan) {
        return !List.of("QUEUED", "RUNNING").contains(status(scan).get("status"));
    }

    private Map<String, @Nullable Object> status(Scan scan) {
        return jdbc.queryForMap(
                "SELECT status, stop_reason FROM review WHERE id = ? AND workspace_id = ?",
                scan.id(),
                scan.workspaceId());
    }

    private String state(Scan scan) {
        return jdbc.queryForList(
                        "SELECT status, processing_status, exit_code, error_message FROM review_job"
                                + " WHERE review_id = ? ORDER BY id",
                        scan.id())
                .toString();
    }

    /** The review that the closed scan's frozen report compares with, or null when it has no baseline. */
    protected @Nullable UUID baseline(Scan scan) {
        String baseline = jdbc.queryForObject(
                "SELECT report->>'baselineScanId' FROM review WHERE id = ? AND workspace_id = ?",
                String.class,
                scan.id(),
                scan.workspaceId());
        return baseline == null ? null : UUID.fromString(baseline);
    }

    /** The report's items, in report order. */
    protected List<ScanReportItemDTO> items(Scan scan) {
        return reports.items(
                        scan.workspaceId(),
                        scan.id(),
                        null,
                        200,
                        new ScanMembershipQueries.ItemFilter(null, null, null, null, null))
                .content();
    }

    /** The report's open problems, in report order. */
    protected List<ScanReportProblemDTO> problems(Scan scan) {
        return problems(scan, true);
    }

    /** The report's problems, in report order: the open ones, or with {@code openOnly} false also the absent ones. */
    protected List<ScanReportProblemDTO> problems(Scan scan, boolean openOnly) {
        return reports.problems(
                        scan.workspaceId(),
                        scan.id(),
                        null,
                        200,
                        new ScanMembershipQueries.ProblemFilter(null, null, null, null, openOnly))
                .content();
    }

    /**
     * Adds {@code count} files to the closed {@code scan}, each a copy of the scanned file at {@code path} with its own
     * path, pair and result, and with the file's one problem {@code problems} times. The copies keep the job of the
     * original, so they rest on the same custody. No scan driver runs for them.
     */
    protected void copyJudgedFile(Scan scan, String path, int count, int problems) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            // The guards of a review's rows admit a result from its running job only.
            jdbc.execute("SET LOCAL session_replication_role=replica");
            // One statement, because the application role may not create a temporary table for the new ids.
            jdbc.update("""
                    WITH copied AS MATERIALIZED (
                      SELECT m.workspace_id, m.review_id, m.item_id AS source_item, m.result_id AS source_result,
                        i.path AS source_path, nextval(pg_get_serial_sequence('item', 'id')) AS item_id,
                        gen_random_uuid() AS result_id, 'copies/' || lpad(g::text, 5, '0') || '.java' AS path
                      FROM review_item m JOIN item i ON i.id = m.item_id AND i.workspace_id = m.workspace_id
                      CROSS JOIN generate_series(1, ?) g
                      WHERE m.workspace_id = ? AND m.review_id = ? AND i.path = ?
                    ), items AS (
                      INSERT INTO item SELECT n.* FROM copied c
                      JOIN item i ON i.id = c.source_item AND i.workspace_id = c.workspace_id
                      CROSS JOIN LATERAL jsonb_populate_record(i, jsonb_build_object('id', c.item_id, 'path', c.path)) n
                    ), results AS (
                      INSERT INTO result SELECT n.* FROM copied c
                      JOIN result r ON r.id = c.source_result AND r.workspace_id = c.workspace_id
                      CROSS JOIN LATERAL jsonb_populate_record(r, jsonb_build_object('id', c.result_id,
                        'item_id', c.item_id, 'evidence', replace(r.evidence::text, c.source_path, c.path)::jsonb)) n
                    ), problems AS (
                      INSERT INTO problem SELECT n.* FROM copied c
                      JOIN problem p ON p.result_id = c.source_result AND p.workspace_id = c.workspace_id
                      CROSS JOIN generate_series(0, ? - 1) g
                      CROSS JOIN LATERAL jsonb_populate_record(p, jsonb_build_object('id', gen_random_uuid(),
                        'result_id', c.result_id, 'position', g, 'key', p.key || '-' || g,
                        'citations', replace(p.citations::text, c.source_path, c.path)::jsonb)) n
                    )
                    INSERT INTO review_item SELECT n.* FROM copied c
                    JOIN review_item m ON m.review_id = c.review_id AND m.item_id = c.source_item
                      AND m.workspace_id = c.workspace_id
                    CROSS JOIN LATERAL jsonb_populate_record(m,
                      jsonb_build_object('item_id', c.item_id, 'result_id', c.result_id)) n
                    """, count, scan.workspaceId(), scan.id(), path, problems);
        });
        // Only the owner of a table may analyze it.
        PostgreSQLTestContainer.ownerJdbc().execute("ANALYZE item, result, problem, review_item");
    }

    /** The scan's SARIF as the export writes it. */
    protected byte[] rawSarif(Scan scan) {
        return exports.sarif(scan.workspaceId(), scan.id());
    }

    /**
     * The scan's SARIF with exactly the ids that differ between two reviews of the same commit replaced: the scan, each
     * problem and result, the baseline, and each baseline state. Two scans whose findings agree read the same.
     */
    protected String sarif(Scan scan) {
        var sarif = (ObjectNode) mapper.readTree(rawSarif(scan));
        for (var run : sarif.path("runs")) {
            var facts = run.path("properties").path("hephaestus");
            if (facts instanceof ObjectNode hephaestus && hephaestus.has("reviewId"))
                hephaestus.put("reviewId", "reviewId");
            if (run instanceof ObjectNode node && node.has("baselineGuid")) node.put("baselineGuid", "baselineGuid");
            for (var result : run.path("results")) {
                if (result instanceof ObjectNode node && node.has("baselineState"))
                    node.put("baselineState", "baselineState");
                if (result.path("properties") instanceof ObjectNode properties) {
                    if (properties.has("problemId")) properties.put("problemId", "problemId");
                    if (properties.has("resultId")) properties.put("resultId", "resultId");
                }
            }
        }
        return mapper.writeValueAsString(sarif);
    }
}
