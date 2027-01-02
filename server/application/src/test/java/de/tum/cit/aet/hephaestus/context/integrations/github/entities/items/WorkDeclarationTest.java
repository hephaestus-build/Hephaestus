package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestReviewItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.WorkDeclarations;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinitionValidator;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class WorkDeclarationTest extends BaseUnitTest {
    @Test
    void authoringAndDeliveryRequireTheSameConnectedKindPartAndDestination() {
        var subjects = mock(GitHubSubjects.class);
        var read = new GitHubRead(
                mock(), mock(), mock(), subjects, mock(), mock(), mock(), mock(), mock(), mock(), mock());
        var connect = mock(Integration.Connect.class);
        when(connect.provider()).thenReturn("github");
        var integration = new Integration<Void, Void, GitHubObservations.Change, GitHubScope>(
                connect, read, mock(), mock(), new GitHubObservations(), new GitHubActions(subjects).actions());
        var connections = mock(ItemReaders.class);
        var items = mock(WorkItems.class);
        var descriptors = new ItemDescriptorRegistry(List.of(
                new PullRequestItemDescriptor(), new PullRequestReviewItemDescriptor(), new IssueItemDescriptor()));
        ObjectProvider<Integration<?, ?, ?, ?>> integrations = mock();
        when(integrations.stream()).thenAnswer(_ -> Stream.of(integration));
        var declarations = new WorkDeclarations(
                integrations,
                new IntegrationManifestRegistry(List.of(new GitHubManifest())),
                descriptors,
                connections,
                items);
        var pull = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
        var review = new ItemKind(ItemKind.GITHUB_PULL_REQUEST_REVIEW);
        var ids = Set.of(11L, 12L, 13L, 14L, 15L);
        when(items.items(1, ids))
                .thenReturn(List.of(
                        new WorkItems.Stored(11, pull.value(), null, 2L, null, null),
                        new WorkItems.Stored(12, ItemKind.GITHUB_ISSUE, null, 2L, null, null),
                        new WorkItems.Stored(13, ItemKind.GITLAB_MERGE_REQUEST, null, 2L, null, null),
                        new WorkItems.Stored(14, pull.value(), null, 3L, null, null),
                        new WorkItems.Stored(15, review.value(), null, 2L, null, null)));
        when(connections.active(1)).thenReturn(Map.of(2L, "github", 3L, "gitlab"));
        var validator = new PracticeDefinitionValidator(declarations, descriptors);
        var practice = DefinitionTestFixtures.definition();
        var changeKind = PracticeKind.of(pull);
        validator.validate(1L, changeKind, practice);
        var issue = new ItemKind(ItemKind.GITHUB_ISSUE);
        var issuePractice = DefinitionTestFixtures.definition(issue, "Read the issue", "Describe the issue.", null);
        validator.validate(1L, PracticeKind.of(issue), DefinitionTestFixtures.withCommentAtPlace(issuePractice, true));
        assertThat(declarations.commentsOn(pull)).isTrue();
        assertThat(declarations.commentsOn(new ItemKind(ItemKind.DOCUMENT))).isFalse();
        assertThatThrownBy(() -> validator.validate(1L, changeKind, issuePractice))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("parts");
        var offered = declarations.connected(1);
        assertThat(offered)
                .extracting(WorkDeclarations.Declaration::kind)
                .containsExactlyInAnyOrder(pull, issue, review);
        var delivery = declarations.selected(1, ids);
        assertThat(delivery).containsOnlyKeys(11L, 12L, 15L);
        for (var declaration : offered) {
            var change = declaration.kind().equals(pull);
            assertThat(declaration.sources())
                    .contains(new SourceKind(
                            declaration.kind().equals(issue) ? "scm.issue.core" : "scm.pull-request.core"));
            assertThat(declaration.sources()).doesNotContain(new SourceKind("docs.document.core"));
            assertThat(declaration)
                    .isEqualTo(delivery.get(change ? 11L : declaration.kind().equals(issue) ? 12L : 15L));
            assertThat(declaration.permits(Set.of(PartType.CHANGED_FILE.wire()), CopyCapability.SUMMARY))
                    .isEqualTo(change || declaration.kind().equals(review));
            assertThat(declaration.permits(Set.of(PartType.COMMIT.wire()), CopyCapability.SUMMARY))
                    .isEqualTo(change);
            assertThat(declaration.permits(Set.of(PartType.CHANGED_FILE.wire(), "unknown"), CopyCapability.SUMMARY))
                    .isFalse();
            assertThat(declaration.permits(Set.of(PartType.CHANGED_FILE.wire()), CopyCapability.CONVERSATION))
                    .isFalse();
            assertThat(declaration.permits(Set.of(), CopyCapability.SUMMARY)).isFalse();
        }
        when(connections.active(1)).thenReturn(Map.of(7L, "github"));
        assertThat(declarations.selected(1, ids)).isEmpty();
        when(connections.active(1)).thenReturn(Map.of());
        assertThat(declarations.connected(1)).isEmpty();
        assertThatThrownBy(() -> validator.validate(1L, changeKind, practice))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("connected");
        assertThat(declarations.selected(1, ids)).isEmpty();
        assertThat(declarations.connected(2)).isEmpty();
    }
}
