package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The SQL of a person's answer votes, under the owner that {@link MentorAnswerVotes} binds. */
@WorkspaceAgnostic("A vote belongs to the answer's account; row-level security scopes it, and its answer purges it")
public interface MentorAnswerVoteRepository extends Repository<MentorAnswerVote, UUID> {
    /** What a vote rests on: the answer message and its place, read with the message share-locked. */
    record Target(
            String kind,
            UUID requestId,
            String placeKind,
            @Nullable Long workspaceId,
            @Nullable Long bindingId,
            @Nullable String containerId,
            @Nullable String threadRoot) {}

    /** The answer's place, read without a lock. */
    @Query(
            value = "SELECT place_id FROM mentor_message WHERE account_id = :account AND id = :answer",
            nativeQuery = true)
    Optional<UUID> placeOf(@Param("account") long account, @Param("answer") UUID answer);

    @Query(value = """
            SELECT m.kind, m.request_id AS requestId, p.kind AS placeKind, p.workspace_id AS workspaceId,
                p.binding_id AS bindingId, p.container_id AS containerId, p.thread_root AS threadRoot
            FROM mentor_message m JOIN mentor_place p ON p.account_id = m.account_id AND p.id = m.place_id
            WHERE m.account_id = :account AND m.id = :answer
            FOR SHARE OF m
            """, nativeQuery = true)
    Optional<Target> lockTarget(@Param("account") long account, @Param("answer") UUID answer);

    /** The Slack timestamp of the answer's delivered post, or nothing while it is not delivered. */
    @Query(value = """
            SELECT outcome_provider_ref FROM mentor_effect
            WHERE account_id = :account AND owner_kind = 'PERSONAL' AND request_id = :request AND kind = 'ANSWER'
                AND outcome = 'DELIVERED'
            """, nativeQuery = true)
    Optional<String> deliveredTs(@Param("account") long account, @Param("request") UUID request);

    @Modifying
    @Query(value = """
            INSERT INTO mentor_answer_vote(id, account_id, answer_id, vote, updated_at)
            VALUES (gen_random_uuid(), :account, :answer, :vote, clock_timestamp())
            ON CONFLICT (account_id, answer_id) DO UPDATE SET vote = EXCLUDED.vote, updated_at = clock_timestamp()
                WHERE mentor_answer_vote.vote <> EXCLUDED.vote
            """, nativeQuery = true)
    int set(@Param("account") long account, @Param("answer") UUID answer, @Param("vote") String vote);

    @Modifying
    @Query(
            value = "DELETE FROM mentor_answer_vote WHERE account_id = :account AND answer_id = :answer",
            nativeQuery = true)
    int clear(@Param("account") long account, @Param("answer") UUID answer);
}
