package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.ai.models.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.context.entities.items.item.Item;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Answer;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.TogetherCalls;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalSessionOperations;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.StoredChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Outcome;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.About;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckEvidence;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.InapplicabilityWarrant;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.IntroducedBasis;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.disputes.CheckMarkRepository;
import de.tum.cit.aet.hephaestus.reviews.disputes.model.CheckMark;
import de.tum.cit.aet.hephaestus.reviews.evidence.admission.CitationVerification;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.model.Finding;
import de.tum.cit.aet.hephaestus.reviews.findings.spi.AdmittedCheckSnapshot;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemCustody;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewEngineBuild;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.testconfig.AnswerRows;
import de.tum.cit.aet.hephaestus.testconfig.BoardAnswerRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

@TestComponent
@RequiredArgsConstructor
public class ReviewIntegrationData {
    /** The Workflow that an open review of the fixture still has to answer. */
    public static final String WORKFLOW = "reviewed-work";

    private final WorkspaceRepository workspaces;
    private final AccountRepository accounts;
    private final MembershipRepository memberships;
    private final ItemRepository items;
    private final ItemIndexService index;
    private final ReviewRepository reviews;
    private final ReviewPracticeRepository assignments;
    private final ReviewItemRepository reviewItems;
    private final StoredChecks stored;
    private final CheckMarkRepository marks;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbcTemplate;

    private final JsonMapper json;
    private final ProductItemQuery productItems;
    private final OwnerScope owners;
    private final ReviewItemCustody custodies;
    private final ItemPlans plans;
    private final ItemSends sends;

    private final FindingRepository findings;
    private final PublishedCriteria published;

    private final FixtureSql fixtureSql;

    /** A completed review with an answer and a Finding that each quote the work. */
    @Transactional
    public Review answered(Scenario scenario, Instant at, ReviewAudience audience) {
        return answered(scenario, at, at, audience, Outcome.NOT_MET, List.of(scenario.practice()));
    }

    @Transactional
    public Review answered(
            Scenario scenario,
            Instant orderedAt,
            Instant at,
            ReviewAudience audience,
            Outcome outcome,
            List<LearningEntries.Entry> practices) {
        long person = Objects.requireNonNull(scenario.account().getId());
        var review = activeReview(
                scenario,
                person,
                ReviewStatus.RUNNING,
                orderedAt,
                person,
                ReviewKind.ITEM,
                audience == ReviewAudience.BOARD
                        ? ReviewVersionKind.SUBMITTED_VERSION
                        : ReviewVersionKind.ITEM_REVISION,
                audience);
        AnswerRows.store(
                jdbc,
                review.getWorkspaceId(),
                review.getId(),
                review.getItemId(),
                Objects.requireNonNull(review.getItemVersion()),
                new AnswerRows.Said(
                        BoardAnswerRows.answerOf(review.getId()),
                        BoardAnswerRows.findingOf(review.getId()),
                        BoardAnswerRows.findingVersionOf(review.getId()),
                        List.of(person),
                        outcome,
                        practices),
                "comment",
                "1",
                outcome == Outcome.MET ? "Each task names a person." : "A recorded problem",
                at);
        review.setAdmittedAt(at);
        review.end(ReviewStatus.COMPLETE, null, at);
        return reviews.saveAndFlush(review);
    }

    public void removeComment(Review review, UUID version) {
        plans.removed(review.getWorkspaceId(), review.getItemId(), List.of("comment:" + version));
    }

    /** The personal session claims its Finding and confirms a message available on its timeline. */
    public ArrayNode answer(
            long ws,
            long author,
            long item,
            EntryKey entry,
            String words,
            TogetherCalls together,
            PersonalSessionOperations sessions) {
        var personal = Sessions.personal(ws, author);
        var take = json.createObjectNode()
                .put("item", Long.toString(item))
                .put("personal", personal)
                .put("token", "answer")
                .put("asked", true);
        take.putArray("entries").add(entry.text());
        var taken = together.call(ws, personal, "take", "take-1", take, null);
        if (taken.required("evidence").size() != 1) throw new IllegalStateException("Expected one Finding.");
        UUID receipt = UUID.randomUUID();
        var spoken = json.createObjectNode()
                .put("item", Long.toString(item))
                .put("personal", personal)
                .put("token", "answer")
                .put("outcome", "said")
                .put("text", words)
                .put("receipt", receipt.toString());
        together.call(ws, personal, "spoken", "spoken-1", spoken, null);
        var query = json.createObjectNode().put("op", "timeline").put("section", "entries");
        query.putArray("ids").add(receipt.toString());
        var transcript = json.createObjectNode();
        var entries = transcript.putArray("entries");
        entries.addObject()
                .put("id", receipt.toString())
                .put("kind", "ANSWER")
                .put("surface", "APP")
                .put("text", words)
                .put("createdAt", Instant.now().toString())
                .put("deleted", false);
        Mockito.when(sessions.inspect(ws, author, query)).thenReturn(transcript);
        return entries;
    }

    /** A shared receipt for the Finding already stored by BoardAnswerRows on the requester's work. */
    public UUID commentAt(Review review, Instant at) {
        long ws = review.getWorkspaceId();
        long item = review.getItemId();
        UUID id = review.getId();
        String person = Objects.requireNonNull(review.getRequestedById()).toString();
        UUID finding = BoardAnswerRows.findingOf(id);
        UUID version = BoardAnswerRows.findingVersionOf(id);
        long seen = plans.reviewCompleted(
                ws,
                item,
                id,
                "review:" + id + ":" + version,
                Objects.requireNonNull(review.getItemVersion()),
                List.of(new ItemPlans.Update(
                        finding,
                        version,
                        ItemPlans.Became.SAID,
                        "MAJOR",
                        List.of(ItemPlans.Told.onWork(person)),
                        List.of(),
                        List.of())));
        deliver(sends, ws, item, seen, new EntryKey(finding, person, Place.WORK), version, "comment:" + version);
        fixtureSql.write(rows -> {
            owners.keepWorkspaceJob(ws);
            int delivered = rows.update("""
                UPDATE feedback_delivery SET delivered_at=?
                WHERE workspace_id=? AND finding_version_id=? AND place='WORK' AND state='SAID'
                """, Timestamp.from(at), ws, version);
            if (delivered != 1) throw new IllegalStateException("Expected one shared receipt.");
        });
        return version;
    }

