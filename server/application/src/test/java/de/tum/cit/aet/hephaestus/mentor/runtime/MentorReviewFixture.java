package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * A person whose sealed reviews the mentor may answer, and the rows that a seal writes for one: an active, consenting
 * member of a fresh workspace with a linked identity, which the write fence admits. Writes as the table owner.
 */
record MentorReviewFixture(JdbcTemplate owner, long account, long workspace) {
    static final String DIGEST = "a".repeat(64);

    static MentorReviewFixture member(
            JdbcTemplate owner,
            WorkspaceRepository workspaces,
            AccountRepository accounts,
            IdentityRepository identities,
            IdentityProviderRepository providers) {
        long account = linkedAccount(accounts, identities, providers);
        owner.update(
                "UPDATE account SET status = 'ACTIVE', ai_choice = 'CLOUD', ai_choice_at = now(),"
                        + " feedback_delivery_enabled = true WHERE id = ?",
                account);
        var space = WorkspaceTestFixtures.activeWorkspace("mentor-review-" + UUID.randomUUID());
        space.getFeatures().setPracticesEnabled(true);
        long workspace = Objects.requireNonNull(workspaces.saveAndFlush(space).getId());
        owner.update(
                "INSERT INTO membership (workspace_id, account_id, role, role_source) VALUES (?, ?, 'MEMBER', 'PERSON')",
                workspace,
                account);
        return new MentorReviewFixture(owner, account, workspace);
    }

    /** A review of the workspace with no job, for a row that only has to name one. */
    static UUID reviewRow(JdbcTemplate owner, long workspace) {
        Long item = owner.queryForObject(
                """
                INSERT INTO item(workspace_id, kind, source_id, created_at) VALUES (?, 'test.item', ?, now())
                RETURNING id
                """, Long.class, workspace, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        UUID review = UUID.randomUUID();
        owner.update("""
                INSERT INTO review(id, workspace_id, item_id,item_kind, kind, item_version, origin, ordered_at, version_kind, audience)
                VALUES (?, ?, ?,(SELECT kind FROM item WHERE id=? AND workspace_id=?), 'ITEM', 'test:1', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL')
                """, review, workspace, item, item, workspace);
        return review;
    }

    /** A pull request review that the seal pinned to {@code producer} and that its job closed, with that job. */
    Sealed sealed(String producer) {
        return review(producer, "COMPLETE", null);
    }

    /** A pull request review that the seal pinned to {@code producer} while its job still runs, with that job. */
    Sealed running(String producer) {
        return review(producer, "RUNNING", null);
    }

    /** A sealed review that then ended without completing: {@code FAILED} or {@code CANCELLED}, for its reason. */
    Sealed ended(String producer, String status, String stopReason) {
        return review(producer, status, stopReason);
    }

    private Sealed review(String producer, String status, @Nullable String stopReason) {
        Long item = owner.queryForObject(
                """
                INSERT INTO item(workspace_id, kind, source_id, created_at) VALUES (?, 'scm.pull_request', ?, now())
                RETURNING id
                """, Long.class, workspace, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        UUID review = UUID.randomUUID();
        // ReviewCommandMigrationTest also seeds a schema in which a review does not record the kind of its item.
        boolean recordsItemKind = Boolean.TRUE.equals(owner.queryForObject("""
                SELECT EXISTS (SELECT FROM information_schema.columns
                    WHERE table_schema = 'public' AND table_name = 'review' AND column_name = 'item_kind')
                """, Boolean.class));
        owner.update(
                """
                INSERT INTO review(id, workspace_id, item_id, %s kind, item_version, origin, ordered_at, feedback_producer,
                    version_kind, audience, status, completed_at, stop_reason, sealed_at)
                VALUES (?, ?, ?, %s 'ITEM', 'v1', 'REQUEST', now(), ?, 'ITEM_REVISION', 'PERSONAL', ?,
                    CASE WHEN ? IN ('QUEUED', 'RUNNING') THEN NULL ELSE now() END, ?, now())
                """.formatted(recordsItemKind ? "item_kind," : "", recordsItemKind ? "'scm.pull_request'," : ""),
                review,
                workspace,
                item,
                producer,
                status,
                status,
                stopReason);
        return new Sealed(review, job(review, DIGEST));
    }

    /** Lets the review be one that a comment on the work requested, so that the comment gets one answer. */
    void requestedByComment(UUID review) {
        owner.update("""
                UPDATE review SET checks = COALESCE(checks, '{}'::jsonb) || jsonb_build_object('commentAnswer',
                    jsonb_build_object('kind', 'GITHUB', 'commentId', 44, 'address', 'owner/work#1'))
                WHERE id = ?
                """, review);
    }

    /** The answers that Hephaestus queued for comments on the workspace's work. */
    int commentAnswers() {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT count(*) FROM agent_action WHERE workspace_id = ? AND kind = 'REVIEW_COMMAND_REPLY'",
                Integer.class,
                workspace));
    }

