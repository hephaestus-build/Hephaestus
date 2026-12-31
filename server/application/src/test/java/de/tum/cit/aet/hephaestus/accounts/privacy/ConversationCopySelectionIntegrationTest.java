package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OutlinePersonCopyScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationBasis;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationContextChanges;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.mentoring.conversation.adapter.ConversationToolResultCopyPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentoring.conversation.spi.RecordedChats;
import de.tum.cit.aet.hephaestus.reviews.spi.StoredResults;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/** Which workspaces the step that redacts copied tool results selects. */
class ConversationCopySelectionIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ApplicationContext beans;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void shouldSelectTheWorkspacesOfIndexedWorkAndThreadsEvenWithoutMembership() {
        var admin = persistUser("copy-custodian");
        var issues = createWorkspace("copy-issues", "Issues", "copy-issues", AccountType.ORG, admin);
        var changes = createWorkspace("copy-changes", "Changes", "copy-changes", AccountType.ORG, admin);
        var threads = createWorkspace("copy-threads", "Threads", "copy-threads", AccountType.ORG, admin);
        var other = createWorkspace("copy-other-kind", "Other", "copy-other-kind", AccountType.ORG, admin);
        PostgreSQLTestContainer.ownerJdbc().update("""
            INSERT INTO item(workspace_id,kind,source_tool,source_id,removed_at) VALUES
              (?,'scm.issue','GITHUB',818001,now()), (?,'scm.pull_request','GITHUB',818002,NULL),
              (?,'scm.repository','GITHUB',818001,NULL)
            """, issues.getId(), changes.getId(), other.getId());
        var thread = Objects.requireNonNull(jdbc.queryForObject("""
            INSERT INTO slack.thread(workspace_id,slack_channel_id,slack_thread_ts)
            VALUES (?,'C-COPY','1700000000.000001') RETURNING id
            """, Long.class, threads.getId()));
        var person = new PersonScope(null, List.of(), List.of(), List.of(thread), List.of(), List.of(818001L, 818002L));
        assertThat(store(Optional.empty()).select(person).rows())
                .allSatisfy(row -> assertThat(row.columns()).containsEntry("broad", "true"))
                .extracting(row -> row.columns().get("workspace_id"))
                .containsExactly(
                        issues.getId().toString(),
                        changes.getId().toString(),
                        threads.getId().toString());
        var outline = mock(OutlinePersonCopyScope.class);
        when(outline.onlyOutline(person)).thenReturn(true);
        when(outline.selectSources(person)).thenReturn(new OutlinePersonCopyScope.Selection(Map.of(), true));
        assertThat(store(Optional.of(outline)).select(person).rows()).isEmpty();
    }

    private PersonDataContributor store(Optional<OutlinePersonCopyScope> outline) {
        return new ConversationToolResultCopyPersonDataCatalog(
                        beans.getBean(NamedParameterJdbcTemplate.class),
                        beans.getBean(ObjectMapper.class),
                        beans.getBean(ConversationRedaction.class),
                        beans.getBean(ConversationContextChanges.class),
                        beans.getBean(ConversationContextFence.class),
                        beans.getBean(WorkspaceMemberships.class),
                        beans.getBean(RecordedChats.class),
                        outline,
                        beans.getBean(ConversationBasis.class),
                        beans.getBean(RecordedScmWork.class),
                        beans.getBean(StoredResults.class))
                .contributors()
                .getFirst();
    }
}