    public UUID commentAt(ReviewCheck check, Instant at) {
        long ws = check.getWorkspaceId();
        var finding = findings.findSeen(ws, List.of(check.getId())).getFirst();
        comment(check, finding);
        dateComment(ws, finding.getId(), at);
        return finding.getId();
    }

    /** This person disputes the answer of a check. */
    public void disputeAnswer(long ws, UUID check, long person) {
        WorkFixtures.inWorkspace(
                ws,
                () -> jdbc.sql("""
                INSERT INTO reviews.dispute(id,workspace_id,check_id,about,created_by_id)
                VALUES (gen_random_uuid(),:ws,:check,'ANSWER',:person)
                """)
                        .param("ws", ws)
                        .param("check", check)
                        .param("person", person)
                        .update());
    }

    /** This person disputes a Finding in this version. */
    public void disputeFinding(long ws, UUID version, long person, String reason, Instant at) {
        WorkFixtures.inWorkspace(
                ws,
                () -> jdbc.sql("""
                INSERT INTO reviews.dispute(id,workspace_id,finding_version_id,about,reason,created_by_id,created_at)
                VALUES (gen_random_uuid(),:ws,:version,'CLAIM',:reason,:person,:at)
                """)
                        .param("ws", ws)
                        .param("version", version)
                        .param("reason", reason)
                        .param("person", person)
                        .param("at", Timestamp.from(at))
                        .update());
    }

    /** An admin keeps what this person disputed. */
    public void keepDisputed(long ws, long person) {
        int kept = WorkFixtures.inWorkspace(
                ws, () -> jdbc.sql("""
                UPDATE reviews.dispute SET decision='STANDS',decision_reason='It is right.',decided_at=clock_timestamp()
                WHERE workspace_id=:ws AND created_by_id=:person
                """).param("ws", ws).param("person", person).update());
        if (kept == 0) throw new IllegalStateException("This person disputed nothing.");
    }

    public void dateComment(long ws, UUID finding, Instant at) {
        fixtureSql.write(rows -> {
            owners.keepWorkspaceJob(ws);
            findings.flush();
            int delivered = rows.update("""
                UPDATE feedback_delivery SET delivered_at=?
                WHERE workspace_id=? AND finding_version_id=? AND place='WORK' AND state='SAID'
                """, Timestamp.from(at), ws, finding);
            if (delivered != 1) throw new IllegalStateException("Expected one shared receipt.");
        });
    }

    public void removeComment(ReviewCheck check, UUID finding) {
        plans.removed(check.getWorkspaceId(), check.getItemId(), List.of("comment:" + finding));
    }

    /**
     * Stores what the check found as the Findings of a run are stored, and plans to tell these people. Its version has
     * the id of the old Finding and its answer the id of the old check, so both readers name them with one id.
     */
    public long found(ReviewCheck check, Finding finding, ItemPlans.Told... people) {
        fixtureSql.write(_ -> {
            owners.keepWorkspaceJob(check.getWorkspaceId());
            findings.flush();
        });
        long seen = found(
                fixtureSql,
                plans,
                check.getWorkspaceId(),
                check.getItemId(),
                check.getReviewId(),
                Objects.requireNonNull(check.getRevision()),
                finding.requireProblemId(),
                finding.getId(),
                answer(check),
                check.getRecordedAt(),
                people);
        basedOnPractice(check, finding.getId());
        quotesWriters(check, finding.getId());
        return seen;
    }

    /** The second Finding of a check has an answer of its own. */
    private UUID answer(ReviewCheck check) {
        return fixtureSql.read(rows -> {
            owners.keepWorkspaceJob(check.getWorkspaceId());
            int stored = JdbcClient.create(rows)
                    .sql("SELECT count(*) FROM reviews.review_check WHERE id=:id")
                    .param("id", check.getId())
                    .query(Integer.class)
                    .single();
            return stored == 0 ? check.getId() : UUID.randomUUID();
        });
    }

    /** The evidence of the Finding names the people whose words the check copied. */
    private void quotesWriters(ReviewCheck check, UUID version) {
        long ws = check.getWorkspaceId();
        fixtureSql.write(rows -> {
            owners.keepWorkspaceJob(ws);
            JdbcClient.create(rows)
                    .sql("""
                    INSERT INTO reviews.evidence_person(workspace_id,evidence_id,provider_user_id)
                    SELECT DISTINCT e.workspace_id,e.id,u.id FROM reviews.evidence e
                    JOIN public.review_item_copied_identity c ON c.workspace_id=e.workspace_id AND c.review_id=:review
                      AND c.practice_id=:practice AND c.item_id=e.item_id AND NOT c.only_named
                    JOIN public.provider_user u ON u.server_id=c.server_id AND u.provider_user_key=c.subject
                    WHERE e.workspace_id=:ws AND e.finding_version_id=:version
                    """)
                    .param("ws", ws)
                    .param("review", check.getReviewId())
                    .param("practice", check.getPracticeId())
                    .param("version", version)
                    .update();
        });
    }

    /** The Finding keeps the version of the practice that the answer names. */
    private void basedOnPractice(ReviewCheck check, UUID version) {
        long ws = check.getWorkspaceId();
        fixtureSql.write(rows -> {
            owners.keepWorkspaceJob(ws);
            var jdbc = JdbcClient.create(rows);
            jdbc.sql("""
                    INSERT INTO reviews.finding_basis(workspace_id,finding_version_id,ordinal,learning_entry_id,
                        learning_entry_version_id)
                    VALUES (:ws,:version,0,:practice,:words)
                    """)
                    .param("ws", ws)
                    .param("version", version)
                    .param("practice", check.getPracticeId())
                    .param("words", Objects.requireNonNull(check.getPracticeVersionId()))
                    .update();
        });
    }

    private static long found(
            FixtureSql sql,
            ItemPlans plans,
            long ws,
            long item,
            UUID review,
            String revision,
            UUID problem,
            UUID version,
            UUID answer,
            Instant at,
            ItemPlans.Told... people) {
        sql.write(rows -> AnswerRows.store(
                JdbcClient.create(rows),
                ws,
                review,
                item,
                revision,
                new AnswerRows.Said(
                        answer,
                        problem,
                        version,
                        Arrays.stream(people)
                                // Somebody who cannot sign in has a prefix before the number of the account.
                                .map(told -> Long.valueOf(
                                        told.person().substring(told.person().indexOf(':') + 1)))
                                .toList()),
                "comment",
                "1",
                "A recorded problem",
                at));
        return plans.reviewCompleted(
                ws,
                item,
                review,
                "review:" + review + ":" + version,
                revision,
                List.of(new ItemPlans.Update(
                        problem, version, ItemPlans.Became.SAID, "MAJOR", List.of(people), List.of(), List.of())));
    }

