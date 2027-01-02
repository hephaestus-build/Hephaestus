package de.tum.cit.aet.hephaestus.context.entities.items.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionRequest;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionResult;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionState;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.actions.outbox.AgentActions;
import de.tum.cit.aet.hephaestus.context.actions.outbox.RestoreScope;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.connection.SourceProviderNamespaces;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Destination;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.PartRef;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Declared;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Follow;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Located;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartReads;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Words;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.Notebook.Visibility;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.NotebookProvider;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemImports;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemText;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.relations.ItemRelations;
import de.tum.cit.aet.hephaestus.context.entities.relations.ItemRelations.Inventory;
import de.tum.cit.aet.hephaestus.context.entities.relations.RelationRows;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.net.URI;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.JsonNodeFactory;

class ItemIndexServiceIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ItemIndexService writer;

    @Autowired
    private WorkItems reads;

    @Autowired
    private ItemRepository items;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private SourceProviderNamespaces servers;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private DataSource dataSource;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private ItemImports imports;

    @Autowired
    private AgentActions actions;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ActionExecutor executor;

    @Test
    void shouldForgetEvidenceOnlyForItemsThatLoseTheirLastConnection(@Autowired SharedEventRecorder events) {
        long workspace = workspace();
        var first = connected(workspace, IdentityProviderType.GITHUB, 42);
        var second = connected(workspace, IdentityProviderType.GITHUB, 43);
        var root = open(first, new ItemKind(ItemKind.GITHUB_REPOSITORY), "9001", null);
        var copy = open(second, root.kind(), "9001", null);
        var change = open(first, new ItemKind(ItemKind.GITHUB_PULL_REQUEST), "123", root);
        open(second, change.kind(), "123", copy);
        var issue = open(first, new ItemKind(ItemKind.GITHUB_ISSUE), "456", root);
        var jdbc = new JdbcTemplate(dataSource);
        transactions.executeWithoutResult(status -> {
            for (var item : List.of(change, issue)) {
                jdbc.update("""
                    INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by,evidence)
                    VALUES(gen_random_uuid(),?,?,'opened','v1',now(),'WEBHOOK','{"body":"private"}'::jsonb)
                    """, workspace, item.itemId());
            }
            assertThat(imports.withdraw(first.toRef(), root.itemId())).isTrue();
            assertThat(events.of(SourceErased.class, SourceErased::workspaceId, workspace))
                    .containsExactly(new SourceErased(workspace, SourceDependencies.item(workspace, issue.itemId())));
            assertThat(jdbc.queryForList("""
                    SELECT coalesce(evidence->>'body', evidence->>'unretained') FROM item_event
                    WHERE workspace_id=? AND item_id IN (?,?) ORDER BY item_id
                    """, String.class, workspace, change.itemId(), issue.itemId()))
                    .containsExactly("private", "REMOVED");
            assertThat(imports.withdraw(second.toRef(), copy.itemId())).isTrue();
            assertThat(events.of(SourceErased.class, SourceErased::workspaceId, workspace))
                    .extracting(SourceErased::dependency)
                    .containsExactlyInAnyOrder(
                            SourceDependencies.item(workspace, root.itemId()),
                            SourceDependencies.item(workspace, change.itemId()),
                            SourceDependencies.item(workspace, issue.itemId()));
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM item_event WHERE workspace_id=? AND item_id IN (?,?)
                    AND evidence='{"unretained":"REMOVED"}'::jsonb
                    """, Long.class, workspace, change.itemId(), issue.itemId()))
                    .isEqualTo(2L);
        });
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKeepOneIdentityAndWithdrawOnlyTheSelectedCopy(IdentityProviderType tool) {
        long workspace = workspace();
        var first = connected(workspace, tool, 42);
        var second = connected(workspace, tool, 43);
        var elsewhere = connected(workspace(), tool, 42);
        var root = new ItemKind(
                tool == IdentityProviderType.GITHUB ? ItemKind.GITHUB_REPOSITORY : ItemKind.GITLAB_PROJECT);
        var issue =
                new ItemKind(tool == IdentityProviderType.GITHUB ? ItemKind.GITHUB_ISSUE : ItemKind.GITLAB_WORK_ITEM);
        var change = new ItemKind(
                tool == IdentityProviderType.GITHUB ? ItemKind.GITHUB_PULL_REQUEST : ItemKind.GITLAB_MERGE_REQUEST);
        var a = open(first, root, "9001", null);
        var b = open(second, root, "9001", null);
        var other = open(elsewhere, root, "9001", null);
        assertThat(a.itemId()).isEqualTo(b.itemId()).isNotEqualTo(other.itemId());
        assertThat(a.connectionId()).isNotEqualTo(b.connectionId());
        OrganizationJobs.workspace(workspace).run(() -> {
            assertThat(writer.find(workspace, a.itemId()).orElseThrow().ref()).isEqualTo(a);
            assertThat(writer.imports(first.toRef())).doesNotContain(a.itemId());
            var another = open(first, root, "9002", null);
            long previous = 0;
            for (var kind : List.of(issue, change)) {
                var left = open(first, kind, "123", a);
                var right = open(second, kind, "123", b);
                assertThat(left.itemId()).isEqualTo(right.itemId()).isNotEqualTo(previous);
                previous = left.itemId();
                assertThatThrownBy(() -> open(first, kind, "123", other))
                        .hasRootCauseInstanceOf(IllegalStateException.class);
                assertThatThrownBy(() -> open(first, kind, "123", another))
                        .hasRootCauseInstanceOf(IllegalStateException.class);
                assertThatThrownBy(() -> open(second, kind, "123", another))
                        .hasRootCauseInstanceOf(IllegalStateException.class);
                assertThat(writer.childIds(workspace, a.itemId())).containsExactly(left.itemId());
                assertThat(reads.repositoryItemId(workspace, left.itemId())).isEqualTo(a.itemId());
                assertThat(open(first, kind, "123", a)).isEqualTo(left);
                transactions.executeWithoutResult(status -> {
                    assertThat(imports.withdraw(first.toRef(), left.itemId())).isTrue();
                    assertThat(imports.withdraw(first.toRef(), left.itemId())).isFalse();
                    assertThat(items.findByIdAndWorkspaceId(left.itemId(), workspace)
                                    .orElseThrow()
                                    .getRemovedAt())
                            .isNull();
                    assertThat(imports.withdraw(second.toRef(), right.itemId())).isTrue();
                });
                assertThat(items.findByIdAndWorkspaceId(left.itemId(), workspace)
                                .orElseThrow()
                                .getRemovedAt())
                        .isNotNull();
            }
            transactions.executeWithoutResult(status ->
                    assertThat(imports.withdraw(first.toRef(), a.itemId())).isTrue());
            assertThat(writer.imports(second.toRef())).contains(b.itemId());
            assertThat(writer.find(workspace, b.itemId()).orElseThrow().ref().connectionId())
                    .isEqualTo(b.connectionId());
            assertThatThrownBy(() -> open(first, issue, "123", a)).hasRootCauseInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> transactions.execute(status -> imports.supply(
                            first.toRef(),
                            new ConnectionVersion(first.getLifecycleGeneration() + 1, first.getCredentialsGeneration()),
                            root,
                            "9001",
                            null)))
                    .hasRootCauseInstanceOf(IllegalStateException.class);
        });
    }

    @Test
    void shouldFollowAnItemFromItsFirstSupplyOfEachConnectionAndAgainAfterAWithdrawal() {
        long workspace = workspace();
        var first = connected(workspace, IdentityProviderType.GITHUB, 42);
        var second = connected(workspace, IdentityProviderType.GITHUB, 43);
        var root = new ItemKind(ItemKind.GITHUB_REPOSITORY);
        long item = open(first, root, "9001", null).itemId();
        var since = followedSince(first, item);
        open(first, root, "9001", null);
        open(second, root, "9001", null);
        assertThat(followedSince(first, item)).isEqualTo(since);
        assertThat(followedSince(second, item)).isAfter(since);

        transactions.executeWithoutResult(
                status -> assertThat(imports.withdraw(first.toRef(), item)).isTrue());
        open(first, root, "9001", null);
        assertThat(followedSince(first, item)).isAfter(followedSince(second, item));
    }

    private Instant followedSince(Connection connection, long item) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                        "SELECT followed_since FROM item_connection"
                                + " WHERE workspace_id=? AND connection_id=? AND item_id=?",
                        Timestamp.class,
                        connection.getWorkspaceId(),
                        connection.getId(),
                        item))
                .toInstant();
    }

    @Test
    void shouldNeverSendAnActionThatWaitedWhenTheRepositoryWasDeselectedAndSelectedAgain() {
        var source = connected(workspace(), IdentityProviderType.GITHUB, 42);
        var repository = open(source, new ItemKind(ItemKind.GITHUB_REPOSITORY), "9001", null);
        var issue = open(source, new ItemKind(ItemKind.GITHUB_ISSUE), "123", repository);
        var payload = JsonNodeFactory.instance.objectNode();
        var address = payload.putObject("source")
                .put("item", Long.toString(issue.itemId()))
                .put("undo", false);
        address.putObject("owner")
                .put("workspace", issue.workspaceId())
                .put("connection", source.getId().longValue());
        var kind = ActionTestSupport.integrationKind(context);
        String key = "integration:" + UUID.randomUUID();
        var options = new ActionRequest.Options(null, 3, null, null, new RestoreScope.SourceTime(Instant.now()));
        UUID pending = actions.enqueue(
                ActionRequest.keyedByIdempotency(kind, issue.workspaceId(), key, key, payload, options));
        String started = key + ":started";
        UUID sending = actions.enqueue(
                ActionRequest.keyedByIdempotency(kind, issue.workspaceId(), started, started, payload, options));
        var send = ActionTestSupport.claim(context, executor, sending).orElseThrow();
        var result = send.apply(ActionTestSupport.adapter(kind, attempt -> {
            assertThat(attempt.fence().beginWrite()).isTrue();
            transactions.executeWithoutResult(
                    status -> assertThat(imports.withdraw(source.toRef(), repository.itemId()))
                            .isTrue());
            return new ActionResult.Done("comment-17");
        }));
        assertThat(result).isInstanceOf(ActionResult.Done.class);
        assertThat(OrganizationJobs.workspace(issue.workspaceId())
                        .call(() -> writer.find(issue.workspaceId(), issue.itemId()))
                        .orElseThrow()
                        .removed())
                .isTrue();
        var reopened = open(source, repository.kind(), "9001", null);
        assertThat(open(source, issue.kind(), "123", reopened)).isEqualTo(issue);
        var outcomes = actions.byKeys(issue.workspaceId(), List.of(key, started));
        var withdrawn = Objects.requireNonNull(outcomes.get(key));
        assertThat(withdrawn.state()).isEqualTo(ActionState.CANCELLED);
        assertThat(withdrawn.stopReason()).isEqualTo(ActionStopReason.WITHDRAWN);
        assertThat(Objects.requireNonNull(outcomes.get(started)).receipt()).isEqualTo("comment-17");
        assertThat(ActionTestSupport.claim(context, executor, pending)).isEmpty();
    }

    @Test
    void completeListsAndSingleHooksAgreeOnBothDirections(@Autowired ItemRelations writer) {
        long ws = workspace();
        var github = connected(ws, IdentityProviderType.GITHUB, 56);
        var repository = open(github, new ItemKind(ItemKind.GITHUB_REPOSITORY), "9003", null);
        var kind = new ItemKind(ItemKind.GITHUB_ISSUE);
        var issues = List.of("10", "20", "30").stream()
                .map(key -> open(github, kind, key, repository))
                .map(item ->
                        Address.item(kind.value(), Long.toString(item.itemId())).at("v1"))
                .toList();
        var first = issues.getFirst();
        var second = issues.get(1);
        var third = issues.getLast();
        long connection = github.getId();
        var destination = second.now();
        var reader = relationReader(ws, connection, first, Set.of(first, second, destination));
        var page = new Page(0, 10);
        OrganizationJobs.workspace(ws).run(() -> {
            assertThat(writer.replaceIssues(ws, connection, second, Inventory.BLOCKED_BY, List.of(first, third)))
                    .isEqualTo(2);
            writer.blocker(ws, connection, second, first, true);
            var incoming = new Follow(second, "blocks", true, page);
            assertThat(writer.follow(reader, incoming).items())
                    .extracting(Located::address)
                    .containsExactly(first);
            writer.blocker(ws, connection, second, first, false);
            assertThat(writer.follow(reader, incoming).items()).isEmpty();
            assertThat(writer.replaceIssues(ws, connection, third, Inventory.BLOCKING, List.of()))
                    .isOne();

            assertThat(writer.replaceIssues(ws, connection, second, Inventory.RELATED, List.of(first)))
                    .isOne();
            assertThat(writer.replaceIssues(ws, connection, first, Inventory.RELATED, List.of(second)))
                    .isZero();
            assertThat(writer.follow(reader, new Follow(first, "related", false, page))
                            .items())
                    .extracting(Located::address)
                    .containsExactly(destination);
            assertThat(writer.follow(reader, new Follow(second, "related", false, page))
                            .items())
                    .extracting(Located::address)
                    .containsExactly(first);
            assertThat(writer.replaceIssues(ws, connection, second, Inventory.RELATED, List.of()))
                    .isOne();
            assertThat(writer.follow(reader, new Follow(first, "related", false, page))
                            .items())
                    .isEmpty();
        });
    }

    @Test
    void searchesOnlyTheCurrentTextOfTheBoundImport(@Autowired ItemText itemText) {
        long ws = workspace();
        var source = connected(ws, IdentityProviderType.GITHUB, 57);
        var other = connected(ws, IdentityProviderType.GITHUB, 58);
        var repository = new ItemKind(ItemKind.GITHUB_REPOSITORY);
        var issue = new ItemKind(ItemKind.GITHUB_ISSUE);
        var a = open(source, issue, "123", open(source, repository, "9001", null));
        var b = open(other, issue, "123", open(other, repository, "9001", null));
        assertThat(a.itemId()).isEqualTo(b.itemId());
        var jdbc = new JdbcTemplate(dataSource);
        String find = "SELECT public.matching_items(?,?,?)";
        OrganizationJobs.workspace(ws)
                .run(() -> transactions.executeWithoutResult(status -> {
                    itemText.stored(a, PartType.TEXT, "v1", List.of(), Map.of("text", "Login\n\nÜberprüfung required"));
                    itemText.stored(b, PartType.TEXT, "v1", List.of(), Map.of("text", "Login"));
                    assertThat(jdbc.queryForList(find, Long.class, ws, source.getId(), "LOGIN überprüfung"))
                            .containsExactly(a.itemId());
                    assertThat(jdbc.queryForList(find, Long.class, ws, other.getId(), "Überprüfung"))
                            .isEmpty();
                    itemText.stored(a, PartType.TEXT, "v2", List.of(), Map.of("text", "Changed decision"));
                    assertThat(jdbc.queryForList(find, Long.class, ws, source.getId(), "Überprüfung"))
                            .isEmpty();
                    assertThat(jdbc.queryForList(find, Long.class, ws, source.getId(), "decision"))
                            .containsExactly(a.itemId());
                    // An item has one set of search terms. One call stores the words of all its part types.
                    itemText.stored(
                            a,
                            "v3",
                            List.of(),
                            Map.of(PartType.TEXT, Map.of("text", "Plan"), PartType.COMMENT, Map.of("7", "Objection")));
                    assertThat(jdbc.queryForList(find, Long.class, ws, source.getId(), "plan"))
                            .containsExactly(a.itemId());
                    assertThat(jdbc.queryForList(find, Long.class, ws, source.getId(), "objection"))
                            .containsExactly(a.itemId());
                    assertThat(jdbc.queryForList(find, Long.class, ws, source.getId(), "decision"))
                            .isEmpty();
                    itemText.clear(a, PartType.TEXT);
                    assertThat(jdbc.queryForList(find, Long.class, ws, source.getId(), "plan"))
                            .isEmpty();
                    assertThat(jdbc.queryForList(find, Long.class, ws, other.getId(), "Login"))
                            .containsExactly(b.itemId());
                    assertThat(imports.withdraw(other.toRef(), b.itemId())).isTrue();
                    assertThat(jdbc.queryForList(find, Long.class, ws, other.getId(), "Login"))
                            .isEmpty();
                }));
    }

    @Test
    void refusesToSearchOutsideTheBoundWorkspace() {
        var item = root(workspace());
        var jdbc = new JdbcTemplate(dataSource);
        for (String bound : List.of("", Long.toString(workspace()))) {
            transactions.executeWithoutResult(status -> {
                status.setRollbackOnly();
                jdbc.queryForObject("SELECT set_config('hephaestus.owner_workspace',?,true)", String.class, bound);
                assertThatThrownBy(() -> jdbc.queryForList(
                                "SELECT public.matching_items(?,?,?)",
                                Long.class,
                                item.workspaceId(),
                                item.connectionId(),
                                "secret"))
                        .rootCause()
                        .isInstanceOfSatisfying(
                                SQLException.class,
                                failure -> assertThat(failure.getSQLState()).isEqualTo("42501"));
            });
        }
    }

    @Test
    void savesAReferenceBeforeItsIssueArrivesAndRemovesItOnEdit(
            @Autowired ItemText itemText, @Autowired RelationRows rows) {
        long ws = workspace();
        var github = connected(ws, IdentityProviderType.GITHUB, 52);
        long connection = github.getId();
        var repository = open(github, new ItemKind(ItemKind.GITHUB_REPOSITORY), "9003", null);
        var change = open(github, new ItemKind(ItemKind.GITHUB_PULL_REQUEST), "21", repository);
        var issue = open(github, new ItemKind(ItemKind.GITHUB_ISSUE), "22", repository);
        var own = List.of(URI.create("https://github.com/Test/repo/pull/21"));
        var source = Address.item(change.kind().value(), Long.toString(change.itemId()))
                .parts(PartType.TEXT);
        var query = new Follow(source, "mentions", false, new Page(0, 10));
        OrganizationJobs.workspace(ws).run(() -> {
            transactions.executeWithoutResult(
                    status -> itemText.stored(
                            change,
                            PartType.TEXT,
                            "v1",
                            own,
                            Map.of(
                                    "text",
                                    "See #22. See https://github.com/test/repo/issues/22 and https://foreign.example/test/repo/issues/1.")));
            assertThat(rows.unresolved(ws, connection, source)).isTrue();
            transactions.executeWithoutResult(status -> itemText.stored(
                    issue,
                    PartType.TEXT,
                    "v2",
                    List.of(URI.create("https://github.com/test/repo/issues/22")),
                    Map.of("text", "The bug")));
            assertThat(rows.unresolved(ws, connection, source)).isFalse();
            assertThat(rows.links(ws, connection, query)).singleElement().satisfies(edge -> {
                assertThat(edge.target().item()).isEqualTo(Long.toString(issue.itemId()));
                assertThat(edge.source().part()).contains(PartRef.of(PartType.TEXT, "text"));
            });
            transactions.executeWithoutResult(
                    status -> itemText.stored(change, PartType.TEXT, "v3", own, Map.of("text", "Fixed.")));
            assertThat(rows.links(ws, connection, query)).isEmpty();
        });
    }

    @Test
    void resolvesOnlyThePendingMentionsOfThisWorkspaceAndDiscardsAnEditedLink(@Autowired RelationRows rows) {
        long ws = workspace();
        var github = connected(ws, IdentityProviderType.GITHUB, 51);
        var repository = open(github, new ItemKind(ItemKind.GITHUB_REPOSITORY), "9003", null);
        var change = open(github, new ItemKind(ItemKind.GITHUB_PULL_REQUEST), "1", repository);
        var source = Address.item(change.kind().value(), Long.toString(change.itemId()))
                .parts(PartType.TEXT)
                .at("v1");
        var pending = new RelationRows.Pending(
                new Destination("1".repeat(64), Optional.of(PartRef.of(PartType.NODE, "3:4")), Optional.empty()),
                "text");
        var query = new Follow(source, "mentions", false, new Page(0, 10));
        long connection = github.getId();
        var elsewhere = root(workspace());
        var issue = open(github, new ItemKind(ItemKind.GITHUB_ISSUE), "2", repository);
        OrganizationJobs.workspace(ws).run(() -> {
            transactions.executeWithoutResult(status -> rows.pending(ws, connection, source, pending));
            assertThat(rows.links(ws, connection, query)).isEmpty();
            assertThat(rows.unresolved(ws, connection, source)).isTrue();
        });
        OrganizationJobs.workspace(elsewhere.workspaceId())
                .run(() -> transactions.executeWithoutResult(status -> rows.arrived(
                        elsewhere.workspaceId(),
                        elsewhere.itemId(),
                        pending.target().key())));
        OrganizationJobs.workspace(ws).run(() -> {
            transactions.executeWithoutResult(status -> {
                rows.lockLinks(ws);
                assertThat(rows.lookup(ws, pending.target().key())).isEmpty();
                rows.identify(
                        ws, connection, issue.itemId(), List.of(pending.target().key()));
                var target = rows.lookup(ws, pending.target().key()).orElseThrow();
                assertThat(target).isEqualTo(issue.itemId());
                rows.arrived(ws, target, pending.target().key());
            });
            assertThat(rows.links(ws, connection, query)).singleElement().satisfies(edge -> {
                assertThat(edge.target().item()).isEqualTo(Long.toString(issue.itemId()));
                assertThat(edge.target().part()).contains(PartRef.of(PartType.NODE, "3:4"));
                assertThat(edge.source().part()).contains(PartRef.of(PartType.TEXT, "text"));
            });
            transactions.executeWithoutResult(status -> {
                rows.pending(ws, connection, source, pending);
                rows.replace(ws, connection, source.at("v2"), "mentions", List.of());
                rows.arrived(ws, issue.itemId(), pending.target().key());
            });
            assertThat(rows.links(ws, connection, query)).isEmpty();
            assertThat(rows.unresolved(ws, connection, source)).isFalse();
        });
    }

    @Test
    void movingAnIssueCannotCreateAHierarchyCycle(@Autowired ItemRelations writer) {
        long ws = workspace();
        var github = connected(ws, IdentityProviderType.GITHUB, 55);
        var repository = open(github, new ItemKind(ItemKind.GITHUB_REPOSITORY), "9003", null);
        var kind = new ItemKind(ItemKind.GITHUB_ISSUE);
        var issues = List.of("1", "2", "3").stream()
                .map(key -> open(github, kind, key, repository))
                .map(item ->
                        Address.item(kind.value(), Long.toString(item.itemId())).at("v1"))
                .toList();
        var first = issues.getFirst();
        var second = issues.get(1);
        var third = issues.getLast();
        var toFirst = new ItemRelations.Target(first, "parent");
        var toSecond = new ItemRelations.Target(second, "parent");
        var toThird = new ItemRelations.Target(third, "parent");
        long connection = github.getId();
        OrganizationJobs.workspace(ws).run(() -> {
            assertThat(writer.replace(ws, connection, first, "parent", List.of(toSecond)))
                    .isTrue();
            assertThat(writer.replace(ws, connection, second, "parent", List.of(toThird)))
                    .isTrue();
            assertThat(writer.replace(ws, connection, third, "parent", List.of(toFirst)))
                    .isFalse();
            assertThat(writer.replace(ws, connection, second, "parent", List.of(toSecond)))
                    .isFalse();
            assertThat(writer.replace(ws, connection, second, "parent", List.of(toThird)))
                    .isFalse();
            assertThat(writer.replace(ws, connection, first, "parent", List.of()))
                    .isTrue();
            assertThat(writer.replace(ws, connection, third, "parent", List.of(toFirst)))
                    .isTrue();
        });
    }

    @Test
    void followsOnlyVisibleRelationsAndReplacesOneCompleteSourceAtATime(
            @Autowired RelationRows rows, @Autowired ItemRelations writer) {
        long ws = workspace();
        var github = connected(ws, IdentityProviderType.GITHUB, 51);
        var gitlab = connected(ws, IdentityProviderType.GITLAB, 52);
        var repository = open(github, new ItemKind(ItemKind.GITHUB_REPOSITORY), "9003", null);
        var project = open(gitlab, new ItemKind(ItemKind.GITLAB_PROJECT), "9004", null);
        var change = open(github, new ItemKind(ItemKind.GITHUB_PULL_REQUEST), "1", repository);
        var issue = open(gitlab, new ItemKind(ItemKind.GITLAB_WORK_ITEM), "2", project);
        var source = Address.item(change.kind().value(), Long.toString(change.itemId()))
                .parts(PartType.TEXT)
                .at("v1");
        var target = Address.item(issue.kind().value(), Long.toString(issue.itemId()));
        var link = new Destination("2".repeat(64), Optional.empty(), Optional.empty());
        long from = github.getId();
        long to = gitlab.getId();
        var foreign = connected(workspace(), IdentityProviderType.GITLAB, 54);
        var elsewhere = open(foreign, new ItemKind(ItemKind.GITLAB_PROJECT), "9004", null);
        var outside = Address.item(elsewhere.kind().value(), Long.toString(elsewhere.itemId()));
        Consumer<List<String>> mention = places -> transactions.executeWithoutResult(status -> {
            rows.lockLinks(ws);
            rows.identify(ws, to, issue.itemId(), List.of(link.key()));
            rows.replace(ws, from, source, "mentions", List.of());
            for (var place : places) rows.pending(ws, from, source, new RelationRows.Pending(link, place));
            rows.arrived(ws, issue.itemId(), link.key());
        });
        OrganizationJobs.workspace(ws).run(() -> {
            mention.accept(List.of("title", "body"));
            var readers = mock(ItemReaders.class);
            var beans = new StaticListableBeanFactory();
            beans.addBean("readers", readers);
            var relations = new ItemRelations(rows, beans.getBeanProvider(ItemReaders.class));
            var visible = new HashSet<>(Set.of(source));
            var left = relationReader(ws, from, source, visible);
            var right = relationReader(ws, to, target, visible);
            when(readers.linked(left)).thenReturn(List.of(right));
            when(readers.linked(right)).thenReturn(List.of(left));
            var page = new Page(0, 10);
            var outgoing = new Follow(source, "mentions", false, page);
            var incoming = new Follow(target, "mentions", true, page);
            assertThat(relations.follow(left, outgoing).items()).isEmpty();
            visible.add(target);
            assertThat(relations.follow(left, outgoing).items())
                    .containsExactly(new Located(
                            to,
                            target,
                            List.of(PartRef.of(PartType.TEXT, "title"), PartRef.of(PartType.TEXT, "body")),
                            Map.of()));
            visible.remove(source);
            assertThat(relations.follow(right, incoming).items()).isEmpty();
            visible.add(source);
            assertThat(relations.follow(right, incoming).items())
                    .extracting(Located::address)
                    .containsExactly(source.part(PartType.TEXT, "title"), source.part(PartType.TEXT, "body"));

            assertThatThrownBy(() -> writer.replace(
                            ws,
                            from,
                            Address.item(source.kind(), source.item()).at("v1"),
                            "parent",
                            List.of(new ItemRelations.Target(outside, "parent"))))
                    .hasRootCauseInstanceOf(IllegalStateException.class);
            assertThat(relations.follow(left, outgoing).items()).hasSize(1);
            writer.replace(ws, from, source.at("v2"), "mentions", List.of());
            assertThat(relations.follow(right, incoming).items()).isEmpty();
            mention.accept(List.of("title"));
            transactions.executeWithoutResult(status -> assertThat(imports.withdraw(github.toRef(), change.itemId()))
                    .isTrue());
            assertThat(relations.follow(right, incoming).items()).isEmpty();
            visible.remove(target);
            assertThat(relations.follow(right, incoming).gap()).contains(Gap.REFUSED);
        });
    }

    private static PartReads<Visibility> relationReader(
            long workspace, long connection, Address address, Set<Address> visible) {
        var provider = new NotebookProvider(Map.of());
        Integration.Read<Visibility> read = mock();
        ItemParts<Visibility> parts = mock();
        when(read.parts()).thenReturn(parts);
        when(parts.kinds())
                .thenReturn(Map.of(
                        address.kind(),
                        new ItemParts.Kind(
                                "pull_request",
                                new Words("pull request", "pull requests"),
                                new ItemParts.Help("Read the work.", "Find by ID."),
                                Map.of(PartType.TEXT, Declared.text("Read the description.")),
                                Map.of())));
        // No version of an item is gone here.
        when(parts.open(any(), any())).thenReturn(Gap.UNSUPPORTED);
        // Who may see an item may see each part of it here.
        when(parts.visibility(any(), any())).thenAnswer(call -> {
            String item = call.<Address>getArgument(1).item();
            return visible.stream().map(Address::item).anyMatch(item::equals)
                    ? Optional.of("visible")
                    : Optional.empty();
        });
        var grants = mock(ItemReads.Grants.class);
        when(grants.check(any()))
                .thenReturn(new AccessRule.Reader(
                        workspace,
                        connection,
                        1,
                        "https://example.test",
                        new ConnectionVersion(1, 1),
                        Set.of("author")));
        return new PartReads<>(
                new Integration<>(provider, read, provider.integration().sync(), provider, provider, List.of()),
                grants,
                "VIEW",
                mock());
    }

    private Connection connected(long workspace, IdentityProviderType tool, long account) {
        var connection = tool == IdentityProviderType.GITHUB
                ? new Connection(
                        workspace, IntegrationKind.GITHUB, new GitHubAppConfig(workspace * 100 + account, null))
                : new Connection(
                        workspace,
                        IntegrationKind.GITLAB,
                        new GitLabConfig("https://gitlab.example.com", account, null));
        ConnectionFixtures.confirmRoot(
                connection, new Connection.Root(account, AccountType.ORG, "acting-" + account, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return Objects.requireNonNull(transactions.execute(status -> {
            servers.holdBeforeConnection();
            var server = Objects.requireNonNull(servers.ensure(connection.getKind(), connection.getConfig()));
            var stored = connections.saveAndFlush(connection);
            new JdbcTemplate(dataSource)
                    .update(
                            "UPDATE connection SET server_id=? WHERE workspace_id=? AND id=?",
                            server,
                            workspace,
                            stored.getId());
            return stored;
        }));
    }

    private static ConnectionVersion version(Connection connection) {
        return new ConnectionVersion(connection.getLifecycleGeneration(), connection.getCredentialsGeneration());
    }

    @Test
    void shouldKeepTheItemLockUntilTheCallerCommitsAndRefuseAnotherWorkspace() {
        long workspace = workspace();
        long foreignWorkspace = workspace();
        var item = root(workspace);
        OrganizationJobs.workspace(workspace).run(() -> {
            assertThatThrownBy(() -> writer.lock(workspace, item.itemId()))
                    .isInstanceOf(IllegalTransactionStateException.class);
            transactions.executeWithoutResult(status -> {
                writer.lock(workspace, item.itemId());
                var other = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
                other.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                var jdbc = new JdbcTemplate(dataSource);
                assertThatThrownBy(() -> other.executeWithoutResult(ignored -> jdbc.queryForObject(
                                "SELECT id FROM item WHERE workspace_id=? AND id=? FOR UPDATE NOWAIT",
                                Long.class,
                                workspace,
                                item.itemId())))
                        .rootCause()
                        .isInstanceOfSatisfying(
                                SQLException.class,
                                failure -> assertThat(failure.getSQLState()).isEqualTo("55P03"));
            });
            transactions.executeWithoutResult(status -> writer.lock(workspace, item.itemId()));
            assertThatThrownBy(() ->
                            transactions.executeWithoutResult(status -> writer.lock(foreignWorkspace, item.itemId())))
                    .isInstanceOf(IllegalArgumentException.class);
        });
    }

    @Test
    void shouldReadOnlyOwnItemsIncludingWithdrawalsAndExcludeWithdrawalsFromActiveScopes() {
        long workspace = workspace();
        long foreign = workspace();
        var source = connected(workspace, IdentityProviderType.GITHUB, 42);
        var parent = open(source, new ItemKind(ItemKind.GITHUB_REPOSITORY), "9001", null);
        var kind = new ItemKind(ItemKind.GITHUB_ISSUE);
        var kept = open(source, kind, "101", parent);
        var removed = open(source, kind, "102", parent);
        var other = root(foreign);
        var jdbc = new JdbcTemplate(dataSource);
        transactions.executeWithoutResult(status -> {
            for (var item : List.of(kept, removed)) {
                jdbc.update("""
                    INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by)
                    VALUES(gen_random_uuid(),?,?,'opened','v1',now(),'WEBHOOK')
                    """, workspace, item.itemId());
            }
            assertThat(imports.withdraw(source.toRef(), other.itemId())).isFalse();
            assertThat(imports.withdraw(source.toRef(), removed.itemId())).isTrue();
        });
        var ids = Set.of(kept.itemId(), removed.itemId(), other.itemId());
        OrganizationJobs.workspace(workspace).run(() -> {
            assertThat(reads.items(workspace, ids))
                    .extracting(WorkItems.Stored::id)
                    .containsExactlyInAnyOrder(kept.itemId(), removed.itemId());
            assertThat(reads.directory(workspace, Set.of(kind.value()), 0, 1))
                    .isEqualTo(new WorkItems.Directory(List.of(removed.itemId()), 2));
            assertThat(reads.directory(workspace, Set.of(kind.value()), 1, 1))
                    .isEqualTo(new WorkItems.Directory(List.of(kept.itemId()), 2));
            assertThat(reads.directory(
                            workspace, Set.of(kind.value(), parent.kind().value()), 1, 2))
                    .isEqualTo(new WorkItems.Directory(List.of(parent.itemId()), 3));
            assertThat(reads.scopeItems(
                            workspace, kind.value(), Instant.EPOCH, Instant.parse("9999-01-01T00:00:00Z"), 2))
                    .containsExactly(kept.itemId());
            assertThat(writer.findAll(workspace, ids)).containsOnlyKeys(kept.itemId(), removed.itemId());
            assertThat(writer.find(workspace, kept.itemId()).orElseThrow().removed())
                    .isFalse();
            assertThat(writer.find(workspace, removed.itemId()).orElseThrow().removed())
                    .isTrue();
            assertThat(writer.find(workspace, other.itemId())).isEmpty();
            var many = LongStream.rangeClosed(-65536, -1).boxed().collect(Collectors.toSet());
            many.addAll(ids);
            assertThat(reads.kinds(workspace, many)).containsOnlyKeys(kept.itemId(), removed.itemId());
        });
    }

    @Test
    void shouldDenyReadsAndWritesToTheOtherWorkspaceAtTheDatabase() {
        var own = root(workspace());
        var other = root(workspace());
        var jdbc = new JdbcTemplate(dataSource);
        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            jdbc.queryForObject(
                    "SELECT set_config('hephaestus.owner_workspace',?,true)",
                    String.class,
                    Long.toString(own.workspaceId()));
            assertThat(jdbc.queryForList(
                            "SELECT item_id FROM item_connection WHERE workspace_id IN (?,?) AND item_id IN (?,?)",
                            Long.class,
                            own.workspaceId(),
                            other.workspaceId(),
                            own.itemId(),
                            other.itemId()))
                    .containsExactly(own.itemId());
            assertThat(jdbc.update(
                            "DELETE FROM item_connection WHERE workspace_id=? AND item_id=?",
                            other.workspaceId(),
                            other.itemId()))
                    .isZero();
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO item_connection(workspace_id,connection_id,item_id,server_id,source_tool)
                    VALUES (?,?,?,1,'GITHUB')
                    """, other.workspaceId(), other.connectionId(), other.itemId()))
                    .rootCause()
                    .isInstanceOfSatisfying(
                            SQLException.class,
                            failure -> assertThat(failure.getSQLState()).isEqualTo("42501"));
        });
        assertThat(OrganizationJobs.workspace(other.workspaceId())
                        .call(() -> writer.find(other.workspaceId(), other.itemId()))
                        .orElseThrow()
                        .removed())
                .isFalse();
    }

    private ItemRef root(long workspace) {
        return open(
                connected(workspace, IdentityProviderType.GITHUB, 42),
                new ItemKind(ItemKind.GITHUB_REPOSITORY),
                "9001",
                null);
    }

    private ItemRef open(Connection source, ItemKind kind, String key, @Nullable ItemRef parent) {
        return Objects.requireNonNull(transactions.execute(status ->
                imports.supply(source.toRef(), version(source), kind, key, parent == null ? null : parent.itemId())));
    }

    private long workspace() {
        return workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("item-" + UUID.randomUUID()))
                .getId();
    }
}