    UUID job(UUID review, String digest) {
        UUID job = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO review_job(id, review_id, workspace_id, status, run_id, attempt, processing_status, trace_id, input,
                    config_snapshot, submitted_at, started_at, completed_at, admission_attempt, admission_digest)
                VALUES (?, ?, ?, 'COMPLETED', ?, 0, 'DONE', 'trace', '{}'::jsonb, '{}'::jsonb, now(), now(), now(), 0, ?)
                """,
                job,
                review,
                workspace,
                RuntimeJobTestData.insertRun(owner, workspace, review, "COMPLETED", 0),
                digest);
        return job;
    }

    /**
     * The sealed job's READY receipt for its admitted attempt, naming {@code identities}: what the work-place read
     * indexes its copies on, and what the send fence rechecks.
     */
    UUID receipt(UUID job, List<PersonCopyIdentity> identities) {
        UUID copy = UUID.randomUUID();
        owner.update("""
                INSERT INTO person_evidence_copy(id, workspace_id, job_id, state, payload)
                VALUES (?, ?, ?, 'READY', jsonb_build_object('attempt', '0', 'dependencies', 'COMPLETE',
                    'repositories', '[]'::jsonb, 'copiedJobs', '[]'::jsonb, 'identities', CAST(? AS jsonb)))
                """, copy, workspace, job, new JsonMapper().writeValueAsString(identities));
        return copy;
    }

    /**
     * The live work-place handoff that the sealed job wrote for the mentor's composer. It keeps no file and names the
     * job's one ready receipt as its capture. Its keys are in canonical order, so its digest is the scope's.
     */
    void handoff(UUID job) {
        UUID receipt = Objects.requireNonNull(owner.queryForObject(
                "SELECT id FROM person_evidence_copy WHERE job_id = ? AND state = 'READY'", UUID.class, job));
        String copy = "{\"attempt\":0,\"copyId\":\"" + receipt + "\"}";
        String payload = "{\"capture\":" + copy + ",\"copies\":[" + copy + "],\"files\":{},\"version\":1}";
        owner.update(
                "INSERT INTO work_place_handoff(id, workspace_id, review_id, job_id, item_id, producer, payload,"
                        + " payload_digest, expires_at, created_at)"
                        + " SELECT gen_random_uuid(), j.workspace_id, j.review_id, j.id, r.item_id, 'COMPOSER',"
                        + " CAST(? AS jsonb), ?, now() + interval '2 hours', now()"
                        + " FROM review_job j JOIN review r ON r.id = j.review_id WHERE j.id = ?",
                payload,
                ProvenanceDigest.sha256Hex(payload.getBytes(StandardCharsets.UTF_8)),
                job);
    }

    /** The event that the seal writes, as {@code MentorReviewSealedIntake} writes it. */
    UUID event(Sealed review, String sealedAt) {
        UUID event = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_event(id, account_id, kind, disposition, workspace_id, review_id, job_id,
                    admission_digest, occurred_at, received_at)
                VALUES (?, ?, 'REVIEW_SEALED', 'PENDING', ?, ?, ?, ?, %s, now())
                """.formatted(sealedAt), event, account, workspace, review.review(), review.job(), DIGEST);
        return event;
    }

    /** The event that the seal writes into the work place's inbox, and that work place: the review's item. */
    ReviewScope.WorkPlace placeEvent(Sealed review) {
        long item = Objects.requireNonNull(
                owner.queryForObject("SELECT item_id FROM review WHERE id = ?", Long.class, review.review()));
        owner.update("""
                INSERT INTO mentor_event(id, owner_kind, work_place_id, kind, disposition, workspace_id, review_id, job_id,
                    admission_digest, occurred_at, received_at)
                VALUES (?, 'WORK_PLACE', ?, 'REVIEW_SEALED', 'PENDING', ?, ?, ?, ?, now(), now())
                """, UUID.randomUUID(), item, workspace, review.review(), review.job(), DIGEST);
        return new ReviewScope.WorkPlace(workspace, item);
    }

    /** An account with a linked GitHub identity, which the person-data write fence admits. */
    static long linkedAccount(
            AccountRepository accounts, IdentityRepository identities, IdentityProviderRepository providers) {
        Account saved = accounts.saveAndFlush(new Account("Mentor review author"));
        IdentityProvider github = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        Identity identity = new Identity();
        identity.setAccount(saved);
        identity.setProviderId(Objects.requireNonNull(github.getId()));
        identity.setProviderUserKey("mentor-review-author-" + saved.getId());
        identities.saveAndFlush(identity);
        return Objects.requireNonNull(saved.getId());
    }

    record Sealed(UUID review, UUID job) {}
}
