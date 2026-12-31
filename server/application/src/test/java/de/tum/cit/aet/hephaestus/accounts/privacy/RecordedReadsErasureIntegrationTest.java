package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.mentoring.basis.SourceKind;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationBasis.Source;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationTurnClaims;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationTurnContextStore;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * #6506: a person's erasure takes a colleague's answer when the attempt could read work of the person, as the record of
 * the attempt names it, and leaves the other answers. Each colleague asks once and has one conversation.
 */
class RecordedReadsErasureIntegrationTest extends BaseIntegrationTest {
    private static final String TEAM = "T-READS";
    private static final String CHANNEL = "C-READS";
    private static final long PERSONS_ISSUE = 997101L;
    private static final long COLLEAGUES_ISSUE = 997102L;
    private static final long ISSUE_WITH_A_COMMENT_OF_THE_PERSON = 997103L;
    private static final long PULL_REQUEST_OF_THE_PERSONS_COMMIT = 997104L;
    private static final long PULL_REQUEST_OF_A_COLLEAGUES_COMMIT = 997105L;
    private static final long PULL_REQUEST_OF_AN_UNLINKED_COMMIT = 997106L;
    private static final long PULL_REQUEST_OF_AN_ERASED_CO_AUTHOR = 997107L;
    private static final long PULL_REQUEST_THAT_THE_PERSON_COMMITTED = 997108L;
    private static final long PERSONS_REPOSITORY = 997201L;
    private static final long COLLEAGUES_REPOSITORY = 997202L;
    private static final long REPOSITORY_OF_AN_UNLINKED_COMMIT = 997204L;
    /** No row names it, also no item of the person. */
    private static final long REPOSITORY_THAT_IS_GONE = 997203L;

    /** Holds the work, and no commit of anybody. */
    private static final long REPOSITORY_OF_THE_WORK = 997205L;

    private static final long PERSONS_THREAD = 997301L;
    private static final long COLLEAGUES_THREAD = 997302L;
    private static final long THREAD_THAT_LOST_A_MESSAGE = 997303L;
    private static final long NOT_STORED = 997999L;

    @Autowired
    private PersonDataService service;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository links;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private UserRepository users;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipRepository memberships;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTurnClaims claims;

    @Autowired
    private ConversationTurnContextStore contexts;

    @Autowired
    private RecordedScmWork work;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private long workspaceId;
    private long provider;
    private long target;
    private long other;
    private List<PersonIdentity> person = List.of();

    /** The answers by the case that they are, in the order of the questions. */
    private final Map<String, ConversationTurn> answered = new LinkedHashMap<>();