    /** A shared session claims the Finding, then the provider confirms the comment. */
    public void comment(ReviewCheck check, Finding finding) {
        var person = Objects.requireNonNull(check.getAboutAccountId()).toString();
        long seen = found(check, finding, ItemPlans.Told.onWork(person));
        tell(
                fixtureSql,
                sends,
                check.getWorkspaceId(),
                check.getItemId(),
                seen,
                new EntryKey(finding.requireProblemId(), person, Place.WORK),
                finding.getId(),
                "comment:" + finding.getId());
    }

    public static void comment(
            FixtureSql sql,
            ItemPlans plans,
            ItemSends sends,
            long ws,
            long item,
            UUID review,
            String revision,
            String person,
            UUID problem,
            UUID finding,
            String receipt) {
        long seen = found(
                sql,
                plans,
                ws,
                item,
                review,
                revision,
                problem,
                finding,
                UUID.randomUUID(),
                Instant.now(),
                ItemPlans.Told.onWork(person));
        tell(sql, sends, ws, item, seen, new EntryKey(problem, person, Place.WORK), finding, receipt);
    }

    private static void tell(
            FixtureSql sql,
            ItemSends sends,
            long ws,
            long item,
            long seen,
            EntryKey entry,
            UUID finding,
            String receipt) {
        deliver(sends, ws, item, seen, entry, finding, receipt);
        // The lists of staff still read the old Findings.
        sql.write(rows -> {
            var jdbc = JdbcClient.create(rows);
            AnswerRows.inWorkspace(
                    jdbc,
                    ws,
                    () -> jdbc.sql("""
                    UPDATE feedback_delivery SET finding_id=finding_version_id
                    WHERE workspace_id=:ws AND finding_version_id=:finding
                    """)
                            .param("ws", ws)
                            .param("finding", finding)
                            .update());
        });
    }

    private static void deliver(
            ItemSends sends, long ws, long item, long seen, EntryKey entry, UUID finding, String receipt) {
        var words = "Check this branch before the next release.";
        var key = "comment:" + finding;
        var send = new ItemSends.Send(
                key,
                Sessions.shared(item),
                Intent.Kind.TELL,
                List.of(entry),
                List.of(),
                seen,
                words,
                List.of(),
                Map.of(entry, words),
                Set.of());
        if (!(sends.send(ws, item, send, Map.of(entry, finding)) instanceof Answer.Done<?>))
            throw new IllegalStateException("The shared session could not claim the Finding");
        sends.receipt(ws, item, key, receipt, List.of());
    }

    public record Scenario(
            Workspace workspace,
            Account account,
            LearningEntries.Entry practice,
            Item item,
            @Nullable AboutRole role) {
        public Scenario(Workspace workspace, Account account, LearningEntries.Entry practice, Item item) {
            this(workspace, account, practice, item, AboutRole.AUTHOR);
        }
    }

    /** A personal request receipt before any checks exist. */
    @Transactional
    public Review requestedReview(Scenario target, ReviewStatus status, long requester) {
        var at = Instant.now();
        return reviews.saveAndFlush(Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(target.workspace().getId())
                .itemId(target.item().getId())
                .itemKind(target.item().getKind().value())
                .kind(ReviewKind.ITEM)
                .origin(ReviewOrigin.REQUEST)
                .versionKind(ReviewVersionKind.ITEM_REVISION)
                .audience(ReviewAudience.PERSONAL)
                .requestedById(requester)
                .status(status)
                .orderedAt(at)
                .createdAt(at)
                .admittedAt(status == ReviewStatus.QUEUED ? null : at)
                .completedAt(status.isTerminal() ? at : null)
                .stopReason(
                        switch (status) {
                            case PARTIAL -> ReviewStopReason.CHECK_WITHHELD;
                            case FAILED -> ReviewStopReason.EXECUTION_FAILED;
                            case CANCELLED -> ReviewStopReason.CANCELLED_BY_ADMIN;
                            default -> null;
                        })
                .build());
    }

    @Transactional
    public Scenario scenario() {
        return scenario(new ItemKind(ItemKind.GITHUB_PULL_REQUEST));
    }

    @Transactional
    public Scenario scenario(ItemKind kind) {
        return scenario(
                kind,
                ThreadLocalRandom.current().nextLong(1000000000000L, Long.MAX_VALUE),
                "s5-practice-" + UUID.randomUUID().toString().substring(0, 8));
    }

    /** A new workspace with a practice of the same slug on the same provider work: only the workspace differs. */
    @Transactional
    public Scenario inAnotherWorkspace(Scenario s) {
        return scenario(
                s.item().getKind(),
                Long.parseLong(Objects.requireNonNull(s.item().getNativeId())),
                s.practice().key());
    }

    private Scenario scenario(ItemKind kind, long nativeId, String practiceSlug) {
        var workspace = WorkspaceTestFixtures.activeWorkspace("s5-" + UUID.randomUUID());
        workspace.getFeatures().setPracticesEnabled(true);
        WorkspaceTestFixtures.saveWithSettingsInTransaction(workspaces, jdbcTemplate, workspace);
        var account = accounts.saveAndFlush(new Account("S5 developer"));
        var membership = new Membership();
        membership.setId(new Membership.Id(workspace.getId(), account.getId()));
        membership.setWorkspace(workspace);
        membership.setRole(Membership.WorkspaceRole.OWNER);
        memberships.saveAndFlush(membership);
        var item = select(workspace.getId(), kind, nativeId, null, null);
        published.practice(
                workspace.getId(), practiceSlug, "Describe the change", "Explain the change and its purpose.");
        var practice = published.practiceInUse(workspace.getId(), practiceSlug);
        return new Scenario(workspace, account, practice, item, kind.isCapturedWork() ? null : AboutRole.AUTHOR);
    }

    /** A workspace that reads GitHub lets only a member with a linked GitHub account ask for a review. */
    public void linkToGitHub(Scenario s) {
        int linked = jdbc.sql("""
                INSERT INTO identity(account_id, server_id, provider_user_key, linked_via)
                SELECT :account, id, :user, 'SIGN_IN' FROM integration_server
                WHERE type = 'GITHUB' AND server_url = 'https://github.com'
                """)
                .param("account", s.account().getId())
                .param("user", "s5-" + s.account().getId())
                .update();
        if (linked != 1) throw new IllegalStateException("Expected one GitHub server.");
    }

