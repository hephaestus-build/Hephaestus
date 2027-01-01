package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.SyncLabelData;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label.dto.GitLabLabelDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class GitLabLabelProcessorIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private GitLabLabelRepository labels;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private final GitLabProjectAdmission admission = mock(GitLabProjectAdmission.class);
    private GitLabProjectAdmission.ProjectRead read;
    private GitLabLabelProcessor processor;
    private Project project;

    @BeforeEach
    void prepare() {
        project = new Project();
        project.setServerId(Objects.requireNonNull(ensureGitLabProvider().getId()));
        project.setNativeId(123L);
        project.setPathWithNamespace("course/project");
        project = projects.saveAndFlush(project);
        read = GitLabAdmissionTestFixtures.permit(admission, 1L, project, 3L);
        processor = new GitLabLabelProcessor(labels, admission);
    }

    @Test
    void listingUpdatesTheLabelNamedByAnIssue() {
        transactions.executeWithoutResult(status -> {
            var current = new HashSet<GitLabLabel>();
            var named = List.of(new SyncLabelData(123L, "bug", "#ff0000"));
            assertThat(processor.replace(current, named, project)).isTrue();
            assertThat(processor.replace(current, named, project)).isFalse();
            assertThat(processor.replace(current, null, project)).isFalse();
            var first = current.iterator().next();
            assertThat(first.getDescription()).isNull();
            var listed = new GitLabLabelDTO(
                    123L, false, "defect", "#00ff00", "A defect", "2026-01-15T10:00:00Z", "2026-01-15T11:00:00Z");
            assertThat(processor.process(listed, project, read)).isTrue();
            assertThat(processor.process(listed, project, read)).isTrue();
            labels.flush();
            assertThat(storedIds()).containsExactly(123L);
            assertThat(labels.findByServerIdAndNativeId(project.getServerId(), 123L))
                    .hasValueSatisfying(row -> {
                        assertThat(row.getId()).isEqualTo(first.getId());
                        assertThat(row.getName()).isEqualTo("defect");
                        assertThat(row.getDescription()).isEqualTo("A defect");
                        assertThat(row.getColor()).isEqualTo("#00ff00");
                        assertThat(row.getCreatedAt()).isEqualTo("2026-01-15T10:00:00Z");
                        assertThat(row.getUpdatedAt()).isEqualTo("2026-01-15T11:00:00Z");
                        assertThat(row.getLastSyncAt()).isNotNull();
                    });
        });
    }

    @Test
    void aGroupLabelReplacesTheProjectsCopy() {
        transactions.executeWithoutResult(status -> {
            processor.process(new GitLabLabelDTO(1L, false, "shared", null, null, null, null), project, read);
            processor.process(new GitLabLabelDTO(2L, true, "shared", null, null, null, null), project, read);
            labels.flush();
            assertThat(storedIds()).containsExactly(2L);
            assertThat(labels.findByServerIdAndNativeId(project.getServerId(), 2L))
                    .hasValueSatisfying(label -> assertThat(label.getProject()).isNull());
        });
    }

    @Test
    void onlyAnAdmittedListRemovesUnlistedLabels() {
        transactions.executeWithoutResult(status -> {
            var dto = new GitLabLabelDTO(7L, false, "bug", null, null, null, null);
            processor.process(dto, project, read);
            assertThat(processor.removeUnlisted(project, Set.of(7L), read)).isZero();
            when(admission.hold(read)).thenReturn(false);
            assertThat(processor.removeUnlisted(project, Set.of(), read)).isZero();
            assertThat(labels.findByServerIdAndNativeId(project.getServerId(), 7L))
                    .isPresent();
            when(admission.hold(read)).thenReturn(true);
            assertThat(processor.removeUnlisted(project, Set.of(), read)).isOne();
            assertThat(labels.findByServerIdAndNativeId(project.getServerId(), 7L))
                    .isEmpty();
            assertThat(processor.removeUnlisted(project, Set.of(), read)).isZero();
        });
    }

    @Test
    void missingOrBlankLabelsDoNotCreateRows() {
        assertThat(GitLabLabelDTO.fromGraphQlNode(null)).isNull();
        assertThat(GitLabLabelDTO.fromGraphQlNode(Map.of("id", "gid://gitlab/ProjectLabel/7", "title", " ")))
                .isNull();
        transactions.executeWithoutResult(status -> {
            assertThat(processor.replace(new HashSet<>(), List.of(new SyncLabelData(7L, " ", null)), project))
                    .isFalse();
            assertThat(storedIds()).isEmpty();
        });
    }

    /** GitLab's ids of the labels of this server. */
    private List<Long> storedIds() {
        return jdbc.query(
                "SELECT native_id FROM gitlab.label WHERE server_id = ?",
                (row, number) -> row.getLong(1),
                project.getServerId());
    }
}
