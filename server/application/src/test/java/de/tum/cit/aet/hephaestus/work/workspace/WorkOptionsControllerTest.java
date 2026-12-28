package de.tum.cit.aet.hephaestus.work.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.FileItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestReviewItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.RepositoryItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.manifest.GitLabManifest;
import de.tum.cit.aet.hephaestus.work.slack.manifest.SlackManifest;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.workspace.WorkOptionsDTO.WorkEventDTO;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class WorkOptionsControllerTest extends BaseUnitTest {
    @Test
    void shouldKeepScheduledEventsAndOnlyTheCopiesAndEventsOfThisProvider() {
        var controller = new WorkOptionsController(
                mock(WorkspaceWorkSources.class),
                new IntegrationManifestRegistry(List.of(new GitLabManifest(), new SlackManifest())),
                new ItemDescriptorRegistry(List.of(
                        new ThreadItemDescriptor(),
                        new PullRequestItemDescriptor(),
                        new PullRequestReviewItemDescriptor(),
                        new RepositoryItemDescriptor(),
                        new FileItemDescriptor(),
                        new IssueItemDescriptor())));
        var rows = controller
                .options(Set.of(IntegrationKind.SLACK, IntegrationKind.GITLAB))
                .kinds();
        var merge = rows.stream()
                .filter(row -> row.kind().equals("scm.pull_request"))
                .findFirst()
                .orElseThrow();
        assertThat(merge.name().many()).isEqualTo("merge requests");
        assertThat(merge.onWork()).containsExactly(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE);
        assertThat(merge.events())
                .extracting(WorkEventDTO::key)
                .contains(ScmItemEvents.PULL_REQUEST_OPENED.value())
                .doesNotContain(ScmItemEvents.PULL_REQUEST_CHECKS_COMPLETED.value());
        var thread = rows.stream()
                .filter(row -> row.kind().equals("chat.thread"))
                .findFirst()
                .orElseThrow();
        assertThat(thread.part().many()).isEqualTo("messages");
        assertThat(thread.events()).extracting(WorkEventDTO::key).containsExactly("chat.thread.settled");
        assertThat(thread.onWork()).isEmpty();
    }
}