    /** The same developer and work in the same workspace, with another practice. */
    @Transactional
    public Scenario onOtherPractice(Scenario s) {
        var practice = published.practiceInUse(
                s.workspace().getId(),
                "s5-practice-" + UUID.randomUUID().toString().substring(0, 8));
        return new Scenario(s.workspace(), s.account(), practice, s.item());
    }

    /** The same developer and practice in the same workspace, on another piece of work. */
    @Transactional
    public Scenario onOtherWork(Scenario s) {
        return onOtherWork(
                s,
                s.item().getKind(),
                ThreadLocalRandom.current().nextLong(1000000000000L, Long.MAX_VALUE),
                s.item().getActingConnectionId());
    }

    /** The same developer and practice in the same workspace, on the work {@code nativeId} of {@code kind}. */
    @Transactional
    public Scenario onOtherWork(Scenario s, ItemKind kind, long nativeId) {
        return onOtherWork(s, kind, nativeId, null);
    }

    @Transactional
    public Scenario onOtherWork(Scenario s, ItemKind kind, long nativeId, @Nullable Long connectionId) {
        var item = select(s.workspace().getId(), kind, nativeId, connectionId, null);
        return new Scenario(s.workspace(), s.account(), s.practice(), item, s.role());
    }

    /** The same developer and practice, on an item that another fixture stored. */
    @Transactional(readOnly = true)
    public Scenario onItem(Scenario s, long itemId) {
        var item = WorkFixtures.item(items, s.workspace().getId(), itemId).orElseThrow();
        return new Scenario(s.workspace(), s.account(), s.practice(), item, s.role());
    }

    private Item select(
            long workspaceId, ItemKind kind, long nativeId, @Nullable Long connection, @Nullable Long parent) {
        long id;
        if (kind.isCapturedWork()) {
            index.submit(workspaceId, kind, nativeId);
            id = WorkspaceTestFixtures.readInWorkspace(
                    jdbcTemplate,
                    workspaceId,
                    ignored -> index.findSubmission(workspaceId, kind.value(), nativeId)
                            .orElseThrow()
                            .itemId());
        } else {
            long owner = connection == null ? WorkFixtures.active(workspaceId, kind) : connection;
            id = WorkFixtures.supply(workspaceId, owner, kind, Long.toString(nativeId), parent)
                    .itemId();
        }
        return WorkFixtures.item(items, workspaceId, id).orElseThrow();
    }

    /** The same developer and practice, on work under {@code root}. The connections of that import read it. */
    @Transactional
    public Scenario onWorkUnder(Scenario s, long root, long nativeId) {
        var parent = WorkFixtures.item(items, s.workspace().getId(), root).orElseThrow();
        var item = select(s.workspace().getId(), s.item().getKind(), nativeId, parent.getActingConnectionId(), root);
        return new Scenario(s.workspace(), s.account(), s.practice(), item, s.role());
    }

    @Transactional
    public Account member(long workspaceId) {
        var workspace = workspaces.findById(workspaceId).orElseThrow();
        var account = accounts.saveAndFlush(new Account("Another developer"));
        var membership = new Membership();
        membership.setId(new Membership.Id(workspaceId, account.getId()));
        membership.setWorkspace(workspace);
        membership.setRole(Membership.WorkspaceRole.MEMBER);
        memberships.saveAndFlush(membership);
        return account;
    }

    String revision(Scenario scenario) {
        long workspace = Objects.requireNonNull(scenario.workspace().getId());
        // A transaction of the caller began before this binding.
        if (TransactionSynchronizationManager.isActualTransactionActive()) owners.keepWorkspaceJob(workspace);
        var current = OrganizationJobs.workspace(workspace)
                .call(() -> productItems.currentWorkVersion(
                        workspace, scenario.item().getId()));
        return current instanceof ProductItemQuery.CurrentWorkVersion.Known known
                ? known.value()
                : "version-" + UUID.randomUUID();
    }

    /** {@code check} as its review admits it, without citations and problems. */
    public static AdmittedCheckSnapshot admitted(ReviewCheck check) {
        var candidate = new CheckCandidate(
                check.getPracticeId(),
                Objects.requireNonNull(check.getPracticeVersionId()),
                check.getItemId(),
                Objects.requireNonNull(check.getRevision()),
                check.about(),
                check.getOutcome(),
                "Recorded check",
                "The captured work supports this check.",
                new CheckEvidence(List.of(), null, null, List.of()),
                null,
                WorkflowFacts.empty(),
                List.of());
        return new AdmittedCheckSnapshot(check.getId(), candidate, List.of());
    }

    @Transactional
    public ReviewCheck check(Scenario s, CheckOutcome outcome, Instant at) {
        return check(s, outcome, at, at);
    }

    /** A staff-visible control that can still name a person, as an operational review can. */
    @Transactional
    public ReviewCheck operationalCheck(Scenario s, CheckOutcome outcome, Instant at) {
        return operationalCheck(s, outcome, at, at);
    }

    @Transactional
    public ReviewCheck operationalCheck(Scenario s, CheckOutcome outcome, Instant orderedAt, Instant recordedAt) {
        return operationalCheck(s, outcome, orderedAt, recordedAt, null);
    }

    @Transactional
    public ReviewCheck operationalCheck(
            Scenario s, CheckOutcome outcome, Instant orderedAt, Instant recordedAt, @Nullable UUID copyId) {
        return check(
                s,
                outcome,
                orderedAt,
                recordedAt,
                revision(s),
                WorkflowFacts.empty(),
                ReviewStatus.COMPLETE,
                null,
                true,
                ReviewAudience.OPERATIONAL,
                copyId,
                null);
    }

    @Transactional
    public ReviewCheck check(Scenario s, CheckOutcome outcome, Instant orderedAt, Instant recordedAt) {
        return check(s, outcome, orderedAt, recordedAt, revision(s));
    }

    @Transactional
    public ReviewCheck check(
            Scenario s, CheckOutcome outcome, Instant orderedAt, Instant recordedAt, String itemVersion) {
        return check(s, outcome, orderedAt, recordedAt, itemVersion, WorkflowFacts.empty());
    }

    @Transactional
    public ReviewCheck check(Scenario s, CheckOutcome outcome, Instant at, ReviewStatus status) {
        return check(s, outcome, at, status, stopReason(status));
    }

