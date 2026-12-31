package de.tum.cit.aet.hephaestus.platform.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import io.micrometer.core.instrument.Counter;
import java.util.ArrayList;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The composite-key allowance against the real Hibernate mapping metamodel rather than a stubbed
 * one. {@link WorkspaceStatementInspectorTest} proves the rule reads a key correctly; this proves
 * the key it reads is the one Hibernate actually maps, which is what decides whether collaborator
 * sync runs in production.
 */
class TenancyCompositeKeyIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private WorkspaceScopedTables scopedTables;

    @Test
    void shouldNameAsSingleKeysOnlyPrimaryKeysAndCollectionKeysOfWorkspaceOwnedParents() {
        assertThat(scopedTables.isSingleKeyColumn("review_job", "id", false)).isTrue();
        assertThat(scopedTables.isSingleKeyColumn("review_job", "id", true)).isTrue();
        // No collection maps review_job by its review, so a derived findByReviewId must bind the workspace.
        assertThat(scopedTables.isSingleKeyColumn("review_job", "review_id", false))
                .isFalse();
        // User is global: its mappedBy collections span every workspace, so their keys are not keys here.
        assertThat(scopedTables.isSingleKeyColumn("issue", "author_id", false)).isFalse();
    }

    @Test
    void shouldRecognizeMirrorCollectionsButNotUnrelatedForeignKeys() {
        assertThat(scopedTables.isSingleKeyColumn("github.label", "repository_id", false))
                .isTrue();
        assertThat(scopedTables.isSingleKeyColumn("github.issue_blocking", "blocked_issue_id", true))
                .isTrue();
        assertThat(scopedTables.isSingleKeyColumn("github.issue", "author_id", true))
                .isFalse();
    }

    @Test
    void anEmbeddedIdAssociationReportsBothOfItsKeyColumns() {
        assertThat(scopedTables.primaryKeyColumns("github.repository_collaborator"))
                .containsExactlyInAnyOrder("repository_id", "user_id");
    }

    @Test
    void shouldRequireTheWorkspaceForTheMembershipView() {
        var refused = new ArrayList<Set<String>>();
        var inspector = new WorkspaceStatementInspector(
                scopedTables, (sql, unguardedTables) -> refused.add(unguardedTables), mock(Counter.class));

        inspector.inspect("select account_id from member_view where workspace_id=?");
        assertThat(refused).isEmpty();

        inspector.inspect("select account_id from member_view where account_id=?");
        assertThat(refused).containsExactly(Set.of("member_view"));
    }

    @Test
    void theStatementCollaboratorSyncEmitsIsAllowed() {
        // Verbatim from the production log that aborted `prompt-edu`'s collaborator sync.
        String sql = "update github.repository_collaborator set permission=? where repository_id=? and \"user_id\"=?";
        TenancyViolationReporter reporter = mock(TenancyViolationReporter.class);
        WorkspaceStatementInspector inspector =
                new WorkspaceStatementInspector(scopedTables, reporter, mock(Counter.class));

        inspector.inspect(sql);

        verifyNoInteractions(reporter);
    }

    @Test
    void aWhereClauseThatIsNotTheKeyIsStillReported() {
        // The allowance is the whole key and nothing else. A non-key column alongside a key column
        // is the shape this rule must not accept, and the metamodel is what settles it.
        String sql = "update github.repository_collaborator set permission=? where repository_id=? and permission=?";
        TenancyViolationReporter reporter = mock(TenancyViolationReporter.class);
        WorkspaceStatementInspector inspector =
                new WorkspaceStatementInspector(scopedTables, reporter, mock(Counter.class));

        inspector.inspect(sql);

        verify(reporter).report(sql, Set.of("github.repository_collaborator"));
    }
}
