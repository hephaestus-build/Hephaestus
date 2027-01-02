package de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.planning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ReadingContract;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncPhase;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncProgress;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReaderListing;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncContextProvider.SyncContext;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncTargetTestBuilder;
import de.tum.cit.aet.hephaestus.context.entities.relations.ItemRelations;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubApp;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanning;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanningQueries;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanningRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanningTables;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWrites;
import de.tum.cit.aet.hephaestus.context.sync.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.context.sync.workspace.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

class GitHubPlanningIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ItemReaders readers;

    @Autowired
    private ItemRelations relations;

    @Autowired
    private SyncTargetProvider targets;

    @Autowired
    private AutowireCapableBeanFactory beans;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private static final ItemParts.Page PAGE = new ItemParts.Page(0, 10);
    private final ArrayDeque<ClientResponse> answers = new ArrayDeque<>();
    private final GitHubApp app = mock();
    private long workspace;
    private long connection;
    private long other;
    private long account;
    private long server;
    private long monitor;
    private long member;
    private final GitHubPlanningEvents events = new GitHubPlanningEvents();
    private GitHubPlanningSync sync;

    @BeforeEach
    void connect(
            @Autowired IdentityRepository identities,
            @Autowired SourceWrites writes,
            @Autowired ConnectionLocks locks,
            @Autowired GitHubPlanningRepository repository) {
        var provider = ensureGitHubProvider();
        server = Objects.requireNonNull(provider.getId());
        var reader = userRepository.save(TestUserFactory.createUser(760091L, "planner", provider));
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, reader);
        account = accountId(reader);
        var here = createWorkspace("plans", "Plans", "plans", AccountType.ORG, reader);
        var there = createWorkspace("without-plans", "Without plans", "plans", AccountType.ORG, reader);
        connectActivitySource(here, provider);
        connectActivitySource(there, provider);
        workspace = Objects.requireNonNull(here.getId());
        other = Objects.requireNonNull(there.getId());
        connection = WorkspaceTestFixtures.sourceId(workspace);
        var source = mock(SyncTargetProvider.class);
        var target = SyncTargetTestBuilder.syncTarget()
                .scopeId(workspace)
                .connectionId(connection)
                .nativeId(71L)
                .repositoryNameWithOwner("plans/site")
                .build();
        when(source.getSyncSession(workspace, IntegrationKind.GITHUB))
                .thenReturn(Optional.of(new SyncSession(
                        workspace,
                        "plans",
                        "Plans",
                        "plans",
                        workspace,
                        null,
                        List.of(target),
                        new SyncContext(workspace, "plans", "Plans", workspace),
                        connection)));
        var calls = mock(GitHubCalls.class);
        var stub = GitHubCallsFixture.over((request, next) -> Mono.just(answers.removeFirst()), "token");
        when(calls.ofWorkspace(eq(workspace), any(ConnectionFencingToken.class)))
                .thenReturn(GitHubCallsFixture.ofToken(stub, "token"));
        when(app.permissions(workspace)).thenReturn(new GitHubApp.Permissions(true, true, true));
        sync = new GitHubPlanningSync(app, calls, source, writes, locks, repository);
    }

    private ItemParts.Authorized select() {
        var place = StoredWorkFixtures.place(jdbc, ensureGitHubProvider(), "plans/site", 71, "PRIVATE");
        monitor = StoredWorkFixtures.connect(jdbc, workspace, connection, place);
        var issue = StoredWorkFixtures.work(jdbc, place, false, 3, "Decision", "Details");
        StoredWorkFixtures.change(jdbc, issue, Map.of("node_id", "I"));
        member = issue.select(workspace, connection).itemId();
        access(true);
        return readers.bind(workspace, connection, account, ItemReaders.Purpose.VIEW);
    }

    private void access(boolean read) {
        targets.recordRepositoryReaders(
                targets.beginReadersProof(workspace, monitor, 71L, server),
                new ReaderListing.Listed(read ? Set.of(760091L) : Set.of()));
    }

    private void deliver(EventHandler handler, String payload) {
        beans.autowireBean(handler);
        var steps = mock(EventSteps.class);
        when(steps.claimEvent()).thenReturn(true);
        when(steps.claim("project-visibility")).thenReturn(true);
        when(steps.claim("project-withdrawal.P")).thenReturn(true);
        assertThat(handler.handle(
                        new Event("github", handler.eventName(), workspace, Instant.now(), payload, null, connection),
                        steps))
                .isInstanceOf(EventHandler.Answer.Done.class);
        assertThat(answers).isEmpty();
    }

    private void answer(String data) {
        answers.add(ClientResponse.create(HttpStatus.OK)
                .header("Content-Type", "application/json")
                .body("{\"data\":" + data + "}")
                .build());
    }

    private static String page(String... rows) {
        return "{\"totalCount\":" + rows.length + ",\"pageInfo\":{\"hasNextPage\":false},\"nodes\":["
                + String.join(",", rows) + "]}";
    }

    private static String node(String id, String field, String page) {
        return "{\"node\":{\"id\":\"" + id + "\",\"public\":true,\"updatedAt\":\"2026-03-04T00:00:00Z\",\"" + field
                + "\":" + page + "}}";
    }

    private void topic(String title) {
        topic(title, true, false);
    }

    private void topic(String title, boolean answered, boolean minimizedReply) {
        answersForTopic(title, answered, minimizedReply);
        deliver(events.discussionEvent(sync), "{\"repository\":{\"id\":71},\"discussion\":{\"node_id\":\"D\"}}");
    }

    private void answersForTopic(String title, boolean answered, boolean minimizedReply) {
        String choice = answered ? """
            "answer":{"id":"C"},"answerChosenBy":{"databaseId":760091},"answerChosenAt":"2026-03-04T00:00:00Z"
            """ : """
            "answer":null,"answerChosenBy":null,"answerChosenAt":null
            """;
        var data = """
                {"id":"D","number":8,"title":"%s","body":"Question","author":{"databaseId":760091},
                "labels":{"totalCount":1,"pageInfo":{"hasNextPage":false},"nodes":[{"id":"L","name":"support","color":"0366d6"}]},
                "category":{"id":"category","name":"Q&A","isAnswerable":true},"closed":false,
                %s,
                "url":"https://github.com/plans/site/discussions/8","createdAt":"2026-03-03T00:00:00Z","updatedAt":"2026-03-04T00:00:00Z"}
                """.formatted(title, choice);
        answer("{\"repository\":{\"databaseId\":71,\"hasDiscussionsEnabled\":true,\"discussions\":"
                + (title.isEmpty() ? page() : page(data)) + "}}");
        if (!title.isEmpty()) answer(node("D", "comments", page("""
                {"id":"C","body":"Answer","author":{"databaseId":760091},"isMinimized":false,"deletedAt":null,
                "url":"https://github.com/plans/site/discussions/8#discussioncomment-9","createdAt":"2026-03-03T01:00:00Z",
                "updatedAt":"2026-03-04T00:00:00Z","replies":{"totalCount":1}}
                """)));
        if (!title.isEmpty()) answer(node("C", "replies", page("""
                {"id":"R","body":"Thank you https://github.com/orgs/plans/projects/1","author":{"databaseId":760092},"isMinimized":%s,"deletedAt":null,
                "url":"https://github.com/plans/site/discussions/8#discussioncomment-10","createdAt":"2026-03-03T02:00:00Z",
                "updatedAt":"2026-03-04T00:00:00Z","replyTo":{"id":"C"}}
                """.formatted(minimizedReply))));
    }

    private void isolated(ItemParts.Find find) {
        OrganizationJobs.workspace(other)
                .run(() -> assertThat(readers.bind(
                                        other, WorkspaceTestFixtures.sourceId(other), account, ItemReaders.Purpose.VIEW)
                                .find(find)
                                .items())
                        .isEmpty());
    }

    @Test
    void shouldRefreshAndWithdrawOnlyTheSelectedDiscussion() {
        var find = new ItemParts.Find(ItemKind.GITHUB_DISCUSSION, "Answer", PAGE);
        var view = OrganizationJobs.workspace(workspace).call(() -> {
            var reader = select();
            topic("First");
            assertThat(reader.find(find).items()).hasSize(1);
            return reader;
        });
        isolated(find);
        OrganizationJobs.workspace(workspace).run(() -> {
            var address = view.find(find).items().getFirst();
            assertThat(ReadingContract.item(view, address)).containsKeys(PartType.TEXT, PartType.COMMENT);
            var first = (ItemParts.Content) view.open(address);
            assertThat(first.value().fields().values()).contains("First", "Q&A", "C", "support");
            var link = URI.create("https://github.com/plans/site/discussions/8#discussioncomment-9");
            var comment = view.resolve(link).orElseThrow();
            assertThat(comment.partKey()).contains("C");
            assertThat(view.link(comment)).contains(link);
            var results = view.search(new ItemParts.Search(address.parts(PartType.COMMENT), "Thank you", PAGE));
            assertThat(results.items()).hasSize(1);
            var reply = results.items().getFirst();
            assertThat(reply.partKey()).contains("R");
            var opened = (ItemParts.Content) view.open(reply.whole());
            assertThat(opened.value().parts().getFirst().parent())
                    .isEqualTo(new ItemContent.PartRef(PartType.COMMENT, "C"));
            var post = (ItemParts.Content) view.open(address.part(PartType.TEXT, "text"));
            assertThat(post.value().parts().getFirst().content()).isEqualTo("Question");
            topic("Second", false, true);
            assertThat(view.open(address.at(first.value().version()))).isEqualTo(ItemParts.Gap.UNAVAILABLE);
            var revised = (ItemParts.Content) view.open(address);
            assertThat(revised.value().fields()).doesNotContainKeys("answerId", "answerChosenAt");
            assertThat(revised.value().people())
                    .extracting(ItemContent.Person::role)
                    .doesNotContain("answer_chosen_by");
            assertThat(view.open(reply.whole())).isEqualTo(ItemParts.Gap.REFUSED);
            assertThat(view.link(reply.whole())).isEmpty();
            assertThat(view.search(new ItemParts.Search(address.parts(PartType.COMMENT), "Thank you", PAGE))
                            .items())
                    .isEmpty();
            assertThat(view.find(new ItemParts.Find(ItemKind.GITHUB_DISCUSSION, "Thank", PAGE))
                            .items())
                    .isEmpty();
            access(false);
            assertThat(view.open(address)).isEqualTo(ItemParts.Gap.REFUSED);
            assertThat(view.find(find).items()).isEmpty();
            assertThat(view.resolve(link)).isEmpty();
            access(true);
            assertThat(view.find(find).items()).containsExactly(address);
            topic("");
            assertThat(view.open(address)).isEqualTo(ItemParts.Gap.REFUSED);
        });
    }

    private static String fieldValue(String value, String field, String type, String data) {
        return """
                {"id":"%s","field":{"id":"%s","dataType":"%s"},"creator":{"databaseId":760091},"updatedAt":"2026-03-04T00:00:00Z",%s}
                """.formatted(value, field, type, data);
    }

    private void project(String status) {
        answersForProject(status);
        deliver(events.projectItemEvent(sync), "{\"projects_v2_item\":{\"node_id\":\"M\"}}");
    }

    private void projectList(boolean empty) {
        var plan = """
                {"id":"P","owner":{"id":"O","login":"plans"},"public":true,"updatedAt":"2026-03-04T00:00:00Z"}
                """;
        answer("{\"organization\":{\"id\":\"O\",\"projectsV2\":" + (empty ? page() : page(plan)) + "}}");
    }

    private void answersForProject(String status) {
        projectList(status.isEmpty());
        if (!status.isEmpty()) {
            var member = """
                    {"id":"M","type":"ISSUE","isArchived":false,"updatedAt":"2026-03-04T00:00:00Z","content":{"id":"I"}}
                    """;
            answer("""
                    {"node":{"id":"P","owner":{"id":"O","login":"plans"},"public":true,"title":"Roadmap","number":1,
                    "readme":null,"shortDescription":"Plan for launch","creator":{"databaseId":760091},
                    "url":"https://github.com/orgs/plans/projects/1","closed":false,
                    "createdAt":"2026-03-03T00:00:00Z","updatedAt":"2026-03-04T00:00:00Z","items":%s}}
                    """.formatted(page(member)));
            answer(node(
                    "M",
                    "fieldValues",
                    page(
                            fieldValue("V0", "F0", "TITLE", "\"text\":\"Words of the member's author\""),
                            fieldValue("V", "F", "SINGLE_SELECT", "\"optionId\":\"A\""),
                            fieldValue("V3", "F3", "TEXT", "\"text\":\"Pair with team\""),
                            fieldValue("V4", "F4", "NUMBER", "\"number\":3.125"),
                            fieldValue("V5", "F5", "DATE", "\"date\":\"2026-03-17\""),
                            fieldValue("V6", "F6", "ITERATION", "\"iterationId\":\"I1\""),
                            fieldValue("V7", "F7", "MULTI_SELECT", "\"options\":[{\"id\":\"A\"},{\"id\":\"B\"}]"))));
            answer(node("P", "fields", page("""
                    {"id":"F0","name":"Title","dataType":"TITLE","issueField":null}
                    """, """
                    {"id":"F","name":"Status","dataType":"SINGLE_SELECT","issueField":null,"options":[{"id":"A","name":"%s"}]}
                    """.formatted(status), """
                    {"id":"F2","name":"Estimate","dataType":"NUMBER","issueField":{"id":"IF"}}
                    """, """
                    {"id":"F3","name":"Note","dataType":"TEXT","issueField":null}
                    """, """
                    {"id":"F4","name":"Size","dataType":"NUMBER","issueField":null}
                    """, """
                    {"id":"F5","name":"Due","dataType":"DATE","issueField":null}
                    """, """
                    {"id":"F6","name":"Sprint","dataType":"ITERATION","configuration":{"completedIterations":[],
                    "iterations":[{"id":"I1","title":"Spring","startDate":"2026-03-09","duration":14}]}}
                    """, """
                    {"id":"F7","name":"Teams","dataType":"MULTI_SELECT","issueField":null,
                    "multiSelectOptions":[{"id":"A","name":"Design"},{"id":"B","name":"Server"}]}
                    """)));
            answer(node("P", "statusUpdates", page("""
                    {"id":"U","body":"Milestone %s https://github.com/plans/site/discussions/8","status":"ON_TRACK","startDate":null,"targetDate":"2026-03-30",
                     "createdAt":"2026-03-03T00:00:00Z","updatedAt":"2026-03-04T00:00:00Z","creator":{"databaseId":760092}}
                    """.formatted(status))));
        }
    }

    @Test
    void shouldCheckEachEndOfMembershipAndWithdrawThePlan() {
        var find = new ItemParts.Find(ItemKind.GITHUB_PROJECT, "Roadmap", PAGE);
        var view = OrganizationJobs.workspace(workspace).call(() -> {
            var reader = select();
            project("Started");
            assertThat(reader.find(find).items()).hasSize(1);
            return reader;
        });
        isolated(find);
        OrganizationJobs.workspace(workspace).run(() -> {
            var address = view.find(find).items().getFirst();
            assertThat(ReadingContract.item(view, address)).containsKeys(PartType.TEXT, GitHubPlanning.STATUS);
            var project = (ItemParts.Content) view.open(address);
            assertThat(project.value().fields())
                    .containsEntry("field:F2:issueFieldId", "IF")
                    .containsKey("field:F2:source");
            var updates = address.parts(PartType.of("github.status_update"));
            var status = view.search(new ItemParts.Search(updates, "Milestone Started", PAGE))
                    .items()
                    .getFirst();
            assertThat(status.partKey()).contains("U");
            var follow = new ItemParts.Follow(address, "planned_in", true, PAGE);
            var issue = ItemParts.Address.item(ItemKind.GITHUB_ISSUE, Long.toString(member));
            var outgoing = new ItemParts.Follow(issue, "planned_in", false, PAGE);
            var membership = relations.follow(view, follow).items().getFirst();
            assertThat(membership.address()).isEqualTo(issue);
            assertThat(membership.fields())
                    .containsEntry("membership", "M")
                    .containsEntry("archived", "false")
                    .containsEntry("updatedAt", "2026-03-04T00:00:00Z")
                    .doesNotContainValue("Words of the member's author")
                    .containsEntry("F:Status:A", "Started")
                    .containsEntry("F3:Note:value", "Pair with team")
                    .containsEntry("F4:Size:value", "3.125")
                    .containsEntry("F5:Due:value", "2026-03-17")
                    .containsEntry("F6:Sprint:I1", "Spring")
                    .containsEntry("F6:Sprint:I1:start", "2026-03-09")
                    .containsEntry("F6:Sprint:I1:duration", "14")
                    .containsEntry("F7:Teams:A", "Design")
                    .containsEntry("F7:Teams:B", "Server");
            assertThat(relations.follow(view, outgoing).items()).singleElement().satisfies(edge -> {
                assertThat(edge.address()).isEqualTo(address);
                assertThat(edge.fields()).isEqualTo(membership.fields());
            });
            access(false);
            assertThat(relations.follow(view, follow).items()).isEmpty();
            assertThat(relations.follow(view, outgoing).items()).isEmpty();
            access(true);
            project("Finished");
            assertThat(view.open(status.whole())).isEqualTo(ItemParts.Gap.UNAVAILABLE);
            assertThat(view.search(new ItemParts.Search(updates, "Milestone Finished", PAGE))
                            .items())
                    .hasSize(1);
            assertThat(relations.follow(view, follow).items())
                    .singleElement()
                    .satisfies(edge -> assertThat(edge.fields()).containsEntry("F:Status:A", "Finished"));
            project("");
            assertThat(relations.follow(view, outgoing).items()).isEmpty();
            assertThat(view.open(address)).isEqualTo(ItemParts.Gap.REFUSED);
            project("Returned");
            assertThat(view.find(find).items()).hasSize(1);
            jdbc.update("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?", account);
            assertThat(relations.follow(view, outgoing).items())
                    .singleElement()
                    .satisfies(edge -> assertThat(edge.fields())
                            .as("the words of a person who chose No AI")
                            .doesNotContainKey("F3:Note:value")
                            .containsEntry("F4:Size:value", "3.125"));
        });
    }

    @Test
    void shouldPageTwoProjectsOfOneIssueWithoutMovingItOutOfItsRepository() {
        OrganizationJobs.workspace(workspace).run(() -> {
            var reader = select();
            answer("""
                    {"organization":{"id":"O","projectsV2":{"totalCount":2,"pageInfo":{"hasNextPage":false},"nodes":[
                      {"id":"P1","owner":{"id":"O","login":"plans"},"public":true,"updatedAt":"2026-03-04T00:00:00Z"},
                      {"id":"P2","owner":{"id":"O","login":"plans"},"public":true,"updatedAt":"2026-03-04T00:00:00Z"}]}}}
                    """);
            for (int i = 1; i <= 2; i++) {
                answer("""
                        {"node":{"id":"P%1$d","owner":{"id":"O","login":"plans"},"public":true,"title":"Project %1$d",
                        "number":%1$d,"readme":null,"shortDescription":null,"closed":false,
                        "url":"https://github.com/orgs/plans/projects/%1$d","createdAt":"2026-03-03T00:00:00Z",
                        "updatedAt":"2026-03-04T00:00:00Z","items":{"totalCount":1,"pageInfo":{"hasNextPage":false},
                        "nodes":[{"id":"M%1$d","type":"ISSUE","isArchived":%2$b,"updatedAt":"2026-03-04T00:00:00Z",
                        "content":{"id":"I"}}]}}}
                        """.formatted(i, i == 2));
                answer(node("M" + i, "fieldValues", page()));
                answer(node("P" + i, "fields", page()));
                answer(node("P" + i, "statusUpdates", page()));
            }
            deliver(events.projectItemEvent(sync), "{\"projects_v2_item\":{\"node_id\":\"M2\"}}");
            var issue = ItemParts.Address.item(ItemKind.GITHUB_ISSUE, Long.toString(member));
            var first = relations.follow(
                    reader, new ItemParts.Follow(issue, "planned_in", false, new ItemParts.Page(0, 1)));
            var second = relations.follow(
                    reader,
                    new ItemParts.Follow(
                            issue, "planned_in", false, first.next().orElseThrow()));
            assertThat(second.next()).isEmpty();
            var a = first.items().getFirst();
            var b = second.items().getFirst();
            assertThat(a.address()).isNotEqualTo(b.address());
            assertThat(List.of(a.fields(), b.fields()))
                    .satisfiesExactlyInAnyOrder(
                            row -> assertThat(row)
                                    .containsEntry("membership", "M1")
                                    .containsEntry("archived", "false"),
                            row -> assertThat(row)
                                    .containsEntry("membership", "M2")
                                    .containsEntry("archived", "true"));
            project("");
            assertThat(reader.open(issue)).isInstanceOf(ItemParts.Content.class);
            assertThat(relations
                            .follow(reader, new ItemParts.Follow(issue, "planned_in", false, PAGE))
                            .items())
                    .isEmpty();
        });
    }

    @Test
    void shouldReportEachPageAndPreserveTheLastCompleteProjectWhenGitHubLimitsSync() {
        OrganizationJobs.workspace(workspace).run(() -> {
            var reader = select();
            var handle = mock(SyncExecutionHandle.class);
            answersForTopic("First", true, false);
            answersForProject("Started");
            int pages = answers.size();
            sync.sync(workspace, connection, handle);
            verify(handle, times(pages)).progress(isNull(), isNull(), any(SyncProgress.class));
            var topics = new ItemParts.Find(ItemKind.GITHUB_DISCUSSION, "First", PAGE);
            var projects = new ItemParts.Find(ItemKind.GITHUB_PROJECT, "Roadmap", PAGE);
            var discussion = reader.find(topics).items().getFirst();
            var project = reader.find(projects).items().getFirst();
            assertThat(relations
                            .follow(reader, new ItemParts.Follow(discussion, "mentions", false, PAGE))
                            .items())
                    .singleElement()
                    .satisfies(link -> {
                        assertThat(link.address()).isEqualTo(project);
                        assertThat(link.from()).containsExactly(new ItemContent.PartRef(PartType.COMMENT, "R"));
                    });
            assertThat(relations
                            .follow(reader, new ItemParts.Follow(project, "mentions", false, PAGE))
                            .items())
                    .singleElement()
                    .satisfies(link -> {
                        assertThat(link.address()).isEqualTo(discussion);
                        assertThat(link.from()).containsExactly(new ItemContent.PartRef(GitHubPlanning.STATUS, "U"));
                    });

            when(app.permissions(workspace)).thenReturn(new GitHubApp.Permissions(false, true, true));
            answers.add(ClientResponse.create(HttpStatus.FORBIDDEN)
                    .header("Content-Type", "application/json")
                    .header("Retry-After", "600")
                    .body("""
                            {"message":"secondary rate limit"}
                            """)
                    .build());
            assertThatThrownBy(() -> sync.sync(workspace, connection, handle))
                    .isInstanceOf(ProviderReply.ThrottleException.class);
            verify(handle)
                    .reportWarnings(SyncProgress.of(
                            SyncPhase.ORGANIZATION,
                            "Approve read access to Discussions for the GitHub App installation."));
            assertThat(reader.find(topics).items()).isEmpty();
            assertThat(reader.find(projects).items()).hasSize(1);
            assertThat(answers).isEmpty();
        });
    }

    @Test
    void shouldWithdrawOnlyTheWorkThatLostItsPermission() {
        OrganizationJobs.workspace(workspace).run(() -> {
            var view = select();
            topic("First");
            project("Started");
            var discussion = new ItemParts.Find(ItemKind.GITHUB_DISCUSSION, "First", PAGE);
            var project = new ItemParts.Find(ItemKind.GITHUB_PROJECT, "Roadmap", PAGE);
            when(app.permissions(workspace)).thenReturn(new GitHubApp.Permissions(false, true, true));
            deliver(events.discussionCommentEvent(sync), """
                    {"repository":{"id":71},"discussion":{"node_id":"D"},"comment":{"node_id":"C"}}
                    """);
            assertThat(view.find(discussion).items()).isEmpty();
            assertThat(view.find(project).items()).hasSize(1);
            when(app.permissions(workspace)).thenReturn(new GitHubApp.Permissions(true, false, true));
            topic("First");
            deliver(events.projectStatusEvent(sync), """
                    {"projects_v2_status_update":{"node_id":"U"}}
                    """);
            assertThat(view.find(project).items()).isEmpty();
            assertThat(view.find(discussion).items()).hasSize(1);
            assertThat(view.open(ItemParts.Address.item(ItemKind.GITHUB_ISSUE, Long.toString(member))))
                    .isInstanceOf(ItemParts.Content.class);
        });
    }

    @Test
    void shouldEraseDiscussionsAndProjectsWhenTheConnectionEnds(
            @Autowired ConnectionErasures erasures, @Autowired TransactionTemplate transactions) {
        OrganizationJobs.workspace(workspace).run(() -> {
            select();
            topic("First");
            project("Started");
            assertThat(stored()).isPositive();
            transactions.executeWithoutResult(status ->
                    erasures.erase(new WorkspaceConnectionRef(IntegrationKind.GITHUB, workspace, null, connection)));
            assertThat(stored()).isZero();
            assertThat(jdbc.queryForList("""
                    SELECT item_id FROM item_connection WHERE workspace_id=? AND connection_id=?
                    """, Long.class, workspace, connection))
                    .isEmpty();
        });
    }

    @Test
    void shouldDropTheCopiesWhenAnotherConnectionTakesOver(
            @Autowired ConnectionRepository connections, @Autowired ConnectionLifecycle lifecycle) {
        OrganizationJobs.workspace(workspace).run(() -> {
            select();
            topic("First");
            project("Started");
            assertThat(stored()).isPositive();
            var replaced =
                    connections.findByIdAndWorkspaceId(connection, workspace).orElseThrow();
            lifecycle.replace(
                    replaced, new Cause("REPLACED_BY_INSTALL", "SYSTEM", null, "takes-over", null), connection);
            assertThat(stored()).isZero();
        });
    }

    private int stored() {
        return Stream.of(
                        "discussion",
                        "discussion_comment",
                        "discussion_label",
                        "project",
                        "project_item",
                        "project_field",
                        "project_field_option",
                        "project_field_value",
                        "project_status_update")
                .mapToInt(table -> Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT count(*) FROM github." + table + " WHERE workspace_id=? AND connection_id=?",
                        Integer.class,
                        workspace,
                        connection)))
                .sum();
    }

    @Test
    void shouldWithdrawAProjectThatBecamePrivateAfterDiscovery() {
        OrganizationJobs.workspace(workspace).run(() -> {
            var reader = select();
            project("Active");
            var find = new ItemParts.Find(ItemKind.GITHUB_PROJECT, "Roadmap", PAGE);
            var project = reader.find(find).items().getFirst();
            projectList(false);
            answer("""
                    {"node":{"id":"P","public":false,"updatedAt":"2026-03-05T00:00:00Z"}}
                    """);
            assertThatThrownBy(() -> deliver(events.projectEvent(sync), "{\"projects_v2\":{\"node_id\":\"P\"}}"))
                    .isInstanceOf(GitHubPlanningQueries.ProjectUnavailable.class);
            assertThat(reader.open(project)).isEqualTo(ItemParts.Gap.REFUSED);
        });
    }

    @Test
    void shouldHideAPrivateProjectEvenWhenAnotherProjectIsIncomplete() {
        OrganizationJobs.workspace(workspace).run(() -> {
            var reader = select();
            project("Active");
            var find = new ItemParts.Find(ItemKind.GITHUB_PROJECT, "Roadmap", PAGE);
            var project = reader.find(find).items().getFirst();
            answer("""
                    {"organization":{"id":"O","projectsV2":{"totalCount":2,"pageInfo":{"hasNextPage":false},
                    "nodes":[{"id":"P","public":false},{"id":"Other","owner":{"id":"O","login":"plans"},
                    "public":true,"updatedAt":"2026-03-04T00:00:00Z"}]}}}
                    """);
            answer(node("Other", "items", page().replace("0", "1")));
            assertThatThrownBy(() -> deliver(events.projectEvent(sync), "{\"projects_v2\":{\"node_id\":\"P\"}}"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("incomplete planning data");
            assertThat(reader.open(project)).isEqualTo(ItemParts.Gap.REFUSED);
        });
    }

    @Test
    void shouldCollectOriginalWordsFromAllFivePlanningTablesOnlyForTheirAuthorAndWorkspace(
            @Autowired List<TextErasure.Store> stores) {
        OrganizationJobs.workspace(workspace).run(() -> {
            select();
            topic("How do we ship?");
            project("Active");
        });
        var planning = Set.of(
                "github.discussion",
                "github.discussion_comment",
                "github.project",
                "github.project_field_value",
                "github.project_status_update");
        var sources = stores.stream()
                .filter(store -> store.tables().contains("github.discussion"))
                .toList();
        assertThat(sources)
                .singleElement()
                .satisfies(store -> assertThat(store.tables()).containsAll(planning));
        var store = sources.getFirst();
        var author = words(store, workspace, "760091");
        var respondent = words(store, workspace, "760092");
        String reply = "Thank you https://github.com/orgs/plans/projects/1";
        String status = "Milestone Active https://github.com/plans/site/discussions/8";
        assertThat(author)
                .contains("How do we ship?", "Plan for launch", "Pair with team")
                .doesNotContain(reply, status);
        assertThat(respondent)
                .contains(reply, status)
                .doesNotContain("How do we ship?", "Plan for launch", "Pair with team");
        assertThat(words(store, other, "760091")).isEmpty();
        assertThat(words(store, other, "760092")).isEmpty();
    }

    private List<String> words(TextErasure.Store store, long scope, String subject) {
        var person = new PersonScope(null, List.of(new PersonIdentity(server, subject, null)), List.of());
        var found = new ArrayList<String>();
        store.collect(new TextErasure.Request(UUID.randomUUID(), scope, person), found::add);
        return found;
    }

    @Test
    void shouldExportAndEraseProjectFieldValuesWithWhatThePersonChose(
            @Autowired GitHubPlanningTables tables,
            @Autowired PersonDataRows operations,
            @Autowired OwnerScope owners,
            @Autowired TransactionTemplate transactions) {
        var reader = OrganizationJobs.workspace(workspace).call(() -> {
            var view = select();
            project("Active");
            assertThat(choices()).isEqualTo(3);
            return view;
        });
        var stores = OwnedStores.of(operations, tables);
        var scope = new PersonScope(account, List.of(new PersonIdentity(server, "760091", null)), List.of());
        transactions.executeWithoutResult(status -> {
            owners.ofPerson(scope.accountId(), scope.identities());
            String name = "github.project_field_value";
            var values = Objects.requireNonNull(stores.stores().get(name));
            var selected = operations.select(values, scope);
            assertThat(selected.rows()).hasSize(6);
            assertThat(operations.export(values, selected, scope).toString())
                    .contains("Pair with team", "3.125", "2026-03-17", "Active", "Spring", "Design", "Server")
                    .contains("\"field_id\":\"F7\"", "\"membership_id\":\"M\"")
                    .doesNotContain("Milestone Active");
            assertThat(stores.erase(new DataOwner.EraseRows(name, selected, scope)))
                    .isEqualTo(new DataOwner.Done(6));
        });
        OrganizationJobs.workspace(workspace).run(() -> {
            assertThat(choices()).isZero();
            var plan = reader.find(new ItemParts.Find(ItemKind.GITHUB_PROJECT, "Roadmap", PAGE))
                    .items()
                    .getFirst();
            var follow = new ItemParts.Follow(plan, "planned_in", true, PAGE);
            assertThat(relations.follow(reader, follow).items())
                    .singleElement()
                    .satisfies(
                            edge -> assertThat(edge.fields()).containsOnlyKeys("membership", "archived", "updatedAt"));
            assertThat(reader.search(new ItemParts.Search(plan.parts(GitHubPlanning.STATUS), "Milestone Active", PAGE))
                            .items())
                    .hasSize(1);
        });
    }

    private int choices() {
        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT count(options) FROM github.project_field_value WHERE workspace_id=? AND connection_id=?
                """, Integer.class, workspace, connection));
    }

    @Test
    void shouldExportAndEraseACommentByNodeId(
            @Autowired GitHubPlanningTables tables,
            @Autowired PersonDataRows operations,
            @Autowired OwnerScope owners,
            @Autowired TransactionTemplate transactions) {
        OrganizationJobs.workspace(workspace).run(() -> {
            select();
            topic("First");
        });
        var stores = OwnedStores.of(operations, tables);
        var scope = new PersonScope(account, List.of(new PersonIdentity(server, "760091", null)), List.of());
        transactions.executeWithoutResult(status -> {
            owners.ofPerson(scope.accountId(), scope.identities());
            var discussion = Objects.requireNonNull(stores.stores().get("github.discussion"));
            var author = operations
                    .export(discussion, operations.select(discussion, scope), scope)
                    .getFirst();
            assertThat(author.toString()).contains("First").doesNotContain("answer_chosen_at");
            var choice = Objects.requireNonNull(stores.stores().get("github.answer_choice"));
            var chooser = operations
                    .export(choice, operations.select(choice, scope), scope)
                    .getFirst();
            assertThat(chooser.toString())
                    .contains("answer_chosen_at", "\"id\":\"D\"", "\"answer_id\":\"C\"")
                    .doesNotContain("First");
            String name = "github.discussion_comment";
            var found = (DataOwner.Selected) stores.find(new DataOwner.Rows(name, scope));
            assertThat(found.selection().rows()).hasSize(1);
            assertThat(found.selection().rows().getFirst().columns()).containsEntry("id", "C");
            var frozen = new DataOwner.Frozen(scope, Map.of(name, found.selection()));
            var comments = new OwnedStores(
                    operations,
                    Map.of(name, Objects.requireNonNull(stores.stores().get(name))));
            assertThat(comments.records(frozen).getFirst().value().toString()).contains("Answer");
            assertThat(stores.erase(new DataOwner.EraseRows(name, found.selection(), scope)))
                    .isEqualTo(new DataOwner.Done(1));
        });
    }
}
