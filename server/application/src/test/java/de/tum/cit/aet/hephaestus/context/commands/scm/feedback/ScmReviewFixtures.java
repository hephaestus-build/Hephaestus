package de.tum.cit.aet.hephaestus.context.commands.scm.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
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
    private final PeopleRegistry people;
    private final TransactionTemplate transactions;
    private final ObjectMapper mapper;

    public ScmReviewFixtures(
            JdbcTemplate jdbc, PeopleRegistry people, TransactionTemplate transactions, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.people = people;
        this.transactions = transactions;
        this.mapper = mapper;
    }

    public record Recorded(
            UUID reviewId, UUID checkId, UUID problemId, UUID findingId, long itemId, long developerId) {}

    /** A stored issue of any tool, as far as a recorded review needs it. */
    public record Work(
            long id,
            long repositoryId,
            ProviderUser author,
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

    public Recorded result(long workspaceId, long connectionId, Issue issue, String version, Instant at) {
        return result(workspaceId, connectionId, Work.of(issue), version, at);
    }

    public Recorded result(long workspaceId, long connectionId, Work issue, String version, Instant at) {
        return Objects.requireNonNull(transactions.execute(status -> {
            ProviderUser author = issue.author();
            long developer = people.ensureHuman(
                            new PersonIdentity(author.getServerId(), Long.toString(author.getNativeId()), null),
                            author.getName() == null ? author.getLogin() : author.getName())
                    .requireAccountId();
            jdbc.update(
                    "INSERT INTO"
                            + " membership(workspace_id,account_id,role,hidden,review_selected,joined_at)"
                            + " VALUES (?,?,'MEMBER',false,false,?) ON CONFLICT DO NOTHING",
                    workspaceId,
                    developer,
                    Timestamp.from(at));
            var repository = StoredWorkFixtures.selectPlace(workspaceId, connectionId, issue.repositoryId());
            var item = StoredWorkFixtures.selectWork(workspaceId, repository.itemId(), issue.id());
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
            definition.put("commentAtPlace", false);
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
                    item.itemId(),
                    item.itemId(),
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
                    item.itemId(),
                    item.itemId(),
                    workspaceId,
                    version);
            String quote = issue.body() == null || issue.body().isBlank() ? issue.title() : issue.body();
            jdbc.update(
                    "INSERT INTO"
                            + " review_check(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,revision,about_account_id,about_role,outcome,summary,explanation,source_kinds,recorded_at)"
                            + " VALUES (?,?,?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,?,'AUTHOR','NOT_MET','Work needs trackable steps','The fixture work"
                            + " contains no trackable steps.',ARRAY['scm.issue.core'],?)",
                    result,
                    workspaceId,
                    review,
                    practiceId,
                    versionId,
                    item.itemId(),
                    item.itemId(),
                    workspaceId,
                    version,
                    developer,
                    Timestamp.from(at));
            jdbc.update(
                    "INSERT INTO problem(id,workspace_id,item_id,practice_id,about_account_id,about_role,key)"
                            + " VALUES (?,?,?,?,?,'AUTHOR','trackable-steps')",
                    problem,
                    workspaceId,
                    item.itemId(),
                    practiceId,
                    developer);
            var finding = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO"
                            + " finding(id,check_id,problem_id,workspace_id,position,severity,statement,explanation,basis)"
                            + " VALUES (?,?,?,?,0,'MAJOR','Work needs trackable steps','The fixture work contains no"
                            + " trackable steps.',?::jsonb)",
                    finding,
                    result,
                    problem,
                    workspaceId,
                    "{\"type\":\"state\",\"explanation\":\"The full issue description has no trackable steps.\"}");
            jdbc.update(
                    "INSERT INTO"
                            + " evidence(id,workspace_id,check_id,problem_id,ordinal,use,item_id,revision,source,source_path,path,from_pos,to_pos,quote,digest,source_digest)"
                            + " VALUES (?,?,?,?,0,'CLAIM',?,?,'scm.issue.core',?,?,1,?,?,?,?)",
                    UUID.randomUUID(),
                    workspaceId,
                    result,
                    problem,
                    item.itemId(),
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
                    item.itemId());
            return new Recorded(review, result, problem, finding, item.itemId(), developer);
        }));
    }

    private void delivered(ApplicationContext context, long workspace, Work issue, String revision, String ref) {
        var recorded = result(workspace, WorkspaceTestFixtures.sourceId(workspace), issue, revision, Instant.now());
        ReviewIntegrationData.comment(
                context.getBean(FixtureSql.class),
                context.getBean(ItemPlans.class),
                context.getBean(ItemSends.class),
                workspace,
                recorded.itemId(),
                recorded.reviewId(),
                revision,
                Long.toString(recorded.developerId()),
                recorded.problemId(),
                recorded.findingId(),
                ref);
    }

    public record SharedComment(
            long first, long second, String ref, @Nullable String sibling) {
        public void assertTakenBack(boolean inFirst, boolean inSecond) {
            assertReceipt(ref, inFirst, inSecond);
            if (sibling != null) assertReceipt(sibling, false, false);
        }

        private void assertReceipt(String receipt, boolean inFirst, boolean inSecond) {
            assertThat(PostgreSQLTestContainer.ownerJdbc()
                            .queryForList(
                                    "SELECT took_back FROM feedback_plan WHERE workspace_id IN (?,?) AND receipt=?"
                                            + " ORDER BY (workspace_id=?) DESC",
                                    Boolean.class,
                                    first,
                                    second,
                                    receipt,
                                    first))
                    .containsExactly(inFirst, inSecond);
        }
    }

    /** The author of the issue that {@link #deliveredToBoth} records feedback for. */
    public static ProviderUser author(ApplicationContext context, IdentityProvider provider) {
        return TestUserFactory.ensureUser(
                context.getBean(FixtureSql.class),
                context.getBean(ProviderUserRepository.class),
                "issue-author",
                7312345L,
                provider);
    }

    public static SharedComment deliveredToBoth(
            ApplicationContext context,
            long workspace,
            StoredWorkFixtures.Place place,
            Work issue,
            String ref,
            @Nullable String sibling) {
        var workspaceCopy = WorkspaceTestFixtures.activeWorkspace("also-" + UUID.randomUUID());
        workspaceCopy.setAccountLogin(place.path().substring(0, place.path().lastIndexOf('/')));
        var other = context.getBean(WorkspaceRepository.class).save(workspaceCopy);
        var connections = context.getBean(ConnectionRepository.class);
        var provider = context.getBean(IdentityProviderRepository.class)
                .findById(issue.author().getServerId())
                .orElseThrow();
        if (provider.getType() == IdentityProviderType.GITHUB)
            WorkspaceTestFixtures.connectGitHubApp(connections, other, 7312346L);
        else WorkspaceTestFixtures.connectGitLab(connections, other, provider.getServerUrl(), other.getId());
        var fixtures = new ScmReviewFixtures(
                context.getBean(JdbcTemplate.class),
                context.getBean(PeopleRegistry.class),
                context.getBean(TransactionTemplate.class),
                context.getBean(ObjectMapper.class));
        var comment = new SharedComment(workspace, Objects.requireNonNull(other.getId()), ref, sibling);
        StoredWorkFixtures.connect(
                PostgreSQLTestContainer.ownerJdbc(),
                comment.second(),
                WorkspaceTestFixtures.sourceId(comment.second()),
                place);
        for (long owner : new long[] {workspace, comment.second()}) {
            String revision = "fixture:" + UUID.randomUUID();
            fixtures.delivered(context, owner, issue, revision, ref);
            if (sibling != null) fixtures.delivered(context, owner, issue, revision, sibling);
        }
        comment.assertTakenBack(false, false);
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