    @Transactional
    public ReviewCheck check(
            Scenario s, CheckOutcome outcome, Instant at, ReviewStatus status, @Nullable ReviewStopReason reason) {
        return check(s, outcome, at, at, revision(s), WorkflowFacts.empty(), status, reason);
    }

    @Transactional
    public ReviewCheck check(
            Scenario s,
            CheckOutcome outcome,
            Instant orderedAt,
            Instant recordedAt,
            String itemVersion,
            WorkflowFacts coverage) {
        return check(s, outcome, orderedAt, recordedAt, itemVersion, coverage, ReviewStatus.COMPLETE, null);
    }

    @Transactional
    public ReviewCheck check(
            Scenario s,
            CheckOutcome outcome,
            Instant orderedAt,
            Instant recordedAt,
            String itemVersion,
            ReviewStatus status) {
        return check(s, outcome, orderedAt, recordedAt, itemVersion, WorkflowFacts.empty(), status, stopReason(status));
    }

    private ReviewCheck check(
            Scenario s,
            CheckOutcome outcome,
            Instant orderedAt,
            Instant recordedAt,
            String itemVersion,
            WorkflowFacts coverage,
            ReviewStatus status,
            @Nullable ReviewStopReason reason) {
        return check(
                s,
                outcome,
                orderedAt,
                recordedAt,
                itemVersion,
                coverage,
                status,
                reason,
                true,
                ReviewAudience.PERSONAL,
                null,
                null);
    }

    /** A completed personal review with its capture receipt retained on the judged item. */
    @Transactional
    public ReviewCheck checkWithCustody(
            Scenario s,
            CheckOutcome outcome,
            Instant orderedAt,
            Instant recordedAt,
            String itemVersion,
            HistoryCustody custody) {
        return check(
                s,
                outcome,
                orderedAt,
                recordedAt,
                itemVersion,
                WorkflowFacts.empty(),
                ReviewStatus.COMPLETE,
                null,
                true,
                ReviewAudience.PERSONAL,
                null,
                custody);
    }

    /** A completed operational review with its capture receipt retained on the judged item. */
    @Transactional
    public ReviewCheck operationalResultWithCustody(
            Scenario s,
            CheckOutcome outcome,
            Instant orderedAt,
            Instant recordedAt,
            String itemVersion,
            HistoryCustody custody) {
        return check(
                s,
                outcome,
                orderedAt,
                recordedAt,
                itemVersion,
                WorkflowFacts.empty(),
                ReviewStatus.COMPLETE,
                null,
                true,
                ReviewAudience.OPERATIONAL,
                null,
                custody);
    }

    /** A check that names no person, such as a scan's check for a file. */
    @Transactional
    public ReviewCheck checkWithoutPerson(Scenario s, CheckOutcome outcome, Instant at) {
        return checkWithoutPerson(s, outcome, at, null);
    }

    /** A check that names no person, with its capture receipt retained on the judged item. */
    @Transactional
    public ReviewCheck checkWithoutPerson(
            Scenario s, CheckOutcome outcome, Instant at, @Nullable HistoryCustody custody) {
        return check(
                s,
                outcome,
                at,
                at,
                revision(s),
                WorkflowFacts.empty(),
                ReviewStatus.COMPLETE,
                null,
                false,
                ReviewAudience.PERSONAL,
                null,
                custody);
    }

    private ReviewCheck check(
            Scenario s,
            CheckOutcome outcome,
            Instant orderedAt,
            Instant recordedAt,
            String itemVersion,
            WorkflowFacts coverage,
            ReviewStatus status,
            @Nullable ReviewStopReason reason,
            boolean withPerson,
            ReviewAudience audience,
            @Nullable UUID copyId,
            @Nullable HistoryCustody custody) {
        @Nullable Long person = withPerson ? s.account().getId() : null;
        var review = Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(s.workspace().getId())
                .itemId(s.item().getId())
                .itemKind(s.item().getKind().value())
                .kind(ReviewKind.ITEM)
                .origin(ReviewOrigin.REQUEST)
                .versionKind(ReviewVersionKind.ITEM_REVISION)
                .audience(audience)
                .requestedById(s.account().getId())
                .status(status)
                .itemVersion(itemVersion)
                .orderedAt(orderedAt)
                .createdAt(orderedAt)
                .admittedAt(recordedAt)
                .completedAt(status.isTerminal() ? recordedAt : null)
                .stopReason(reason)
                .build();
        reviews.saveAndFlush(review);
        var pin = s.practice();
        assignments.saveAndFlush(ReviewPractice.builder()
                .workspaceId(s.workspace().getId())
                .reviewId(review.getId())
                .practiceId(pin.id())
                .practiceVersionId(pin.versionId())
                .status(ReviewPracticeStatus.DONE)
                .method(method())
                .build());
        var member = reviewItems.saveAndFlush(ReviewItem.builder()
                .workspaceId(s.workspace().getId())
                .reviewId(review.getId())
                .practiceId(pin.id())
                .itemId(s.item().getId())
                .itemKind(s.item().getKind().value())
                .itemVersion(review.getItemVersion())
                .state(ReviewItemState.LISTED)
                .detail(custody == null ? null : json.createObjectNode().set("custody", json.valueToTree(custody)))
                .build());
        freeze(review, person, s);
        var check = stored.store(
                s.workspace().getId(),
                review.getId(),
                s.item().getKind().value(),
                answer(s, itemVersion, outcome, person == null ? About.WORK : about(person, s), coverage),
                copyId,
                recordedAt);
        member.judge();
        member.setAttemptedAt(recordedAt);
        reviewItems.saveAndFlush(member);
        return check;
    }

    /** What a workflow concluded about the scenario's work, with one quote, and with one problem when it is Not met. */
    public static CheckCandidate answer(
            Scenario s, String revision, CheckOutcome outcome, About about, @Nullable WorkflowFacts facts) {
        var quote = quote("changed();");
        var problem = new ProblemCandidate(
                0,
                "problem-1",
                Severity.MAJOR,
                "A recorded problem",
                "The captured change introduces the problem.",
                List.of(quote),
                new IntroducedBasis(0, "The change introduces this problem."),
                "Adjust the changed branch.");
        return new CheckCandidate(
                s.practice().id(),
                s.practice().versionId(),
                s.item().getId(),
                revision,
                about,
                outcome,
                "Recorded check",
                "The captured change supports this check.",
                new CheckEvidence(
                        List.of(quote),
                        null,
                        outcome == CheckOutcome.DOES_NOT_APPLY
                                ? new InapplicabilityWarrant(
                                        List.of(quote.sourceKind()),
                                        "This practice requires a matching change.",
                                        "The captured work has no matching change.",
                                        null)
                                : null,
                        outcome == CheckOutcome.COULD_NOT_DETERMINE
                                ? List.of(new OpenQuestion(
                                        "Does the changed branch cover this case?",
                                        "A focused execution would settle it.",
                                        null))
                                : List.of()),
                null,
                facts,
                outcome == CheckOutcome.NOT_MET ? List.of(problem) : List.of());
    }

