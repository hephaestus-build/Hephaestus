package de.tum.cit.aet.hephaestus.work.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.item.ThreadItemSource;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.integrations.outline.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.item.DocumentItemSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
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
        readers.add(new DocumentItemSource(documents, mock(), mock(), mock(), mock(), permission));
        readers.add(new ThreadItemSource(threads, mock(), mock(), mock(), mock(), mock(), mock()));
        return readers;
    }

    @Test
    void shouldHaveAReadRuleForEachRegisteredKind() {
        var registered =
                readers().stream().flatMap(reader -> reader.kinds().stream()).distinct();
        assertThat(registered)
                .containsExactlyInAnyOrder(
                        ScmItemEvents.REPOSITORY,
                        ScmItemEvents.FILE,
                        ScmItemEvents.ISSUE,
                        ScmItemEvents.PULL_REQUEST,
                        ScmItemEvents.PULL_REQUEST_REVIEW,
                        DocumentEvents.DOCUMENT,
                        ThreadEvents.THREAD,
                        new ItemKind(ItemKind.CAPTURED_BOARD));
    }

    private static ItemRef missingItem(long workspaceId, ItemKind kind) {
        if (kind.equals(ThreadEvents.THREAD))
            return new ItemRef(workspaceId, 1, kind, 3L, null, null, 4L, IntegrationKind.SLACK.name());
        if (kind.equals(DocumentEvents.DOCUMENT))
            return new ItemRef(workspaceId, 1, kind, 3L, null, null, 4L, IntegrationKind.OUTLINE.name());
        return kind.equals(ScmItemEvents.FILE)
                ? new ItemRef(workspaceId, 1, kind, null, 2L, "a.txt")
                : new ItemRef(workspaceId, 1, kind, 3L, null, null);
    }

    @Test
    void shouldStopAtTheFirstLookupWhenTheWorkspaceHasNoSuchSource() {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("empty-" + UUID.randomUUID()));
        long id = Objects.requireNonNull(workspace.getId());
        for (var reader : readers()) {
            for (var kind : reader.kinds()) {
                var item = missingItem(id, kind);
                var read = reads.measure(() -> reader.permits(item, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW));
                assertThat(read.value()).as(kind.value()).isFalse();
                assertThat(read.cost().statements())
                        .as("%s %s", kind, read.sql())
                        .isOne();
            }
        }
        var monitored = reads.measure(() -> repositories.confirmedFor(id, 1));
        assertThat(monitored.value()).isEmpty();
        assertThat(monitored.cost().statements()).isEqualTo(2);
    }
}
