package de.tum.cit.aet.hephaestus.actions.scm.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

public final class ScmReviewFixtures {
    private final JdbcTemplate jdbc;
    private final ItemIndexService items;
    private final PeopleRegistry people;
    private final TransactionTemplate transactions;
    private final ObjectMapper mapper;

    public ScmReviewFixtures(
            JdbcTemplate jdbc,
            ItemIndexService items,
            PeopleRegistry people,
            TransactionTemplate transactions,
            ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.items = items;
        this.people = people;
        this.transactions = transactions;
        this.mapper = mapper;
    }

    public record Recorded(UUID reviewId, UUID resultId, UUID problemId, long itemId, long developerId) {}

    /** A stored issue of any tool, as far as a recorded review needs it. */
    public record Work(
            long id,
            long repositoryId,
            User author,
            String title,
            @Nullable String body) {
        public static Work of(Issue issue) {
            return new Work(
                    issue.getId(),
                    Objects.requireNonNull(issue.getRepository()).getId(),
                    Objects.requireNonNull(issue.getAuthor()),
                    issue.getTitle(),
                    issue.getBody());
        }
    }

    public Recorded result(long workspaceId, @Nullable Long connectionId, Issue issue, String version, Instant at) {
        return result(workspaceId, connectionId, Work.of(issue), version, at);
    }

