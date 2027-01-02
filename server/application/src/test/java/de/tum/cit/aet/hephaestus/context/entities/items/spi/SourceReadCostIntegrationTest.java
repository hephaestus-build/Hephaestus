package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.access.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.access.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileDescriptor;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.DocumentItemSource;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.ThreadItemSource;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class SourceReadCostIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private List<ItemSourceAccess> sources;

    @Autowired
    private OutlineDocumentPermission permission;

    @Autowired
    private OutlineDocumentRepository documents;

    @Autowired
    private SlackThreadRepository threads;

    @Autowired
    private RepositoryReadAccess repositories;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private SqlReadMeasurement reads;

    private List<ItemSourceAccess> readers() {
        // The shared test context has the stores even when the two optional sources are off.
        var readers = new ArrayList<>(sources);
        readers.add(new DocumentItemSource(documents, mock(), permission));
        readers.add(new ThreadItemSource(threads, mock(), mock(), mock(), mock(), mock()));
        return readers;
    }

    @Test
    void shouldHaveAReadRuleForEachRegisteredKind() {
        var registered =
                readers().stream().flatMap(reader -> reader.kinds().stream()).distinct();
        assertThat(registered)
                .containsExactlyInAnyOrder(
                        ScmItemEvents.REPOSITORY,
                        ScmItemEvents.ISSUE,
                        ScmItemEvents.PULL_REQUEST,
                        ScmItemEvents.PULL_REQUEST_REVIEW,
                        new ItemKind(ItemKind.GITLAB_PROJECT),
                        new ItemKind(ItemKind.GITLAB_WORK_ITEM),
                        new ItemKind(ItemKind.GITLAB_MERGE_REQUEST),
                        FigmaFileDescriptor.FILE,
                        DocumentEvents.DOCUMENT,
                        ThreadEvents.THREAD,
                        new ItemKind(ItemKind.CAPTURED_BOARD));
    }

    private static ItemRef missingItem(long workspaceId, ItemKind kind) {
        if (kind.equals(ThreadEvents.THREAD) || kind.equals(FigmaFileDescriptor.FILE))
            return new ItemRef(workspaceId, 1, kind, 4L);
        if (kind.equals(DocumentEvents.DOCUMENT)) return new ItemRef(workspaceId, 1, kind, 4L);
        return new ItemRef(workspaceId, 1, kind, null);
    }

    @Test
    void shouldStopAtTheFirstLookupWhenTheWorkspaceHasNoSuchSource() {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("empty-" + UUID.randomUUID()));
        long id = Objects.requireNonNull(workspace.getId());
        for (var reader : readers()) {
            for (var kind : reader.kinds()) {
                var item = missingItem(id, kind);
                var read = OrganizationJobs.workspace(id)
                        .call(() ->
                                reads.measure(() -> reader.permits(item, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW)));
                assertThat(read.value()).as(kind.value()).isFalse();
                assertThat(read.cost().statements())
                        .as("%s %s", kind, read.sql())
                        .isOne();
            }
        }
        var monitored =
                OrganizationJobs.workspace(id).call(() -> reads.measure(() -> repositories.confirmedFor(id, 1)));
        assertThat(monitored.value()).isEmpty();
        // Two reads in the tables of each source-control tool.
        assertThat(monitored.cost().statements()).isEqualTo(4);
    }
}
