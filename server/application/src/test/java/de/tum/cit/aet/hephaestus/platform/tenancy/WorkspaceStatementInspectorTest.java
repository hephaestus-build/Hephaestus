package de.tum.cit.aet.hephaestus.platform.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WorkspaceStatementInspectorTest extends BaseUnitTest {

    /** A statement that the inspector refuses, and the tables that it does not see guarded. */
    private record Report(String sql, Set<String> tables) {}

    private final WorkspaceScopedTables scopedTables = mock(WorkspaceScopedTables.class);
    private final List<Report> reported = new ArrayList<>();
    private final Counter parseFailureCounter = mock(Counter.class);

    /** Every table in these cases keys on {@code id}; a case that needs a collection key stubs it. */
    @BeforeEach
    void everyTableKeysOnId() {
        lenient()
                .when(scopedTables.isSingleKeyColumn(anyString(), eq("id"), anyBoolean()))
                .thenReturn(true);
    }

    @AfterEach
    void clearBypass() {
        // Fail loud if a test leaked ThreadLocal bypass state (BaseUnitTest does not fork): a
        // bypass is
        // only opened via try-with-resources, so an active bypass here means someone forgot to
        // close it.
        if (TenancyBypass.isActive()) {
            throw new IllegalStateException("TenancyBypass not closed by prior test");
        }
    }

    private WorkspaceStatementInspector newInspector() {
        return new WorkspaceStatementInspector(
                scopedTables, (sql, tables) -> reported.add(new Report(sql, tables)), parseFailureCounter);
    }

    // short-circuits

    // Closing the scope is the operation; its binding is intentionally unread.
    @SuppressWarnings("try")
    @Test
    void bypassActiveSkipsEverything() {
        WorkspaceStatementInspector inspector = newInspector();

        try (TenancyBypass.Scope ignored = TenancyBypass.open("test")) {
            inspector.inspect("SELECT * FROM github.pull_request");
        }
        assertThat(reported).isEmpty();
        verifyNoInteractions(scopedTables);
    }

    @Test
    void blankSqlIsIgnored() {
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect(null);
        inspector.inspect("");
        inspector.inspect("   ");
        assertThat(reported).isEmpty();
        verifyNoInteractions(scopedTables);
    }

    @Test
    void shouldReportAnUnknownStatementFormBeforeReadingColumnNames() {
        String sql = "VALUES ('workspace_id')";
        newInspector().inspect(sql);

        assertThat(reported).containsExactly(new Report(sql, Set.of()));
        verify(parseFailureCounter).increment();
    }

    @Test
    void shouldCheckTheOuterStatementForm() {
        String sql = "EXPLAIN SELECT title FROM practice WHERE workspace_id = ?";
        newInspector().inspect(sql);

        assertThat(reported).containsExactly(new Report(sql, Set.of()));
        verify(parseFailureCounter).increment();
    }

    @Test
    void shouldRecognizeAStatementAfterLeadingComments() {
        newInspector()
                .inspect(
                        "/* load practices */ -- workspace request\nSELECT title FROM practice WHERE workspace_id = ?");

        assertThat(reported).isEmpty();
        verifyNoInteractions(parseFailureCounter);
    }

    @Test
    void shouldIgnoreTableNamesInLongLiteralsAndComments() {
        String text = "example ".repeat(1024);
        String sql = "INSERT INTO audit_fixture (title) VALUES ('" + text + "FROM practice') /* JOIN feedback */";
        newInspector().inspect(sql);

        assertThat(reported).isEmpty();
        verifyNoInteractions(scopedTables, parseFailureCounter);
    }

    @Test
    void shouldCountEveryRefusalOfAnUnrecognizedStatement() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        TenancyConfiguration configuration = new TenancyConfiguration();
        Counter analysisFailures = configuration.tenancyParseFailureCounter(registry);
        WorkspaceStatementInspector inspector = new WorkspaceStatementInspector(
                scopedTables, configuration.tenancyViolationReporter(registry), analysisFailures);

        assertThatThrownBy(() -> inspector.inspect("VALUES (1)")).isInstanceOf(TenancyViolationException.class);
        assertThatThrownBy(() -> inspector.inspect("VALUES (1)")).isInstanceOf(TenancyViolationException.class);

        assertThat(analysisFailures.count()).isEqualTo(1);
        assertThat(registry.get(CoreMetrics.TENANCY_VIOLATION_TOTAL)
                        .tags("module", "tenancy", "table", "unknown", "mode", "throw")
                        .counter()
                        .count())
                .isEqualTo(2);
    }

    @Test
    void shouldReportAStatementWhenTenancyAnalysisFails() {
        String sql = "SELECT title FROM practice";
        when(scopedTables.isScoped("practice")).thenThrow(new IllegalStateException("Missing table mapping"));

        newInspector().inspect(sql);

        assertThat(reported).containsExactly(new Report(sql, Set.of()));
        verify(parseFailureCounter).increment();
    }

    // regex fast-path

    @Test
    void predicateMatchShortCircuitsParser() {
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("SELECT * FROM github.pull_request WHERE workspace_id = ?");
        assertThat(reported).isEmpty();
        verifyNoInteractions(scopedTables);
    }

    @Test
    void inPredicateMatchShortCircuits() {
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("SELECT * FROM github.pull_request WHERE workspace_id IN (?, ?)");
        assertThat(reported).isEmpty();
        verifyNoInteractions(scopedTables);
    }

    @Test
    void compositeKeyTupleInPredicateShortCircuits() {
        // Hibernate emits composite-key lookups as
        //   (col1, workspace_id) IN ((?, ?))
        // The inspector MUST treat this as a legitimate workspace_id reference and not
        // throw.
        WorkspaceStatementInspector inspector = newInspector();
        String sql = "select wm.account_id, wm.workspace_id from membership wm "
                + "where (wm.account_id, wm.workspace_id) in ((?,?))";
        inspector.inspect(sql);
        assertThat(reported).isEmpty();
        verifyNoInteractions(scopedTables);
    }

    // provider mirror tables (ADR 0077): the workspace must be bound, not only named

    @Test
    void shouldReportMirrorReadWhenTheWorkspaceIsOnlyExcluded() {
        assertMirrorViolation(
                "SELECT r.id FROM github.repository r JOIN github.connected_repository m"
                        + " ON m.name_with_owner = r.name_with_owner AND m.workspace_id <> ?",
                "github.repository");
    }

    @Test
    void shouldReportMirrorReadWhenTheBoundWorkspaceSitsUnderNotExists() {
        assertMirrorViolation(
                "SELECT i.id FROM github.issue i WHERE NOT EXISTS (SELECT 1 FROM item it WHERE it.workspace_id = ? AND it.id = i.id)",
                "github.issue");
    }

    @Test
    void shouldReportMirrorReadWhenTheWorkspaceIsOnlyInAComment() {
        assertMirrorViolation(
                "SELECT r.id FROM github.repository r /* workspace_id = ? */ WHERE r.name_with_owner = ?",
                "github.repository");
    }

    @Test
    void shouldReportMirrorReadWhenTheWorkspaceIsOnlyInAStringLiteral() {
        assertMirrorViolation(
                "SELECT r.id FROM github.repository r WHERE r.name_with_owner <> 'workspace_id = ?'",
                "github.repository");
    }

    @Test
    void shouldReportMirrorReadWhenWorkspaceColumnsAreOnlyJoined() {
        assertMirrorViolation(
                "SELECT COUNT(*) FROM github.connected_repository rtm JOIN github.repository r ON r.name_with_owner = rtm.name_with_owner"
                        + " JOIN connection c ON c.workspace_id = rtm.workspace_id WHERE r.id = ?",
                "github.repository");
    }

    @Test
    void shouldAcceptMirrorReadWhenTheMonitoredScopeBindsTheWorkspace() {
        WorkspaceStatementInspector inspector = newInspector();
        for (String sql : List.of(
                "SELECT r.id FROM github.repository r JOIN github.connected_repository rtm ON rtm.name_with_owner = r.name_with_owner"
                        + " WHERE rtm.workspace_id = ?",
                "SELECT i.id FROM github.issue i WHERE EXISTS (SELECT 1 FROM github.connected_repository rtm WHERE rtm.workspace_id=?"
                        + " AND rtm.native_id = i.repository_id)",
                "SELECT r.id FROM github.repository r WHERE r.id IN (SELECT 1 FROM github.connected_repository m"
                        + " WHERE m.workspace_id IN (?, ?))",
                "SELECT r.id FROM github.repository r JOIN github.connected_repository m ON m.workspace_id = ANY(?)",
                "SELECT r.id FROM github.repository r JOIN github.connected_repository m ON m.workspace_id = CAST(? AS bigint)",
                "SELECT t.id FROM github.team t JOIN workspace w ON w.organization_id = t.organization_id"
                        + " JOIN membership m ON m.workspace_id = w.id WHERE w.id = ?")) {
            inspector.inspect(sql);
        }
        assertThat(reported).isEmpty();
    }

    @Test
    void shouldReportMirrorReadWhenTheWorkspaceRowIsOnlyExcluded() {
        assertMirrorViolation(
                "SELECT t.id FROM github.team t JOIN workspace w ON w.organization_id = t.organization_id"
                        + " JOIN membership m ON m.workspace_id = w.id WHERE NOT w.id = ?",
                "github.team");
    }

    @Test
    void shouldRejectCommitLinksReadByPullRequestAlone() {
        when(scopedTables.isScoped("github.pull_request_commit")).thenReturn(true);
        assertMirrorViolation(
                "select cp.commit_id from github.pull_request_commit cp where cp.pull_request_id=?",
                "github.pull_request_commit");
    }

    @Test
    void shouldRejectAnUnmappedMirrorReadKey() {
        when(scopedTables.isScoped("github.issue")).thenReturn(true);
        assertMirrorViolation("select i.id from github.issue i where i.author_id=?", "github.issue");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "delete from github.issue where author_id=?",
                "update github.issue set title=? where repository_id=?"
            })
    void shouldRejectAMirrorWriteByAnUnmappedKey(String sql) {
        when(scopedTables.isScoped("github.issue")).thenReturn(true);
        assertMirrorViolation(sql, "github.issue");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "select i.id from github.issue i where i.provider_id=? and i.native_id=?",
                "select m.user_id from github.organization_member m where m.organization_id=?"
            })
    void shouldAcceptMirrorReadsByTheirSyncScope(String sql) {
        lenient().when(scopedTables.isScoped(anyString())).thenReturn(true);
        newInspector().inspect(sql);
        assertThat(reported).isEmpty();
    }

    @Test
    void shouldAcceptMirrorPrimaryKeyLoad() {
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("SELECT r1_0.id, r1_0.name_with_owner FROM github.repository r1_0 WHERE r1_0.id = ?");
        assertThat(reported).isEmpty();
    }

    @Test
    void shouldKeepAcceptingAWorkspaceTableThatOnlyNamesItsWorkspaceColumn() {
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("SELECT f.id FROM feedback f JOIN item i ON i.workspace_id = f.workspace_id");
        assertThat(reported).isEmpty();
    }

    private void assertMirrorViolation(String sql, String mirror) {
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect(sql);
        assertThat(reported).containsExactly(new Report(sql, Set.of(mirror)));
    }

    // load by a list of bound keys (ADR 0004 fast paths)

    @Test
    void shouldAcceptALoadByAListOfBoundKeys() {
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("select r1_0.id,r1_0.name_with_owner from github.repository r1_0 where r1_0.id in (?,?)");
        inspector.inspect("select r1_0.id from github.repository r1_0 where r1_0.id in ( ? )");
        assertThat(reported).isEmpty();
    }

    @Test
    void shouldReportALoadOutsideAListOfBoundKeys() {
        WorkspaceStatementInspector inspector = newInspector();
        when(scopedTables.isScoped("github.repository")).thenReturn(true);
        List<String> statements = List.of(
                "select r1_0.id from github.repository r1_0 where r1_0.id not in (?,?)",
                "select r1_0.id from github.repository r1_0 where r1_0.id in (?, 1)",
                "select r1_0.id from github.repository r1_0 where r1_0.id in (?,?) or r1_0.is_private=?",
                "select r1_0.id from github.repository r1_0 where r1_0.id in (select m.repository_id from team_repository m)",
                "select r1_0.id from github.repository r1_0 where r1_0.id in ()",
                "select r1_0.id from github.repository r1_0 where r1_0.id in (1, 2)");
        for (String sql : statements) {
            inspector.inspect(sql);
        }
        assertThat(reported)
                .containsExactlyElementsOf(statements.stream()
                        .map(sql -> new Report(sql, Set.of("github.repository")))
                        .toList());
    }

    // A request thread's stack is small, and a key list as long as the fast path reads must not overflow it.
    private static void onSmallStack(Runnable inspection) {
        var failure = new AtomicReference<@Nullable Throwable>();
        var thread = Thread.ofPlatform().stackSize(256 * 1024).unstarted(() -> {
            try {
                inspection.run();
            } catch (Throwable thrown) {
                failure.set(thrown);
            }
        });
        thread.start();
        try {
            thread.join();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
        assertThat(failure.get()).isNull();
    }

    private static String reviewKeyList(int keys) {
        return "select r1_0.id,r1_0.status from review r1_0 where r1_0.id in (" + "?,".repeat(keys - 1) + "?)";
    }

    @Test
    void shouldAcceptALoadByTheLongestKeyListTheFastPathReads() {
        when(scopedTables.isScoped("review")).thenReturn(true);
        String sql = reviewKeyList(4_000);
        assertThat(sql).hasSizeLessThan(8192);
        onSmallStack(() -> newInspector().inspect(sql));
        assertThat(reported).isEmpty();
    }

    @Test
    void shouldReportALoadByAKeyListLongerThanTheFastPathReads() {
        when(scopedTables.isScoped("review")).thenReturn(true);
        String sql = reviewKeyList(10_000);
        onSmallStack(() -> newInspector().inspect(sql));
        assertThat(reported).containsExactly(new Report(sql, Set.of("review")));
    }

    // load by the complete composite key (ADR 0004 fast paths)

    private static final String REVIEWERS = "pull_request_requested_reviewers";

    private WorkspaceStatementInspector reviewerKeyInspector() {
        when(scopedTables.isScoped(REVIEWERS)).thenReturn(true);
        when(scopedTables.primaryKeyColumns(REVIEWERS)).thenReturn(Set.of("pull_request_id", "user_id"));
        return newInspector();
    }

    @Test
    void shouldAcceptALoadByTheCompleteCompositeKey() {
        WorkspaceStatementInspector inspector = reviewerKeyInspector();
        inspector.inspect("select rr1_0.pull_request_id,rr1_0.user_id,rr1_0.review_state from " + REVIEWERS
                + " rr1_0 where (rr1_0.pull_request_id,rr1_0.user_id) in ((?,?))");
        inspector.inspect("select rr1_0.review_state from " + REVIEWERS
                + " rr1_0 where (rr1_0.user_id, rr1_0.pull_request_id) in ((?, ?), (?, ?))");
        assertThat(reported).isEmpty();
    }

    @Test
    void shouldAcceptALoadByTheLongestCompositeKeyListTheFastPathReads() {
        WorkspaceStatementInspector inspector = reviewerKeyInspector();
        String sql = "select rr1_0.review_state from " + REVIEWERS
                + " rr1_0 where (rr1_0.pull_request_id,rr1_0.user_id) in (" + "(?,?),".repeat(1_299) + "(?,?))";
        assertThat(sql).hasSizeLessThan(8192);
        onSmallStack(() -> inspector.inspect(sql));
        assertThat(reported).isEmpty();
    }

    @Test
    void shouldReportALoadByPartOfTheCompositeKey() {
        String sql = "select rr1_0.review_state from " + REVIEWERS + " rr1_0 where (rr1_0.pull_request_id) in ((?))";
        reviewerKeyInspector().inspect(sql);
        assertThat(reported).containsExactly(new Report(sql, Set.of(REVIEWERS)));
    }

    @Test
    void shouldReportALoadByTheKeyAndANonKeyColumn() {
        String sql = "select rr1_0.review_state from " + REVIEWERS
                + " rr1_0 where (rr1_0.pull_request_id,rr1_0.user_id,rr1_0.review_state) in ((?,?,?))";
        reviewerKeyInspector().inspect(sql);
        assertThat(reported).containsExactly(new Report(sql, Set.of(REVIEWERS)));
    }

    @Test
    void shouldReportALoadByTheKeyBesideADisjunction() {
        String sql = "select rr1_0.review_state from " + REVIEWERS
                + " rr1_0 where (rr1_0.pull_request_id,rr1_0.user_id) in ((?,?)) or rr1_0.review_state=?";
        reviewerKeyInspector().inspect(sql);
        assertThat(reported).containsExactly(new Report(sql, Set.of(REVIEWERS)));
    }

    @Test
    void shouldReportATupleWhoseArityIsNotTheKeys() {
        String sql = "select rr1_0.review_state from " + REVIEWERS
                + " rr1_0 where (rr1_0.pull_request_id,rr1_0.user_id) in ((?,?),(?))";
        reviewerKeyInspector().inspect(sql);
        assertThat(reported).containsExactly(new Report(sql, Set.of(REVIEWERS)));
    }

    // table extraction

    @Test
    void unguardedScopedTableIsReported() {
        WorkspaceStatementInspector inspector = newInspector();
        when(scopedTables.isScoped("github.pull_request")).thenReturn(true);
        inspector.inspect("SELECT * FROM github.pull_request");
        assertThat(reported)
                .containsExactly(new Report("SELECT * FROM github.pull_request", Set.of("github.pull_request")));
    }

    @Test
    void globalTableQueryIsNotReported() {
        WorkspaceStatementInspector inspector = newInspector();
        when(scopedTables.isScoped("user")).thenReturn(false);
        inspector.inspect("SELECT * FROM \"user\"");
        assertThat(reported).isEmpty();
    }

    @Test
    void aTableOfAnotherSchemaNeverTakesTheRuleOfItsNamesake() {
        // public.group is global here, gitlab.group is not, and the workspace of one must not excuse the other.
        when(scopedTables.isScoped("gitlab.group")).thenReturn(true);
        lenient().when(scopedTables.isScoped("group")).thenReturn(false);
        String sql = "SELECT g.name FROM \"gitlab\".\"group\" g JOIN \"group\" p ON p.name = g.name";
        newInspector().inspect(sql);
        assertThat(reported).containsExactly(new Report(sql, Set.of("gitlab.group")));
    }

    /** The fast paths ask about the table with its schema: a key of the namesake in {@code public} opens nothing. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "SELECT n.body FROM gitlab.note n WHERE n.issue_id = ?",
                "DELETE FROM gitlab.note WHERE issue_id = ?",
                "UPDATE gitlab.note SET body = ? WHERE issue_id = ?"
            })
    void aKeyOfTheNamesakeDoesNotOpenATableOfAnotherSchema(String sql) {
        when(scopedTables.isScoped("gitlab.note")).thenReturn(true);
        lenient()
                .when(scopedTables.isSingleKeyColumn(eq("note"), eq("issue_id"), anyBoolean()))
                .thenReturn(true);
        newInspector().inspect(sql);
        assertThat(reported).containsExactly(new Report(sql, Set.of("gitlab.note")));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "SELECT n.body FROM gitlab.note n WHERE n.id = ?",
                "SELECT n.body FROM \"gitlab\".\"note\" n WHERE n.id IN (?, ?)",
                "DELETE FROM gitlab.note WHERE id = ?",
                "UPDATE gitlab.note SET body = ? WHERE id = ?",
                "DELETE FROM gitlab.issue_label WHERE issue_id = ? AND label_id = ?",
                "SELECT l.label_id FROM gitlab.issue_label l WHERE (l.issue_id, l.label_id) IN ((?, ?))"
            })
    void aTableOfAnotherSchemaIsReachedByItsOwnKey(String sql) {
        lenient().when(scopedTables.isScoped(anyString())).thenReturn(true);
        lenient().when(scopedTables.isManyToManyJoinTable("gitlab.issue_label")).thenReturn(true);
        lenient().when(scopedTables.primaryKeyColumns("gitlab.issue_label")).thenReturn(Set.of("issue_id", "label_id"));
        newInspector().inspect(sql);
        assertThat(reported).isEmpty();
    }

    @Test
    void thePublicSchemaIsLeftOutOfATableName() {
        WorkspaceStatementInspector inspector = newInspector();
        when(scopedTables.isScoped("feedback")).thenReturn(true);
        inspector.inspect("SELECT * FROM public.feedback");
        assertThat(reported).containsExactly(new Report("SELECT * FROM public.feedback", Set.of("feedback")));
    }

    @Test
    void backslashEscapedPostgresCastDoesNotPropagate() {
        // @Query native queries can contain Postgres casts like
        // CONCAT(:id\:\:text, ...). The inspector MUST NOT propagate exceptions on those —
        // would brick UserRepository.tryAcquireLoginLock and the whole context.
        WorkspaceStatementInspector inspector = newInspector();
        String sql = "SELECT pg_try_advisory_xact_lock(hashtext(CONCAT(?\\:\\:text, ':', LOWER(?))))";
        String returned = inspector.inspect(sql);
        assertThat(returned).isEqualTo(sql);
        assertThat(reported).isEmpty();
    }

    // DML semantics

    @Test
    void insertOnScopedTableIsAllowed() {
        // The INSERT of bound values at flush time reads no workspace rows.
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("insert into review_check (id, title, practice_id) values (?, ?, ?)");
        assertThat(reported).isEmpty();
        verifyNoInteractions(scopedTables);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "INSERT INTO audit_fixture (workspace_id, title) SELECT ?, title FROM practice",
                "/* copy rows */ INSERT INTO audit_fixture (workspace_id, title) SELECT ?, title FROM practice",
                "INSERT INTO audit_fixture AS target (workspace_id, title) SELECT ?, title FROM practice"
            })
    void shouldInspectTheReadInsideAnInsert(String sql) {
        when(scopedTables.isScoped("practice")).thenReturn(true);
        newInspector().inspect(sql);

        assertThat(reported).containsExactly(new Report(sql, Set.of("practice")));
    }

    @Test
    void shouldInspectTheTableExpressionInsideAnInsert() {
        String sql = "INSERT INTO audit_fixture TABLE practice";
        when(scopedTables.isScoped("practice")).thenReturn(true);
        newInspector().inspect(sql);

        assertThat(reported).containsExactly(new Report(sql, Set.of("practice")));
    }

    @Test
    void pkOnlyDeleteOnScopedTableIsAllowed() {
        // Hibernate emits delete-by-id for delete(entity)/deleteById(id). The row was
        // loaded into the persistence context within a workspace-checked transaction;
        // requiring an additional workspace_id predicate would force @WorkspaceAgnostic
        // onto every repository.
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("delete from practice where id=?");
        assertThat(reported).isEmpty();
    }

    @Test
    void pkOnlyUpdateOnScopedTableIsAllowed() {
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("update practice set name=?, updated_at=? where id=?");
        assertThat(reported).isEmpty();
    }

    @Test
    void deleteJoinTableByParentFkIsAllowed() {
        when(scopedTables.isSingleKeyColumn("issue_blocking", "blocked_issue_id", true))
                .thenReturn(true);
        // @ManyToMany cascade-delete on the join table when a parent is removed:
        // Hibernate emits DELETE FROM join_table WHERE <parent>_id = ?. Safe — the caller
        // already had the parent's PK (workspace-scoped at retrieval).
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("delete from issue_blocking where blocked_issue_id=?");
        verify(scopedTables).isSingleKeyColumn("issue_blocking", "blocked_issue_id", true);
        assertThat(reported).isEmpty();
    }

    @Test
    void deleteManyToManyJoinTableRowByBothKeysIsAllowed() {
        // Removing one element of a @ManyToMany: Hibernate deletes the join-table row by both
        // foreign keys. The table is known from the mapping metamodel, not from its name.
        WorkspaceStatementInspector inspector = newInspector();
        when(scopedTables.isManyToManyJoinTable("issue_label")).thenReturn(true);
        inspector.inspect("delete from issue_label where issue_id=? and label_id=?");
        inspector.inspect("DELETE FROM \"issue_label\" WHERE \"issue_id\"=? AND \"label_id\"=?");
        assertThat(reported).isEmpty();
    }

    @Test
    void twoForeignKeysOnAnEntityTableStillRequireWorkspaceId() {
        // feedback.id is the key; developer_id and review_id are ordinary columns, so
        // this shape must not pass on the strength of two *_id names.
        WorkspaceStatementInspector inspector = newInspector();
        when(scopedTables.isScoped("feedback")).thenReturn(true);
        String sql = "delete from feedback where developer_id=? and review_id=?";
        inspector.inspect(sql);
        assertThat(reported).containsExactly(new Report(sql, Set.of("feedback")));
    }

    @Test
    void joinTableAllowanceIsDeleteByBothKeysAndNothingElse() {
        WorkspaceStatementInspector inspector = newInspector();
        when(scopedTables.isScoped("issue_label")).thenReturn(true);
        when(scopedTables.isManyToManyJoinTable("issue_label")).thenReturn(true);
        for (String sql : List.of(
                "delete from issue_label where issue_id=? or label_id=?",
                "delete from issue_label where issue_id=? and name=?",
                "update issue_label set label_id=? where issue_id=? and label_id=?",
                "delete from issue_label where issue_id=? and label_id=? and version=?")) {
            inspector.inspect(sql);
            assertThat(reported).last().isEqualTo(new Report(sql, Set.of("issue_label")));
        }
    }

    @Test
    void optimisticLockUpdateIsAllowed() {
        // Hibernate appends "AND version = ?" to UPDATEs for entities with @Version.
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("update notification_subscription set enabled=?,kind=?,version=? where id=? and version=?");
        assertThat(reported).isEmpty();
    }

    @Test
    void deleteWithExtraPredicateStillRequiresWorkspaceId() {
        // The key-only allowance covers conjunctions of keys, never a non-key column: that is a
        // hand-written query where we still want the workspace_id discipline.
        WorkspaceStatementInspector inspector = newInspector();
        when(scopedTables.isScoped("practice")).thenReturn(true);
        inspector.inspect("delete from practice where id=? and slug=?");
        assertThat(reported)
                .containsExactly(new Report("delete from practice where id=? and slug=?", Set.of("practice")));
    }

    @Test
    void hibernateEntityLoadByPkIsAllowed() {
        // Hibernate-emitted entity load / lazy fetch SQL: SELECT ... FROM table alias
        // WHERE alias.id = ?. Safe because the caller already had the surrogate PK.
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("select r1_0.id,r1_0.archived,r1_0.created_at,r1_0.html_url,r1_0.name "
                + "from github.repository r1_0 where r1_0.id=?");
        assertThat(reported).isEmpty();
    }

    @Test
    void hibernateEntityLoadByPkWithJoinsIsAllowed() {
        // Eager @ManyToOne fetches add LEFT JOINs but the WHERE is still <alias>.id = ?.
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("select r1_0.id,o1_0.id,o1_0.login "
                + "from github.repository r1_0 "
                + "left join organization o1_0 on r1_0.organization_id=o1_0.id "
                + "where r1_0.id=?");
        assertThat(reported).isEmpty();
    }

    @Test
    void selectWithoutPkPredicateStillEnforced() {
        // Don't let PK-only allowance leak into broader SELECT patterns.
        WorkspaceStatementInspector inspector = newInspector();
        when(scopedTables.isScoped("github.pull_request")).thenReturn(true);
        inspector.inspect("select pr1_0.id from github.pull_request pr1_0 where pr1_0.state=?");
        assertThat(reported)
                .containsExactly(new Report(
                        "select pr1_0.id from github.pull_request pr1_0 where pr1_0.state=?",
                        Set.of("github.pull_request")));
    }

    @Test
    void hibernateCollectionLoadByParentFkIsAllowed() {
        when(scopedTables.isSingleKeyColumn("issue_label", "label_id", false)).thenReturn(true);
        // Hibernate-emitted @ManyToMany collection initialisation queries the join table
        // filtered by the parent's FK column. The join table inherits scope from the
        // parent's PK, which the caller already had.
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("select i1_0.label_id,i1_1.id,i1_1.body,i1_1.title "
                + "from issue_label i1_0 "
                + "join github.issue i1_1 on i1_0.issue_id=i1_1.id "
                + "where i1_0.label_id=?");
        verify(scopedTables).isSingleKeyColumn("issue_label", "label_id", false);
        assertThat(reported).isEmpty();
    }

    @Test
    void loadByAForeignKeyThatNoCollectionMapsIsReported() {
        // A derived findByDeveloperId: one *_id predicate, but not a key the caller held, so it reaches every
        // workspace's rows that name that developer.
        when(scopedTables.isScoped("review_item")).thenReturn(true);
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("select r1_0.id,r1_0.state from review_item r1_0 where r1_0.developer_id=?");
        assertThat(reported).extracting(Report::tables).containsExactly(Set.of("review_item"));
    }

    @Test
    void writeByAForeignKeyThatNoCollectionMapsIsReported() {
        when(scopedTables.isScoped("review_item")).thenReturn(true);
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("update review_item set state=? where developer_id=?");
        assertThat(reported).extracting(Report::tables).containsExactly(Set.of("review_item"));
    }

    @Test
    void everyTableOfACommaJoinIsChecked() {
        // Only the first table after FROM was read, so a scoped table later in the list escaped the check.
        when(scopedTables.isScoped("practice")).thenReturn(true);
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("select l.name from label_catalog l, practice p where p.slug=l.name");
        assertThat(reported).extracting(Report::tables).containsExactly(Set.of("practice"));
    }

    @Test
    void collectionKeyOfAWorkspaceOwnedParentLoadsButDoesNotWrite() {
        // An inverse @OneToMany is loaded by its key, but Hibernate never clears it by that key, so a write by it
        // would reach every row that names the parent.
        when(scopedTables.isScoped("review_item")).thenReturn(true);
        when(scopedTables.isSingleKeyColumn("review_item", "review_id", false)).thenReturn(true);
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("select r1_0.id,r1_0.state from review_item r1_0 where r1_0.review_id=?");
        assertThat(reported).isEmpty();
        inspector.inspect("update review_item set state=? where review_id=?");
        assertThat(reported).extracting(Report::tables).containsExactly(Set.of("review_item"));
    }

    @Test
    void negatedKeyIsReported() {
        when(scopedTables.isScoped("review_item")).thenReturn(true);
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("select r1_0.id from review_item r1_0 where not r1_0.id=?");
        assertThat(reported).extracting(Report::tables).containsExactly(Set.of("review_item"));
    }

    @Test
    void keyComparedOutsideTheWhereClauseIsReported() {
        when(scopedTables.isScoped("review_item")).thenReturn(true);
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("select r1_0.id=? as mine,r1_0.state from review_item r1_0 where r1_0.developer_id=?");
        assertThat(reported).extracting(Report::tables).containsExactly(Set.of("review_item"));
    }

    @Test
    void keyInASubqueryDoesNotExemptTheOuterTable() {
        when(scopedTables.isScoped("practice")).thenReturn(true);
        when(scopedTables.isScoped("review_check")).thenReturn(true);
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect(
                "select (select 1 from review_check r where r.id=?) as x, p.slug from practice p where p.slug=?");
        assertThat(reported).extracting(Report::tables).containsExactly(Set.of("practice", "review_check"));
    }

    @Test
    void aKeyedUnionBranchDoesNotExemptAnUnkeyedOne() {
        when(scopedTables.isScoped("practice")).thenReturn(true);
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect(
                "select p.id from practice p where p.id=? union all select p.id from practice p where p.slug=?");
        assertThat(reported).extracting(Report::tables).containsExactly(Set.of("practice"));
    }

    @Test
    void aDisjunctionIsNotHiddenByPostgresStringQuoting() {
        when(scopedTables.isScoped("practice")).thenReturn(true);
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("select p.id from practice p where p.slug = E'\\'' or true or p.slug = '' and p.id = ?");
        inspector.inspect("select p.id from practice p where p.slug = $$'$$ or true or p.slug = $$'$$ and p.id = ?");
        assertThat(reported).extracting(Report::tables).containsExactly(Set.of("practice"), Set.of("practice"));
    }

    @Test
    void aKeyInsideANestedSubqueryDoesNotPinTheOuterRows() {
        when(scopedTables.isScoped("practice")).thenReturn(true);
        when(scopedTables.isScoped("review_check")).thenReturn(true);
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("select p.id from practice p where exists (select 1 from review_check p where p.id=?)");
        assertThat(reported).extracting(Report::tables).containsExactly(Set.of("practice", "review_check"));
    }

    @Test
    void mirrorReadByItsScopeInEachUnionBranchIsAllowedButNotBehindADerivedTable() {
        when(scopedTables.isScoped("git_commit")).thenReturn(true);
        WorkspaceStatementInspector inspector = newInspector();
        String branch =
                "select distinct on (gc.author_email) gc.author_email as email, gc.sha as sha from git_commit gc"
                        + " where gc.repository_id = ? and gc.author_id is null";
        inspector.inspect(branch + " union all " + branch);
        assertThat(reported).isEmpty();

        inspector.inspect("select sub.email, sub.sha from (" + branch + ") sub");
        assertThat(reported).extracting(Report::tables).containsExactly(Set.of("git_commit"));
    }

    @Test
    void hibernateOneToManyByParentFkIsAllowed() {
        when(scopedTables.isSingleKeyColumn("issue_comment", "issue_id", false)).thenReturn(true);
        // @OneToMany owned by the child via FK: SELECT c.* FROM comment c WHERE c.issue_id = ?
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("select c1_0.id,c1_0.body from issue_comment c1_0 where c1_0.issue_id=?");
        verify(scopedTables).isSingleKeyColumn("issue_comment", "issue_id", false);
        assertThat(reported).isEmpty();
    }

    @Test
    void hibernateBatchedCollectionLoadByParentFkIsAllowed() {
        when(scopedTables.isSingleKeyColumn("label", "repository_id", false)).thenReturn(true);
        // The query that took production down: Repository.labels carries @BatchSize, so Hibernate
        // fills several repositories' label collections in one round trip and writes the parent FK
        // predicate as "= any(?)" rather than "= ?". Same safety argument as the unbatched form —
        // the caller already held every key in the array — so it stays on the fast path.
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("select l1_0.repository_id,l1_0.id,l1_0.color,l1_0.name "
                + "from label l1_0 where l1_0.repository_id=any(?)");
        verify(scopedTables).isSingleKeyColumn("label", "repository_id", false);
        assertThat(reported).isEmpty();
    }

    @Test
    void batchedParentFkDisjoinedWithOrStillEnforced() {
        // The batched form earns the fast path only while the array predicate is what pins the
        // review_check set. A disjunction widens it past those keys exactly as it does for "= ?".
        WorkspaceStatementInspector inspector = newInspector();
        when(scopedTables.isScoped("label")).thenReturn(true);
        String sql = "select l1_0.id from label l1_0 where l1_0.repository_id=any(?) or l1_0.color='ffffff'";
        inspector.inspect(sql);
        assertThat(reported).containsExactly(new Report(sql, Set.of("label")));
    }

    @Test
    void pkPredicateDisjoinedWithOrStillEnforced() {
        // Disjunctions can broaden a primary-key query beyond one row; additional conjunctions cannot.
        WorkspaceStatementInspector inspector = newInspector();
        when(scopedTables.isScoped("practice")).thenReturn(true);
        String sql = "select p1_0.id from practice p1_0 where p1_0.id=? or p1_0.hidden=false";
        inspector.inspect(sql);
        assertThat(reported).containsExactly(new Report(sql, Set.of("practice")));
    }

    @Test
    void pkLoadWithCorrelationFreeExistsSubqueryIsAllowed() {
        // Policy: an outer load still pinned to a single keyed row by <alias>.id = ?, with a
        // correlation-free EXISTS guard, stays on the PK-only fast path — the projected review_check set
        // is
        // still the one keyed row, so it is tenancy-safe by construction.
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect(
                "select p1_0.id from practice p1_0 where p1_0.id=? and exists (select 1 from review_check" + " o)");
        assertThat(reported).isEmpty();
    }

    @Test
    void malformedSingleQuotedTableIdentifierStillEnforced() {
        // A malformed single open-quote identifier ("practice with no closing quote) must not slip
        // past the
        // scoped lookup: every stray quote char goes, so the lowercase name still
        // resolves to the
        // scoped set (degrade toward OVER-reporting, never under-reporting).
        WorkspaceStatementInspector inspector = newInspector();
        when(scopedTables.isScoped("practice")).thenReturn(true);
        String sql = "select x from \"practice where y=?";
        inspector.inspect(sql);
        assertThat(reported).containsExactly(new Report(sql, Set.of("practice")));
    }

    @Test
    void hibernateSingleTableInheritanceLoadIsAllowed() {
        // Single-table inheritance: SELECT … FROM issue alias WHERE alias.id = ? AND
        // alias.<discriminator> = '<subtype>'. The PK predicate still pins the review_check set.
        WorkspaceStatementInspector inspector = newInspector();
        inspector.inspect("select pr1_0.id,pr1_0.body,pr1_0.title "
                + "from github.issue pr1_0 "
                + "where pr1_0.id=? and pr1_0.issue_type='PullRequest'");
        assertThat(reported).isEmpty();
    }

    // composite primary keys: the mapping metamodel decides, never a naming convention

    @Test
    void updateByCompleteCompositeKeyIsAllowed() {
        // The production shape: an @EmbeddedId association entity carrying a payload column.
        // Collaborator sync aborted on this until the key came from the metamodel.
        WorkspaceStatementInspector inspector = newInspector();
        // Without this the table is unscoped, the standard check passes it anyway, and the
        // assertion below holds even if the rule under test never fires.
        when(scopedTables.isScoped("github.repository_collaborator")).thenReturn(true);
        when(scopedTables.primaryKeyColumns("github.repository_collaborator"))
                .thenReturn(Set.of("repository_id", "user_id"));
        inspector.inspect(
                "update github.repository_collaborator set permission=? where repository_id=? and" + " \"user_id\"=?");
        inspector.inspect("delete from github.repository_collaborator where repository_id=? and user_id=?");
        assertThat(reported).isEmpty();
    }

    @Test
    void compositeKeyAllowanceToleratesTheOptimisticLock() {
        WorkspaceStatementInspector inspector = newInspector();
        when(scopedTables.isScoped("github.repository_collaborator")).thenReturn(true);
        when(scopedTables.primaryKeyColumns("github.repository_collaborator"))
                .thenReturn(Set.of("repository_id", "user_id"));
        inspector.inspect("update github.repository_collaborator set permission=? where repository_id=? and"
                + " user_id=? and version=?");
        assertThat(reported).isEmpty();
    }

    @Test
    void aPartialOrPaddedKeyIsNotACompleteKey() {
        // Fewer columns than the key reaches more than one row; more columns is a hand-written
        // query the standard check must still see.
        WorkspaceStatementInspector inspector = newInspector();
        when(scopedTables.isScoped("github.repository_collaborator")).thenReturn(true);
        when(scopedTables.primaryKeyColumns("github.repository_collaborator"))
                .thenReturn(Set.of("repository_id", "user_id"));
        for (String sql : List.of(
                "update github.repository_collaborator set permission=? where repository_id=? and" + " permission=?",
                "delete from github.repository_collaborator where repository_id=? and user_id=?" + " and permission=?",
                "delete from github.repository_collaborator where repository_id=? or user_id=?",
                "delete from github.repository_collaborator where repository_id=? and" + " repository_id=?",
                "delete from github.repository_collaborator where repository_id=? and user_id in"
                        + " (select id from \"user\")")) {
            inspector.inspect(sql);
            assertThat(reported).last().isEqualTo(new Report(sql, Set.of("github.repository_collaborator")));
        }
    }

    @Test
    void aTableTheMetamodelDoesNotKnowFailsClosed() {
        // Before ApplicationReady the key map is empty. Unsure must mean reported, not allowed.
        WorkspaceStatementInspector inspector = newInspector();
        when(scopedTables.isScoped("github.repository_collaborator")).thenReturn(true);
        when(scopedTables.primaryKeyColumns("github.repository_collaborator")).thenReturn(Set.of());
        String sql = "update github.repository_collaborator set permission=? where repository_id=? and" + " user_id=?";
        inspector.inspect(sql);
        assertThat(reported).containsExactly(new Report(sql, Set.of("github.repository_collaborator")));
    }

    @Test
    void aSingleColumnKeyIsCoveredTooWhenTheMetamodelNamesIt() {
        // `code`, not `id`: KEY_EQUALS_PARAMETER matches only `id` or `*_id`, so a key named this
        // way can reach the allowance under test and nothing else.
        WorkspaceStatementInspector inspector = newInspector();
        when(scopedTables.isScoped("bad_practice")).thenReturn(true);
        when(scopedTables.primaryKeyColumns("bad_practice")).thenReturn(Set.of("code"));
        inspector.inspect("update bad_practice set title=? where code=?");
        assertThat(reported).isEmpty();
    }

    @Test
    void aWhereClauseHiddenBehindACommentIsNotAWhereClause() {
        // PostgreSQL reads the second line as a comment and updates every row, so the statement the
        // database runs has no WHERE at all.
        WorkspaceStatementInspector inspector = newInspector();
        when(scopedTables.isScoped("github.repository_collaborator")).thenReturn(true);
        when(scopedTables.primaryKeyColumns("github.repository_collaborator"))
                .thenReturn(Set.of("repository_id", "user_id"));
        for (String sql : List.of(
                "update github.repository_collaborator set permission=?\n" + "-- where repository_id=? and user_id=?",
                "update github.repository_collaborator set permission=? /* */ where" + " repository_id=? and user_id=?",
                "update github.repository_collaborator set permission=? where repository_id=? and"
                        + " user_id=? -- and more")) {
            inspector.inspect(sql);
            assertThat(reported).last().isEqualTo(new Report(sql, Set.of("github.repository_collaborator")));
        }
    }

    @Test
    void aKeyedTargetDoesNotExemptWhatItsAssignmentReads() {
        // One row changes, but the value written is read from every workspace's rows.
        WorkspaceStatementInspector inspector = newInspector();
        when(scopedTables.isScoped("github.repository_collaborator")).thenReturn(true);
        when(scopedTables.primaryKeyColumns("github.repository_collaborator"))
                .thenReturn(Set.of("repository_id", "user_id"));
        String sql = "update github.repository_collaborator set permission=(select max(permission) from "
                + "repository_collaborator) where repository_id=? and user_id=?";
        inspector.inspect(sql);
        assertThat(reported).containsExactly(new Report(sql, Set.of("github.repository_collaborator")));
    }

    @Test
    void anAssignmentMustBeABoundParameterAndNotAnExpressionThatReads() {
        // PostgreSQL spells a read more than one way. `TABLE t` is a SELECT equivalent, so a
        // keyword blacklist cannot decide this; only "every assignment is a bound parameter" can.
        WorkspaceStatementInspector inspector = newInspector();
        when(scopedTables.isScoped("github.repository_collaborator")).thenReturn(true);
        when(scopedTables.primaryKeyColumns("github.repository_collaborator"))
                .thenReturn(Set.of("repository_id", "user_id"));
        for (String sql : List.of(
                "update github.repository_collaborator set permission=case when exists (table"
                        + " repository_collaborator offset 1) then ? else ? end where"
                        + " repository_id=? and user_id=?",
                "update github.repository_collaborator set permission=(select max(permission) from"
                        + " repository_collaborator) where repository_id=? and user_id=?",
                "update github.repository_collaborator set permission=coalesce(permission,?) where"
                        + " repository_id=? and user_id=?")) {
            inspector.inspect(sql);
            assertThat(reported).last().isEqualTo(new Report(sql, Set.of("github.repository_collaborator")));
        }
    }

    @Test
    void theSingleKeyFormIsHeldToTheSameRules() {
        WorkspaceStatementInspector inspector = newInspector();
        when(scopedTables.isScoped("github.repository_collaborator")).thenReturn(true);
        for (String sql : List.of(
                "update github.repository_collaborator set permission=?\n-- where repository_id=?",
                "update github.repository_collaborator set permission=(select max(permission) from"
                        + " repository_collaborator) where repository_id=?",
                "update github.repository_collaborator set permission=case when exists (table"
                        + " repository_collaborator) then ? else ? end where"
                        + " repository_id=?")) {
            inspector.inspect(sql);
            assertThat(reported).last().isEqualTo(new Report(sql, Set.of("github.repository_collaborator")));
        }
    }

    @Test
    void aStatementLongerThanTheOrmEmitsDeclinesTheFastPath() {
        // The bound keeps a reluctant match over pathological whitespace from costing more than the
        // check it would have skipped. Declining is safe: the standard check still reports.
        WorkspaceStatementInspector inspector = newInspector();
        when(scopedTables.isScoped("github.repository_collaborator")).thenReturn(true);
        when(scopedTables.primaryKeyColumns("github.repository_collaborator"))
                .thenReturn(Set.of("repository_id", "user_id"));
        String sql = "delete from github.repository_collaborator where repository_id" + " ".repeat(9000)
                + "=? and user_id=?";
        inspector.inspect(sql);
        assertThat(reported).containsExactly(new Report(sql, Set.of("github.repository_collaborator")));
    }
}