    /** A verified quote of the scenario's change. */
    public static EvidenceCitation quote(String text) {
        return new EvidenceCitation(
                new SourceKind("scm.pull-request.diff"),
                "inputs/sources/scm/diff.patch",
                "src/Main.java",
                CitationSide.NEW,
                "commit-1",
                1,
                1,
                text,
                new CitationProof(
                        CitationVerificationStatus.VERIFIED, "a".repeat(64), CitationVerification.quoteDigest(text)),
                null);
    }

    /** A check about {@code person}, in the role that the practice is about. */
    public About about(long person, Scenario scenario) {
        return About.account(
                person,
                Objects.requireNonNullElse(scenario.role(), AboutRole.AUTHOR).name());
    }

    /**
     * A review of the scenario's work that is queued or running and has recorded no check: selection froze
     * {@code subject} on its listed item, and {@code requester} ordered it, or nobody when activity started it.
     */
    @Transactional
    public Review activeReview(
            Scenario s, long subject, ReviewStatus status, Instant orderedAt, @Nullable Long requester) {
        return activeReview(s, subject, status, orderedAt, requester, ReviewKind.ITEM, ReviewVersionKind.ITEM_REVISION);
    }

    @Transactional
    public Review activeReview(
            Scenario s,
            long subject,
            ReviewStatus status,
            Instant orderedAt,
            @Nullable Long requester,
            ReviewKind kind,
            ReviewVersionKind versionKind) {
        return activeReview(s, subject, status, orderedAt, requester, kind, versionKind, ReviewAudience.PERSONAL);
    }

    @Transactional
    public Review activeReview(
            Scenario s,
            long subject,
            ReviewStatus status,
            Instant orderedAt,
            @Nullable Long requester,
            ReviewKind kind,
            ReviewVersionKind versionKind,
            ReviewAudience audience) {
        var origin = requester == null ? ReviewOrigin.EVENT : ReviewOrigin.REQUEST;
        if (kind == ReviewKind.TRIAL) origin = ReviewOrigin.TRIAL;
        var review = reviews.saveAndFlush(Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(s.workspace().getId())
                .itemId(s.item().getId())
                .itemKind(s.item().getKind().value())
                .kind(kind)
                .origin(origin)
                .versionKind(versionKind)
                .audience(audience)
                .requestedById(requester)
                .status(status)
                .itemVersion(revision(s))
                .orderedAt(orderedAt)
                .createdAt(orderedAt)
                .build());
        if (kind == ReviewKind.TRIAL) assignPractice(s, review);
        freeze(review, subject, s);
        if (kind == ReviewKind.ITEM) ask(review, WORKFLOW);
        return review;
    }

    private void assignPractice(Scenario s, Review review) {
        var pin = s.practice();
        assignments.saveAndFlush(ReviewPractice.builder()
                .workspaceId(s.workspace().getId())
                .reviewId(review.getId())
                .practiceId(pin.id())
                .practiceVersionId(pin.versionId())
                .status(ReviewPracticeStatus.QUEUED)
                .method(method())
                .build());
        reviewItems.saveAndFlush(ReviewItem.builder()
                .workspaceId(s.workspace().getId())
                .reviewId(review.getId())
                .practiceId(pin.id())
                .itemId(s.item().getId())
                .itemKind(s.item().getKind().value())
                .itemVersion(review.getItemVersion())
                .state(ReviewItemState.LISTED)
                .build());
    }

    /** Selects the Workflow for the review, and turns it on first when the workspace does not have it. */
    @Transactional
    public void ask(Review review, String workflow) {
        long workspace = review.getWorkspaceId();
        long version = turnOn(workspace, workflow);
        jdbc.sql("""
                        INSERT INTO reviews.review_workflow(workspace_id,review_id,workflow_key,workflow_version_id,method)
                        VALUES (:workspace,:review,:workflow,:version,CAST(:method AS jsonb))
                        """)
                .param("workspace", workspace)
                .param("review", review.getId())
                .param("workflow", workflow)
                .param("version", version)
                .param("method", json.writeValueAsString(method()))
                .update();
    }

    /** Turns on a Workflow that asks about the author of a pull request, so that a review of one can start. */
    @Transactional
    public void turnOnAWorkflow(long workspace) {
        published.use(
                workspace,
                PublishedCriteria.InUse.builder()
                        .workflow(WORKFLOW)
                        .item("pull_request")
                        .role("author")
                        .build());
    }

    private long turnOn(long workspace, String workflow) {
        owners.ofWorkspaceJob(workspace);
        return jdbc.sql("""
                        SELECT active_version_id FROM workflow_head WHERE workspace_id=:workspace AND workflow_key=:workflow
                        """)
                .param("workspace", workspace)
                .param("workflow", workflow)
                .query(Long.class)
                .optional()
                .orElseGet(() -> published
                        .use(
                                workspace,
                                PublishedCriteria.InUse.builder()
                                        .workflow(workflow)
                                        .item("pull_request")
                                        .build())
                        .version());
    }

    /** Stores that the review answers a question about this account with "not met". */
    @Transactional
    public void storeNotMet(ReviewCheck check, long account) {
        long workspace = check.getWorkspaceId();
        owners.ofWorkspaceJob(workspace);
        var review =
                reviews.findByIdAndWorkspaceId(check.getReviewId(), workspace).orElseThrow();
        BoardAnswerRows.store(
                jdbc,
                workspace,
                review.getId(),
                review.getItemId(),
                Objects.requireNonNull(review.getItemVersion()),
                "1",
                "No reason is given.",
                Instant.now());
        jdbc.sql(
                        "INSERT INTO reviews.check_person(workspace_id,check_id,account_id) VALUES (:workspace,:check,:account)")
                .param("workspace", workspace)
                .param("check", BoardAnswerRows.answerOf(review.getId()))
                .param("account", account)
                .update();
    }

