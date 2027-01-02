package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.reviews.checks.StoredChecks;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.testconfig.SlackThreadTestSupport.ThreadCheck;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * One practice of a workspace and the checks that a review stored for it. A tool must not know Reviews, and the tests
 * of a tool still prove which checks an erasure in the tool removes.
 */
public final class StoredCheckFixtures {
    private final ApplicationContext beans;
    private final JdbcTemplate rows;
    private final long workspaceId;
    private final PublishedCriteria.PracticePin practice;

    public StoredCheckFixtures(ApplicationContext beans, JdbcTemplate rows, Workspace workspace, String slugPrefix) {
        this(
                beans,
                rows,
                workspace.getId(),
                SlackThreadTestSupport.newPractice(beans.getBean(PublishedCriteria.class), workspace, slugPrefix));
    }

    public StoredCheckFixtures(
            ApplicationContext beans, JdbcTemplate rows, long workspaceId, PublishedCriteria.PracticePin practice) {
        this.beans = beans;
        this.rows = rows;
        this.workspaceId = workspaceId;
        this.practice = practice;
    }

    public ThreadCheck onThread(ItemRef item, long developerId) {
        return SlackThreadTestSupport.seedThreadCheck(
                beans.getBean(ReviewRepository.class),
                beans.getBean(ReviewPracticeRepository.class),
                beans.getBean(ReviewItemRepository.class),
                rows,
                item,
                beans.getBean(StoredChecks.class),
                workspaceId,
                practice,
                developerId);
    }

    public ThreadCheck onThread(long threadId, long developerId) {
        return SlackThreadTestSupport.seedThreadCheck(
                beans.getBean(ReviewRepository.class),
                beans.getBean(ReviewPracticeRepository.class),
                beans.getBean(ReviewItemRepository.class),
                rows,
                beans.getBean(StoredChecks.class),
                workspaceId,
                practice,
                threadId,
                developerId);
    }

    public UUID on(ItemRef item, long developerId) {
        return SlackThreadTestSupport.seedCheck(
                        beans.getBean(ReviewRepository.class),
                        beans.getBean(ReviewPracticeRepository.class),
                        beans.getBean(ReviewItemRepository.class),
                        item,
                        beans.getBean(StoredChecks.class),
                        workspaceId,
                        practice,
                        developerId)
                .getId();
    }

    /** One more quote of the check, by this person. Its path is their key at the tool. */
    public void quote(UUID check, PersonIdentity writer, @Nullable Long account, String words) {
        PostgreSQLTestContainer.ownerJdbc()
                .update("""
                        INSERT INTO evidence SELECT (jsonb_populate_record(NULL::evidence, to_jsonb(e)
                          || jsonb_build_object('id', gen_random_uuid(), 'path', ?::text, 'quote', ?::text,
                               'ordinal', (SELECT max(ordinal) + 1 FROM evidence WHERE check_id = e.check_id),
                               'writer_keys', jsonb_build_array(?::text),
                               'writer_account_ids', to_jsonb(array_remove(ARRAY[?::bigint], NULL))))).*
                        FROM evidence e WHERE e.workspace_id = ? AND e.check_id = ? ORDER BY e.ordinal LIMIT 1
                        """, writer.subject(), words, SourceDependencies.writer(writer), account, workspaceId, check);
    }

    /** An answer of the same review about a member and about this person, whom the answer and its Finding quote. */
    public UUID answer(UUID check, long member, PersonIdentity quoted, String words) {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        var review = owner.queryForMap(
                "SELECT review_id, item_id FROM review_check WHERE workspace_id = ? AND id = ?", workspaceId, check);
        long user = Objects.requireNonNull(
                owner.queryForObject("""
                INSERT INTO provider_user(server_id, provider_user_key, provider_team_id, name)
                VALUES (?, ?, coalesce(?, ''), 'A participant') RETURNING id
                """, Long.class, quoted.serverId(), quoted.subject(), quoted.teamId()));
        var answer = UUID.randomUUID();
        var finding = UUID.randomUUID();
        // The database asks for the evidence of a Finding at the end of the transaction.
        new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(owner.getDataSource())))
                .executeWithoutResult(_ -> {
                    AnswerRows.store(
                            JdbcClient.create(owner),
                            workspaceId,
                            (UUID) Objects.requireNonNull(review.get("review_id")),
                            (Long) Objects.requireNonNull(review.get("item_id")),
                            "test-version",
                            new AnswerRows.Said(answer, UUID.randomUUID(), finding, List.of(member)),
                            "message",
                            "1",
                            words,
                            Instant.now());
                    owner.update(
                            "INSERT INTO reviews.check_person(workspace_id, check_id, provider_user_id) VALUES (?, ?, ?)",
                            workspaceId,
                            answer,
                            user);
                    owner.update("""
                            INSERT INTO reviews.evidence_person(workspace_id, evidence_id, provider_user_id)
                            SELECT workspace_id, id, ? FROM reviews.evidence
                            WHERE workspace_id = ? AND (check_id = ? OR finding_version_id = ?)
                            """, user, workspaceId, answer, finding);
                });
        return answer;
    }

    /** The place of each quote with a known writer, with its words or a dash: of the check and of the answer. */
    public List<String> quotes(UUID check, UUID answer) {
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForList("""
                SELECT path || ': ' || coalesce(quote, '-') FROM evidence
                WHERE workspace_id = ? AND check_id = ? AND writer_keys IS NOT NULL
                UNION ALL
                SELECT part_type || ' ' || part_key || ': ' || coalesce(quote, '-') FROM reviews.evidence
                WHERE workspace_id = ? AND check_id = ?
                """, String.class, workspaceId, check, workspaceId, answer);
    }

    public boolean has(UUID check) {
        return beans.getBean(CheckRepository.class).findById(check).isPresent();
    }
}