    public Recorded result(long workspaceId, @Nullable Long connectionId, Work issue, String version, Instant at) {
        return Objects.requireNonNull(transactions.execute(status -> {
            User author = issue.author();
            long developer = people.ensureHuman(
                            new PersonIdentity(author.getProviderId(), Long.toString(author.getNativeId()), null),
                            author.getName() == null ? author.getLogin() : author.getName())
                    .requireAccountId();
            jdbc.update(
                    "INSERT INTO"
                            + " membership(workspace_id,account_id,role,hidden,review_selected,joined_at)"
                            + " VALUES (?,?,'MEMBER',false,false,?) ON CONFLICT DO NOTHING",
                    workspaceId,
                    developer,
                    Timestamp.from(at));
            var root = new ItemRegistration(workspaceId, ScmItemEvents.REPOSITORY, issue.repositoryId(), null);
            long repositoryId = connectionId == null
                    ? retired(root, at)
                    : items.importRoot(root, connectionId).itemId();
            var child = new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, issue.id(), repositoryId);
            long itemId = connectionId == null
                    ? retired(child, at)
                    : items.upsert(child).itemId();
            long practiceId = sequence("practice");
            long versionId = sequence("practice_version");
            String slug = "fixture-" + UUID.randomUUID();
            var definition = mapper.createObjectNode();
            definition.put("name", "Trackable work");
            definition.putObject("reviewOn").putArray("events").add("scm.issue.updated");
            definition.withObject("/reviewOn").putObject("state");
            definition.putNull("appliesWhen");
            definition.put("about", "AUTHOR");
            var reads = definition.putObject("reads");
            reads.putArray("sources")
                    .addObject()
                    .put("source", "scm.issue.core")
                    .put("need", "REQUIRED");
            var reviewedBy = definition.putObject("reviewedBy");
            reviewedBy.put("by", "HEPHAESTUS");
            reviewedBy.putNull("humanReason");
            reviewedBy.putArray("limits");
            definition.put("criteria", "Break work into trackable steps.");
            definition.putNull("script");
            definition.put("lineNotes", false);
            var guidance = definition.putObject("guidance");
            for (String key : new String[] {"whyItMatters", "whatGoodLooksLike", "goingWell", "visual", "guide"})
                guidance.putNull(key);
            jdbc.update(
                    "INSERT INTO"
                            + " practice(id,workspace_id,slug,kind,position,current_version_id,created_at)"
                            + " VALUES (?,?,?,'scm.issue',0,?,?)",
                    practiceId,
                    workspaceId,
                    slug,
                    versionId,
                    Timestamp.from(at));
            jdbc.update(
                    "INSERT INTO"
                            + " practice_version(id,workspace_id,practice_id,number,definition,created_at)"
                            + " VALUES (?,?,?,1,?::jsonb,?)",
                    versionId,
                    workspaceId,
                    practiceId,
                    definition.toString(),
                    Timestamp.from(at));
            UUID review = UUID.randomUUID();
            UUID result = UUID.randomUUID();
            UUID problem = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO"
                            + " review(id,workspace_id,item_id,item_kind,kind,item_version,origin,requested_by_id,status,rollout_revision,ordered_at,created_at,admitted_at,completed_at,checks,version_kind,audience)"
                            + " VALUES (?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),'ITEM',?,'REQUEST',?,'COMPLETE',0,?,?,?,?, '{}'::jsonb,'ITEM_REVISION','PERSONAL')",
                    review,
                    workspaceId,
                    itemId,
                    itemId,
                    workspaceId,
                    version,
                    developer,
                    Timestamp.from(at),
                    Timestamp.from(at),
                    Timestamp.from(at),
                    Timestamp.from(at));
            jdbc.update(
                    "INSERT INTO"
                            + " review_practice(review_id,practice_id,workspace_id,practice_version_id,status)"
                            + " VALUES (?,?,?,?,'DONE')",
                    review,
                    practiceId,
                    workspaceId,
                    versionId);
            jdbc.update(
                    "INSERT INTO review_item(workspace_id,review_id,practice_id,item_id,item_kind,item_version,state) VALUES"
                            + " (?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'LISTED')",
                    workspaceId,
                    review,
                    practiceId,
                    itemId,
                    itemId,
                    workspaceId,
                    version);
            String quote = issue.body() == null || issue.body().isBlank() ? issue.title() : issue.body();
            jdbc.update(
                    "INSERT INTO"
                            + " result(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,revision,about_account_id,about_role,outcome,summary,explanation,source_kinds,evidence_version,recorded_at)"
                            + " VALUES (?,?,?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,?,'AUTHOR','NOT_MET','Work needs trackable steps','The fixture work"
                            + " contains no trackable steps.',ARRAY['scm.issue.core'],1,?)",
                    result,
                    workspaceId,
                    review,
                    practiceId,
                    versionId,
                    itemId,
                    itemId,
                    workspaceId,
                    version,
                    developer,
                    Timestamp.from(at));
            jdbc.update(
                    "INSERT INTO problem(id,workspace_id,item_id,practice_id,about_account_id,about_role,key)"
                            + " VALUES (?,?,?,?,?,'AUTHOR','trackable-steps')",
                    problem,
                    workspaceId,
                    itemId,
                    practiceId,
                    developer);
            jdbc.update(
                    "INSERT INTO"
                            + " sighting(result_id,problem_id,workspace_id,seen,position,severity,statement,explanation,basis)"
                            + " VALUES (?,?,?,true,0,'MAJOR','Work needs trackable steps','The fixture work contains no"
                            + " trackable steps.',?::jsonb)",
                    result,
                    problem,
                    workspaceId,
                    "{\"type\":\"state\",\"explanation\":\"The full issue description has no trackable steps.\"}");
            jdbc.update(
                    "INSERT INTO"
                            + " evidence(id,workspace_id,result_id,problem_id,ordinal,use,item_id,revision,source,source_path,path,from_pos,to_pos,quote,digest,source_digest)"
                            + " VALUES (?,?,?,?,0,'CLAIM',?,?,'scm.issue.core',?,?,1,?,?,?,?)",
                    UUID.randomUUID(),
                    workspaceId,
                    result,
                    problem,
                    itemId,
                    version,
                    "inputs/context/description.md",
                    "inputs/context/description.md",
                    quote.lines().count(),
                    quote,
                    hash(quote),
                    hash(quote));
            jdbc.update(
                    "UPDATE review_item SET state='JUDGED' WHERE workspace_id=? AND review_id=? AND"
                            + " practice_id=? AND item_id=?",
                    workspaceId,
                    review,
                    practiceId,
                    itemId);
            return new Recorded(review, result, problem, itemId, developer);
        }));
    }

    /** A receipt can outlive the import. The upgrade retired both the unbound repository and its issues. */
    private long retired(ItemRegistration item, Instant at) {
        return Objects.requireNonNull(jdbc.queryForObject(
                """
                INSERT INTO item(workspace_id, kind, source_id, parent_id, created_at, removed_at)
                VALUES (?, ?, ?, ?, ?, ?) RETURNING id
                """,
                Long.class,
                item.workspaceId(),
                item.kind().value(),
                item.sourceId(),
                item.parentId(),
                Timestamp.from(at),
                Timestamp.from(at)));
    }

    private void delivered(
            long workspaceId, @Nullable Long connectionId, Work issue, String ref, @Nullable String url, Instant at) {
        var recorded = result(workspaceId, connectionId, issue, "fixture:" + UUID.randomUUID(), at);
        UUID feedback = FeedbackIds.onWork(workspaceId, recorded.reviewId(), recorded.developerId());
        UUID copy = FeedbackIds.copy(feedback, FeedbackCopyKind.SUMMARY, 0);
        transactions.executeWithoutResult(status -> {
            jdbc.update(
                    "INSERT INTO"
                            + " feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,checks,created_at,delivered_at)"
                            + " VALUES (?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'ON_WORK','DELIVERED','Fixture feedback','{}'::jsonb,?,?)",
                    feedback,
                    workspaceId,
                    recorded.reviewId(),
                    recorded.itemId(),
                    recorded.itemId(),
                    workspaceId,
                    recorded.developerId(),
                    Timestamp.from(at),
                    Timestamp.from(at));
            jdbc.update(
                    "INSERT INTO"
                            + " text_source(id,workspace_id,feedback_id,result_id,problem_id,person_account_id,ordinal)"
                            + " VALUES (?,?,?,?,?,?,0)",
                    UUID.randomUUID(),
                    workspaceId,
                    feedback,
                    recorded.resultId(),
                    recorded.problemId(),
                    recorded.developerId());
        });
        // The owner connection must see the committed feedback before it inserts the receipt.
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        """
                WITH sample (id,workspace_id,feedback_id,kind,position,state,write_started_at,write_key,write_marker,external_ref,external_url,created_at,posted_at) AS (
                 VALUES (CAST(? AS uuid),?,CAST(? AS uuid),'SUMMARY',0,'POSTED',CAST(? AS timestamptz),?,?,?,?,CAST(? AS timestamptz),CAST(? AS timestamptz))
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position,created_at)
                 SELECT id,workspace_id,feedback_id,kind,position,created_at FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_started_at,write_key,write_marker,external_ref,external_url,posted_at)
                SELECT id,workspace_id,feedback_id,'PRESENT','PRESENT',
                       state,write_started_at,write_key,write_marker,external_ref,external_url,posted_at FROM sample JOIN stored USING(id)
                """,
                        copy,
                        workspaceId,
                        feedback,
                        Timestamp.from(at),
                        copy.toString(),
                        FeedbackTestMarkers.copyMarker(copy),
                        ref,
                        url,
                        Timestamp.from(at),
                        Timestamp.from(at));
    }

    public record SharedComment(long first, long second, String ref) {
        public void assertSeen(String seen) {
            assertThat(PostgreSQLTestContainer.ownerJdbc()
                            .queryForList(
                                    "SELECT workspace_id FROM comment_placement WHERE workspace_id IN (?,?) AND external_ref=? AND seen=?",
                                    Long.class,
                                    first,
                                    second,
                                    ref,
                                    seen))
                    .containsExactlyInAnyOrder(first, second);
        }
    }

    public static SharedComment deliveredToBoth(
            ApplicationContext context, long workspace, Issue issue, IdentityProvider provider, String ref) {
        issue.setAuthor(author(context, provider));
        return deliveredToBoth(context, workspace, Work.of(issue), ref);
    }

    /** The author of the issue that {@link #deliveredToBoth} records feedback for. */
    public static User author(ApplicationContext context, IdentityProvider provider) {
        return TestUserFactory.ensureUser(context.getBean(UserRepository.class), "issue-author", 7312345L, provider);
    }

    public static SharedComment deliveredToBoth(ApplicationContext context, long workspace, Work issue, String ref) {
        var other = context.getBean(WorkspaceRepository.class)
                .save(WorkspaceTestFixtures.activeWorkspace("also-" + UUID.randomUUID()));
        var fixtures = new ScmReviewFixtures(
                context.getBean(JdbcTemplate.class),
                context.getBean(ItemIndexService.class),
                context.getBean(PeopleRegistry.class),
                context.getBean(TransactionTemplate.class),
                context.getBean(ObjectMapper.class));
        var comment = new SharedComment(workspace, Objects.requireNonNull(other.getId()), ref);
        fixtures.delivered(workspace, WorkspaceTestFixtures.sourceId(workspace), issue, ref, null, Instant.now());
        // The second workspace has a receipt but no connection to the repository.
        fixtures.delivered(comment.second(), null, issue, ref, null, Instant.now());
        comment.assertSeen("PRESENT");
        return comment;
    }

    private long sequence(String table) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT nextval(pg_get_serial_sequence(?, 'id'))", Long.class, table));
    }

    private static String hash(String text) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