    /** How each Workflow of the review ended: its key, its state and the reason. */
    public List<String> workflows(Review review) {
        return jdbc.sql("""
                        SELECT concat_ws(' ',workflow_key,state,reason) FROM reviews.review_workflow
                        WHERE workspace_id=:workspace AND review_id=:review ORDER BY workflow_key
                        """)
                .param("workspace", review.getWorkspaceId())
                .param("review", review.getId())
                .query((row, _) -> row.getString(1))
                .list();
    }

    /**
     * A started review of {@code practices} practices, queued again while it waits for its next attempt, after
     * earlier attempts ended the first {@code ended} of them.
     */
    @Transactional
    public Review continuingReview(Scenario s, long subject, int ended, int practices) {
        var review = activeReview(s, subject, ReviewStatus.QUEUED, Instant.now().minusSeconds(600), null);
        assignPractice(s, review);
        jdbc.sql("UPDATE review SET checks=checks||jsonb_build_object('startedAt',now()) WHERE id=:id")
                .param("id", review.getId())
                .update();
        for (int i = 1; i < practices; i++) {
            var pin = published.practiceInUse(
                    s.workspace().getId(),
                    "s5-practice-" + UUID.randomUUID().toString().substring(0, 8));
            assignments.saveAndFlush(ReviewPractice.builder()
                    .workspaceId(s.workspace().getId())
                    .reviewId(review.getId())
                    .practiceId(pin.id())
                    .practiceVersionId(pin.versionId())
                    .status(ReviewPracticeStatus.QUEUED)
                    .method(method())
                    .build());
            reviewItems.saveAndFlush(ReviewItem.builder()
                    .workspaceId(s.workspace().getId())
                    .reviewId(review.getId())
                    .practiceId(pin.id())
                    .itemId(s.item().getId())
                    .itemKind(s.item().getKind().value())
                    .itemVersion(review.getItemVersion())
                    .state(ReviewItemState.LISTED)
                    .build());
        }
        jdbc.sql("""
            UPDATE review_item SET state='WITHHELD',reason='NOT_RUN',attempted_at=now() WHERE workspace_id=:ws AND review_id=:review AND practice_id IN (
              SELECT practice_id FROM review_item WHERE workspace_id=:ws AND review_id=:review
              ORDER BY practice_id LIMIT :ended)
            """)
                .param("ws", s.workspace().getId())
                .param("review", review.getId())
                .param("ended", ended)
                .update();
        for (int i = 1; i < practices; i++) ask(review, "waiting-" + i);
        jdbc.sql("""
            UPDATE reviews.review_workflow SET state='ANSWERED' WHERE workspace_id=:ws AND review_id=:review
              AND workflow_key IN (SELECT workflow_key FROM reviews.review_workflow
                WHERE workspace_id=:ws AND review_id=:review ORDER BY workflow_key LIMIT :ended)
            """)
                .param("ws", s.workspace().getId())
                .param("review", review.getId())
                .param("ended", ended)
                .update();
        return review;
    }

    /** A queued review of one person's work with two practices, so the queue can tell whose work waits. */
    @Transactional
    public Review queuedReviewOfOnePerson(Scenario s, long developer) {
        return continuingReview(s, developer, 0, 2);
    }

    /** Gives the review that recorded {@code check} a Workflow that it answered. */
    @Transactional
    public void answered(ReviewCheck check) {
        var review = reviews.findByIdAndWorkspaceId(check.getReviewId(), check.getWorkspaceId())
                .orElseThrow();
        ask(review, WORKFLOW);
        jdbc.sql("UPDATE reviews.review_workflow SET state='ANSWERED' WHERE workspace_id=:ws AND review_id=:review")
                .param("ws", review.getWorkspaceId())
                .param("review", review.getId())
                .update();
    }

    /** The same, on the review that recorded {@code check}. */
    @Transactional
    public void withheldAtCreation(Scenario s, ReviewCheck check) {
        answered(check);
        withheldAtCreation(
                s,
                reviews.findByIdAndWorkspaceId(check.getReviewId(), check.getWorkspaceId())
                        .orElseThrow());
    }

    /** A practice and a Workflow that the review withheld when it was created, before any attempt. */
    @Transactional
    public void withheldAtCreation(Scenario s, Review review) {
        var pin = published.practiceInUse(
                s.workspace().getId(),
                "s5-practice-" + UUID.randomUUID().toString().substring(0, 8));
        assignments.saveAndFlush(ReviewPractice.builder()
                .workspaceId(s.workspace().getId())
                .reviewId(review.getId())
                .practiceId(pin.id())
                .practiceVersionId(pin.versionId())
                .status(ReviewPracticeStatus.QUEUED)
                .method(method())
                .build());
        reviewItems.saveAndFlush(ReviewItem.builder()
                .workspaceId(s.workspace().getId())
                .reviewId(review.getId())
                .practiceId(pin.id())
                .itemId(s.item().getId())
                .itemKind(s.item().getKind().value())
                .itemVersion(review.getItemVersion())
                .state(ReviewItemState.WITHHELD)
                .reason("OCCASION_EVIDENCE_UNAVAILABLE")
                .detail(json.createObjectNode())
                .build());
        if (review.getKind() != ReviewKind.ITEM) return;
        ask(review, "not-ready");
        jdbc.sql("""
            UPDATE reviews.review_workflow SET state='WITHHELD',reason='OCCASION_EVIDENCE_UNAVAILABLE'
            WHERE workspace_id=:ws AND review_id=:review AND workflow_key='not-ready'
            """)
                .param("ws", review.getWorkspaceId())
                .param("review", review.getId())
                .update();
    }

    ReviewMethod method() {
        var slots = List.of(new BoundModelSlot(
                "review",
                ModelKind.CHAT,
                new FrozenModel("instance:1", "OPENAI_COMPLETIONS", "test-model", null, Map.of())));
        String digest = jdbc.sql("SELECT review_model_digest(CAST(:models AS jsonb))")
                .param("models", json.writeValueAsString(slots))
                .query(String.class)
                .single();
        return new ReviewMethod(1, digest, slots, ReviewEngineBuild.CURRENT.digest());
    }