    @BeforeEach
    void seedWork() {
        var github = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITHUB, "https://recorded-reads.example.test"));
        // Other tests register the same Slack.
        transactions.executeWithoutResult(status -> providers.registerSourceInstance("SLACK", "https://slack.com"));
        var slack = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseThrow();
        provider = Objects.requireNonNull(github.getId());
        target = Objects.requireNonNull(users.saveAndFlush(TestUserFactory.createUser(42L, "target", github))
                .getId());
        other = Objects.requireNonNull(users.saveAndFlush(TestUserFactory.createUser(84L, "other", github))
                .getId());
        person = List.of(
                new PersonIdentity(provider, "42", null),
                new PersonIdentity(Objects.requireNonNull(slack.getId()), "U1", TEAM));
        workspaceId = workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("recorded-reads"))
                .getId();
        var connection = new Connection(workspaceId, IntegrationKind.SLACK, new SlackConfig(TEAM, null, null));
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(connection);
        jdbc.update(
                "INSERT INTO slack.channel_consent_event (workspace_id, slack_channel_id, to_state, created_at)"
                        + " VALUES (?, ?, 'ACTIVE', now())",
                workspaceId,
                CHANNEL);
        // The seeder resolves no foreign keys.
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = 'replica'");
            var rows = new SchemaRowSeeder(jdbc);
            for (long repository : List.of(PERSONS_REPOSITORY, COLLEAGUES_REPOSITORY)) {
                boolean persons = repository == PERSONS_REPOSITORY;
                rows.insert(
                        "github.repository",
                        Map.of("id", repository, "native_id", repository, "provider_id", provider));
                rows.insert(
                        "git_commit",
                        Map.of(
                                "id",
                                repository,
                                "repository_id",
                                repository,
                                "sha",
                                (persons ? "a" : "b").repeat(40),
                                "author_id",
                                persons ? target : other));
            }
            rows.insert(
                    "github.repository",
                    Map.of("id", REPOSITORY_OF_THE_WORK, "native_id", REPOSITORY_OF_THE_WORK, "provider_id", provider));
            for (long issue : List.of(
                    PERSONS_ISSUE,
                    COLLEAGUES_ISSUE,
                    ISSUE_WITH_A_COMMENT_OF_THE_PERSON,
                    PULL_REQUEST_OF_THE_PERSONS_COMMIT,
                    PULL_REQUEST_OF_A_COLLEAGUES_COMMIT,
                    PULL_REQUEST_OF_AN_UNLINKED_COMMIT,
                    PULL_REQUEST_OF_AN_ERASED_CO_AUTHOR,
                    PULL_REQUEST_THAT_THE_PERSON_COMMITTED))
                rows.insert(
                        issue < PULL_REQUEST_OF_THE_PERSONS_COMMIT ? "github.issue" : "github.pull_request",
                        Map.of(
                                "id",
                                issue,
                                "native_id",
                                issue,
                                "provider_id",
                                provider,
                                // Only the commit makes the first repository one of the person.
                                "repository_id",
                                REPOSITORY_OF_THE_WORK,
                                "number",
                                (int) (issue % 100),
                                "state",
                                "OPEN",
                                "author_id",
                                issue == PERSONS_ISSUE ? target : other));
            rows.insert(
                    "github.comment",
                    Map.of(
                            "id",
                            ISSUE_WITH_A_COMMENT_OF_THE_PERSON,
                            "provider_id",
                            provider,
                            "issue_id",
                            ISSUE_WITH_A_COMMENT_OF_THE_PERSON,
                            "author_id",
                            target));
            for (long pullRequest : List.of(
                    PULL_REQUEST_OF_THE_PERSONS_COMMIT,
                    PULL_REQUEST_OF_A_COLLEAGUES_COMMIT,
                    PULL_REQUEST_OF_AN_UNLINKED_COMMIT,
                    PULL_REQUEST_OF_AN_ERASED_CO_AUTHOR,
                    PULL_REQUEST_THAT_THE_PERSON_COMMITTED)) {
                rows.insert(
                        "git_commit",
                        Map.of(
                                "id",
                                pullRequest,
                                "repository_id",
                                NOT_STORED,
                                "sha",
                                Long.toString(pullRequest).concat("c".repeat(34))));
                rows.insert(
                        "github.pull_request_commit", Map.of("commit_id", pullRequest, "pull_request_id", pullRequest));
            }
            jdbc.update("UPDATE git_commit SET author_id = ? WHERE id = ?", other, PULL_REQUEST_OF_AN_ERASED_CO_AUTHOR);
            rows.insert(
                    "commit_contributor",
                    Map.of(
                            "commit_id",
                            PULL_REQUEST_OF_AN_ERASED_CO_AUTHOR,
                            "role",
                            "CO_AUTHOR",
                            "email",
                            "co@author.test"));
            rows.insert(
                    "github.repository",
                    Map.of(
                            "id",
                            REPOSITORY_OF_AN_UNLINKED_COMMIT,
                            "native_id",
                            REPOSITORY_OF_AN_UNLINKED_COMMIT,
                            "provider_id",
                            provider));
            rows.insert(
                    "git_commit",
                    Map.of(
                            "id",
                            REPOSITORY_OF_AN_UNLINKED_COMMIT,
                            "repository_id",
                            REPOSITORY_OF_AN_UNLINKED_COMMIT,
                            "sha",
                            "d".repeat(40)));
            thread(rows, PERSONS_THREAD, "U1", 1);
            thread(rows, COLLEAGUES_THREAD, "U2", 1);
            thread(rows, THREAD_THAT_LOST_A_MESSAGE, "U2", 2);
        });
    }

    private void thread(SchemaRowSeeder rows, long id, String author, int everStored) {
        String ts = id + ".000001";
        rows.insert(
                "slack.thread",
                Map.of(
                        "id",
                        id,
                        "workspace_id",
                        workspaceId,
                        "slack_channel_id",
                        CHANNEL,
                        "slack_thread_ts",
                        ts,
                        "message_count",
                        everStored));
        rows.insert(
                "slack.message",
                Map.of(
                        "id",
                        id,
                        "workspace_id",
                        workspaceId,
                        "slack_team_id",
                        TEAM,
                        "slack_channel_id",
                        CHANNEL,
                        "slack_ts",
                        ts,
                        "author_slack_user_id",
                        author,
                        "text",
                        "Words of " + author));
    }

    @Test
    void shouldTakeOnlyTheAnswersWhoseAttemptCouldReadWorkOfThePerson() {
        fetched("the person's issue", peopleOn(PERSONS_ISSUE));
        fetched("a colleague's issue", peopleOn(COLLEAGUES_ISSUE));
        fetched("an issue with a comment of the person", peopleOn(ISSUE_WITH_A_COMMENT_OF_THE_PERSON));
        // GitHub or GitLab deletes the comment after the read, so nothing else links the issue to the person.
        jdbc.update("DELETE FROM github.comment WHERE id = ?", ISSUE_WITH_A_COMMENT_OF_THE_PERSON);
        fetched("a pull request with a commit of the person", peopleOn(PULL_REQUEST_OF_THE_PERSONS_COMMIT));
        fetched("a pull request with a commit of a colleague", peopleOn(PULL_REQUEST_OF_A_COLLEAGUES_COMMIT));
        fetched("a pull request that the person committed", peopleOn(PULL_REQUEST_THAT_THE_PERSON_COMMITTED));
        // A later sync links the people of the commits.
        jdbc.update("UPDATE git_commit SET author_id = ? WHERE id = ?", target, PULL_REQUEST_OF_THE_PERSONS_COMMIT);
        jdbc.update("UPDATE git_commit SET author_id = ? WHERE id = ?", other, PULL_REQUEST_OF_A_COLLEAGUES_COMMIT);
        jdbc.update(
                "UPDATE git_commit SET author_id = ?, committer_id = ? WHERE id = ?",
                other,
                target,
                PULL_REQUEST_THAT_THE_PERSON_COMMITTED);
        fetched("a pull request with a commit that nobody is linked to", peopleOn(PULL_REQUEST_OF_AN_UNLINKED_COMMIT));
        fetched("a pull request with a co-author who is erased", peopleOn(PULL_REQUEST_OF_AN_ERASED_CO_AUTHOR));
        // The provider names the account while the erasure runs, so the row of the co-author goes.
        jdbc.update("DELETE FROM commit_contributor WHERE commit_id = ?", PULL_REQUEST_OF_AN_ERASED_CO_AUTHOR);
        jdbc.update(
                "UPDATE git_commit SET authored_text_erased = true WHERE id = ?", PULL_REQUEST_OF_AN_ERASED_CO_AUTHOR);
        fetched("a pull request that is gone", source(SourceKind.SCM_ITEM, NOT_STORED));
        fetched("the person's thread", source(SourceKind.CHAT_THREAD, PERSONS_THREAD));
        fetched("a colleague's thread", source(SourceKind.CHAT_THREAD, COLLEAGUES_THREAD));
        fetched("a thread that lost a message", source(SourceKind.CHAT_THREAD, THREAD_THAT_LOST_A_MESSAGE));
        fetched("a thread that is gone", source(SourceKind.CHAT_THREAD, NOT_STORED));
        loaded("a repository with the person's commit", PERSONS_REPOSITORY);
        loaded("a colleague's repository", COLLEAGUES_REPOSITORY);
        loaded("a repository with a commit that nobody is linked to", REPOSITORY_OF_AN_UNLINKED_COMMIT);
        loaded("a repository that is gone", REPOSITORY_THAT_IS_GONE);
        // The document names its items too, and none is the person's.
        fetched("a colleague's issue in the person's repository", source(SourceKind.REPOSITORY, PERSONS_REPOSITORY));
        answer(
                "a listed issue in a file that the attempt never opened",
                turn -> bindArchive(turn, peopleOn(PERSONS_ISSUE)));
        answer("nothing of anyone", turn -> bindArchive(turn));
        answer("an attempt from before the record", turn -> {});
        UUID stored = result();
        UUID gone = new UUID(stored.getMostSignificantBits() ^ 1L, stored.getLeastSignificantBits());
        fetched("a result that is gone", Source.of(SourceKind.RESULT, gone, ""));
        fetched("a stored result", Source.of(SourceKind.RESULT, stored, ""));
        fetched("feedback that is gone", Source.of(SourceKind.FEEDBACK, UUID.randomUUID(), ""));
        fetched("stored feedback", Source.of(SourceKind.FEEDBACK, feedbackShownIn("a colleague's issue"), ""));
        UUID shown = feedbackShownIn("the person's issue");
        fetched("feedback that a taken answer showed", Source.of(SourceKind.FEEDBACK, shown, ""));

        erase();

        assertThat(answered.keySet().stream().filter(this::taken))
                .containsExactlyInAnyOrder(
                        "the person's issue",
                        "an issue with a comment of the person",
                        "a pull request with a commit of the person",
                        "a pull request that the person committed",
                        "a pull request with a commit that nobody is linked to",
                        "a pull request with a co-author who is erased",
                        "a pull request that is gone",
                        "the person's thread",
                        "a thread that lost a message",
                        "a thread that is gone",
                        "a repository with the person's commit",
                        "a repository with a commit that nobody is linked to",
                        "a repository that is gone",
                        "an attempt from before the record",
                        "a result that is gone",
                        "feedback that is gone",
                        "feedback that a taken answer showed");
        assertThat(jdbc.queryForObject(
                        "SELECT count(DISTINCT source_id) FROM text_source"
                                + " WHERE source_kind = 'PERSON' AND workspace_id = ?",
                        Integer.class,
                        workspaceId))
                .as("only the colleague is still named")
                .isOne();
    }

    private void erase() {
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        UUID request = service.preview(adminId, null, person).request().getId();
        service.requestErasure(request, adminId, true, false);
        service.run(request);
        assertThat(service.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    private boolean taken(String question) {
        var turn = Objects.requireNonNull(answered.get(question));
        var answers = ConversationLedgerFixtures.turnEntries(entityManager, workspaceId, turn.getId()).stream()
                .filter(entry -> entry.getKind() == ConversationEntry.Kind.ANSWER)
                .toList();
        assertThat(answers).hasSize(2);
        assertThat(answers.stream().map(ConversationEntry::isRedacted).distinct())
                .as(question)
                .hasSize(1);
        return answers.getFirst().isRedacted();
    }

    private void fetched(String question, Source... sources) {
        answer(question, turn -> {
            bindArchive(turn);
            contexts.bindFetch(workspaceId, turn.getId(), List.of(sources));
        });
    }

    private void loaded(String question, long repository) {
        answer(question, turn -> {
            bindArchive(turn);
            contexts.bindLoad(workspaceId, turn.getId(), SourceKind.REPOSITORY, repository, "c".repeat(40));
        });
    }

    private void bindArchive(ConversationTurn turn, Source... sources) {
        assertThat(contexts.bindSources(workspaceId, turn.getId(), List.of(sources)))
                .isTrue();
    }

    private Source[] peopleOn(long issue) {
        var people = Objects.requireNonNull(work.peopleOn(List.of(issue)).get(issue));
        return Stream.concat(
                        people.stream().map(id -> source(SourceKind.PERSON, id)),
                        work.withUnlinkedAuthors(List.of(issue)).stream().map(id -> source(SourceKind.SCM_ITEM, id)))
                .toArray(Source[]::new);
    }

    private static Source source(SourceKind kind, long id) {
        return new Source(kind, id, "inputs/context/activity.json");
    }

    /** A colleague asks, the server releases the sources to the attempt, and the attempt ends with an answer. */
    private void answer(String question, Consumer<ConversationTurn> release) {
        long colleague = colleague();
        var membership = new Membership();
        membership.setWorkspace(workspaces.findById(workspaceId).orElseThrow());
        membership.setId(new Membership.Id(workspaceId, colleague));
        memberships.saveAndFlush(membership);
        var asked = turns.submit(
                workspaceId,
                conversations.findOrCreateMain(workspaceId, colleague).getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP,
                        question,
                        UUID.randomUUID().toString(),
                        null,
                        null));
        var turn = claims.claim(asked.turn());
        transactions.executeWithoutResult(status -> release.accept(turn));
        String path = "inputs/context/workspace.json";
        turns.end(
                workspaceId,
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(
                                ConversationLedgerFixtures.toolCall(
                                        ConversationLedgerFixtures.piId(),
                                        "read-1",
                                        "read",
                                        JsonNodeFactory.instance.objectNode().put("path", path)),
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(), "read-1", "read", "Words", false),
                                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "An answer.")),
                        null));
        answered.put(question, turn);
    }

    /** An account may write only with a linked identity. */
    private long colleague() {
        String subject = "90" + answered.size();
        var account = accounts.saveAndFlush(new Account("Colleague " + subject));
        var link = new Identity();
        link.setAccount(account);
        link.setProviderId(provider);
        link.setProviderUserKey(subject);
        link.setProviderTeamId("");
        links.saveAndFlush(link);
        return Objects.requireNonNull(account.getId());
    }

    private UUID result() {
        UUID id = UUID.randomUUID();
        seed(
                "result",
                Map.of(
                        "id",
                        id,
                        "workspace_id",
                        workspaceId,
                        "practice_version_id",
                        1L,
                        "revision",
                        "1",
                        "outcome",
                        "NOT_MET",
                        "summary",
                        "Words."));
        return id;
    }

    /** Feedback that the answer to {@code question} showed, so the answer holds its words. */
    private UUID feedbackShownIn(String question) {
        var turn = Objects.requireNonNull(answered.get(question));
        UUID feedback = UUID.randomUUID();
        seed(
                "feedback",
                Map.of(
                        "id",
                        feedback,
                        "workspace_id",
                        workspaceId,
                        "destination",
                        "CONVERSATION",
                        "state",
                        "DELIVERED",
                        "audience",
                        "OPEN",
                        "delivered_at",
                        Timestamp.from(Instant.now())));
        seed(
                "feedback_copy",
                Map.of(
                        "workspace_id",
                        workspaceId,
                        "feedback_id",
                        feedback,
                        "kind",
                        "CHAT_TURN",
                        "chat_state",
                        "POSTED",
                        "chat_posted_at",
                        Timestamp.from(Instant.now()),
                        "conversation_turn_id",
                        turn.getId(),
                        "conversation_entry_id",
                        ConversationLedgerFixtures.turnEntries(entityManager, workspaceId, turn.getId())
                                .getLast()
                                .getId()));
        return feedback;
    }

    private void seed(String table, Map<String, ?> values) {
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = 'replica'");
            new SchemaRowSeeder(jdbc).insert(table, values);
        });
    }
}
