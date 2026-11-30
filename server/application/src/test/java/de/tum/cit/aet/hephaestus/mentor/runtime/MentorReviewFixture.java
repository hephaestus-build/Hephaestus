package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.agent.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.jdbc.core.JdbcTemplate;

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
        long workspace = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("mentor-review-" + UUID.randomUUID()))
                .getId());
        owner.update(
                "INSERT INTO membership (workspace_id, account_id, role, role_source) VALUES (?, ?, 'MEMBER', 'PERSON')",
                workspace,
                account);
        return new MentorReviewFixture(owner, account, workspace);
    }

    /** A pull request review that the seal pinned to {@code producer}, with the job that sealed it. */
    Sealed sealed(String producer) {
        Long item = owner.queryForObject(
                """
                INSERT INTO item(workspace_id, kind, source_id, created_at) VALUES (?, 'scm.pull_request', ?, now())
                RETURNING id
                """, Long.class, workspace, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        UUID review = UUID.randomUUID();
        owner.update("""
                INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, ordered_at, feedback_producer,
                    version_kind, audience)
                VALUES (?, ?, ?, 'ITEM', 'v1', 'REQUEST', now(), ?, 'ITEM_REVISION', 'PERSONAL')
                """, review, workspace, item, producer);
        return new Sealed(review, job(review, DIGEST));
    }

    UUID job(UUID review, String digest) {
        UUID job = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO review_job(id, review_id, workspace_id, status, run_id, processing_status, trace_id, input,
                    config_snapshot, submitted_at, started_at, completed_at, admission_attempt, admission_digest)
                VALUES (?, ?, ?, 'COMPLETED', ?, 'DONE', 'trace', '{}'::jsonb, '{}'::jsonb, now(), now(), now(), 0, ?)
                """,
                job,
                review,
                workspace,
                RuntimeJobTestData.insertRun(owner, workspace, review, "COMPLETED", 0),
                digest);
        return job;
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

    private static long linkedAccount(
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