    /** Lets the check see another problem than {@code problemId}, at the next position, with the same quotes. */
    public static UUID seeAnotherProblem(JdbcTemplate jdbc, UUID checkId, UUID problemId) {
        return Objects.requireNonNull(jdbc.queryForObject("""
            WITH other AS (
              INSERT INTO problem SELECT (jsonb_populate_record(NULL::problem, to_jsonb(p)
                || jsonb_build_object('id', gen_random_uuid()::text, 'key', 'key:other'))).*
              FROM problem p WHERE p.id = ? RETURNING id),
            seen AS (
              INSERT INTO finding SELECT (jsonb_populate_record(NULL::finding, to_jsonb(s)
                || jsonb_build_object('id', gen_random_uuid(), 'problem_id', other.id::text, 'position', 1))).*
              FROM finding s, other WHERE s.check_id = ? AND s.problem_id = ? RETURNING problem_id, check_id)
            INSERT INTO evidence SELECT (jsonb_populate_record(NULL::evidence, to_jsonb(e)
              || jsonb_build_object('id', gen_random_uuid()::text, 'problem_id', seen.problem_id::text, 'ordinal',
                (SELECT max(ordinal) + 1 FROM evidence last WHERE last.check_id = e.check_id)))).*
            FROM evidence e JOIN seen ON seen.check_id = e.check_id
            WHERE e.problem_id = ? RETURNING problem_id
            """, UUID.class, problemId, checkId, problemId, problemId));
    }

    @Transactional
    public CheckMark mark(ReviewCheck check, CheckMarkKind kind, long account) {
        return marks.saveAndFlush(CheckMark.builder()
                .id(UUID.randomUUID())
                .workspaceId(check.getWorkspaceId())
                .checkId(check.getId())
                .kind(kind)
                .reason("Recorded review decision")
                .createdById(account)
                .createdAt(check.getRecordedAt())
                .build());
    }

    /** Stores on the review item of the check whose words its review copied. */
    @Transactional
    public void recordCustody(ReviewCheck check, HistoryCustody custody) {
        var member = reviewItems
                .findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        check.getWorkspaceId(), check.getReviewId(), check.getPracticeId(), check.getItemId())
                .orElseThrow();
        var detail = json.createObjectNode();
        custodies.record(member, detail, custody);
        member.setDetail(detail);
        reviewItems.saveAndFlush(member);
    }

    private static @Nullable ReviewStopReason stopReason(ReviewStatus status) {
        return switch (status) {
            case QUEUED, RUNNING, COMPLETE -> null;
            case PARTIAL -> ReviewStopReason.EXECUTION_INCOMPLETE;
            case FAILED -> ReviewStopReason.EXECUTION_FAILED;
            case CANCELLED -> ReviewStopReason.CANCELLED;
        };
    }

    /**
     * A run of the review. It waits until {@code startedAt} and is open until {@code endedAt}, so the queue and the
     * timing read it from its times alone.
     */
    @Transactional
    public UUID run(
            long workspace, UUID review, Instant queuedAt, @Nullable Instant startedAt, @Nullable Instant endedAt) {
        owners.ofWorkspaceJob(workspace);
        var id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO review_assignment(workspace_id,review_id,run_id,workflow_version,dependencies,
                queued_at,start_ack_at,ended_at,last_position)
            VALUES(:ws,:review,:id,'{}','[]',:queued,:started,:ended,0)
            """)
                .param("ws", workspace)
                .param("review", review)
                .param("id", id)
                .param("queued", Timestamp.from(queuedAt))
                .param("started", startedAt == null ? null : Timestamp.from(startedAt), Types.TIMESTAMP)
                .param("ended", endedAt == null ? null : Timestamp.from(endedAt), Types.TIMESTAMP)
                .update();
        return id;
    }

    /** Gives a started review its open run. A review that has one keeps it. */
    @Transactional
    public void openRun(Review review) {
        owners.ofWorkspaceJob(review.getWorkspaceId());
        boolean open = jdbc.sql(
                        "SELECT EXISTS(SELECT FROM review_assignment WHERE workspace_id=:ws AND review_id=:review AND ended_at IS NULL)")
                .param("ws", review.getWorkspaceId())
                .param("review", review.getId())
                .query(Boolean.class)
                .single();
        if (open) return;
        var now = Instant.now();
        run(review.getWorkspaceId(), review.getId(), now, now, null);
    }

    /** A model call that the runtime opened for the review and that has not ended. */
    @Transactional
    public UUID openCall(Review review) {
        var id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,source_attempt,review_id,
                model_kind,runtime_call,call_state,pricing_state,cost_usd,cost_bound_usd,occurred_at,started_at)
            VALUES(:id,:ws,'RUNTIME_REVIEW','REVIEW_JOB',:run,1,:review,
                'CHAT','first','OPEN','PRICED',0,0.25,now(),now())
            """)
                .param("id", id)
                .param("ws", review.getWorkspaceId())
                .param("run", UUID.randomUUID())
                .param("review", review.getId())
                .update();
        return id;
    }

    /** A run of the review that waits since {@code since}. */
    @Transactional
    public UUID waitingRun(Review review, Instant since) {
        return run(review.getWorkspaceId(), review.getId(), since, null, null);
    }

    public static String memberToken(Scenario scenario) {
        return "mock-jwt-member-" + scenario.account().getId();
    }

    public void freeze(Review review, @Nullable Long person, Scenario scenario) {
        var role = scenario.role();
        if (person != null && role != null) freeze(review.getWorkspaceId(), review.getId(), person, role);
    }

    public void freeze(long workspaceId, UUID reviewId, long person, AboutRole role) {
        ReviewPeopleFixtures.name(jdbcTemplate, workspaceId, reviewId, person, role);
    }

    /** A finished run of a Workflow that called one model. */
    @Transactional
    public UUID scriptCall(Review review) {
        return scriptCall(review.getWorkspaceId(), review.getId(), review.getOrderedAt(), null);
    }

    /** A finished run of the check's review whose practice script called one model. */
    @Transactional
    public UUID scriptCall(ReviewCheck check) {
        return scriptCall(check.getWorkspaceId(), check.getReviewId(), check.getRecordedAt(), check.getPracticeId());
    }

    private UUID scriptCall(long workspace, UUID review, Instant at, @Nullable Long practice) {
        var run = run(workspace, review, at, at, at);
        jdbc.sql("""
            INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,source_attempt,model_kind,
                practice_id,total_calls,pricing_state,usage_provenance,measurement_verification,started_at,occurred_at)
            VALUES(gen_random_uuid(),:ws,'PRACTICE_REVIEW','PRACTICE_SCRIPT_DECISION',:run,1,'DECISION',:practice,1,
                'UNPRICED','PROXY','VERIFIED',now(),now())
            """)
                .param("run", run)
                .param("practice", practice, Types.BIGINT)
                .param("ws", workspace)
                .update();
        return run;
    }
}
