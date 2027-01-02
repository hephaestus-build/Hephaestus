package de.tum.cit.aet.hephaestus.evaluation.cases;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.RepositoryItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Source;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ToolManifests;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CaseRepositoryAccessTest extends BaseUnitTest {
    private static final long WORKSPACE = 1;
    private static final long READER = 7;
    private static final long REPOSITORY = 500;
    private static final long REPOSITORY_ITEM = 50;
    private static final long PULL_REQUEST = 51;

    @Test
    void shouldRequireTheFeaturesOfTheSavedItemAndItsLinkedIssues() {
        var root = new ItemRef(WORKSPACE, REPOSITORY_ITEM, new ItemKind("github.repository"), 7L);
        var issue = new ItemRef(WORKSPACE, 52, new ItemKind("github.issue"), 7L);
        var pull = new ItemRef(WORKSPACE, PULL_REQUEST, new ItemKind("github.pull_request"), 7L);
        var repositories = mock(RepositoryReadAccess.class);
        var descriptors = new ItemDescriptorRegistry(
                List.of(new PullRequestItemDescriptor(), new IssueItemDescriptor(), new RepositoryItemDescriptor()),
                ToolManifests.all());
        var cases = new CaseRepositoryAccess(repositories, mock(ProductReferenceQuery.class), descriptors);
        for (var missing : Feature.values()) {
            var available = EnumSet.complementOf(EnumSet.of(missing));
            when(repositories.features(WORKSPACE, READER))
                    .thenReturn(
                            Map.of(new Source(7, REPOSITORY), available, new Source(7, REPOSITORY + 1), Feature.ALL));
            var linked = Set.of(new DiscussionEntries.Entry(DiscussionEntries.Kind.LINKED_ISSUE, 11L));
            assertThat(cases.confirms(pull, READER, Set.of(REPOSITORY), linked)).isFalse();
            var withoutEvidence = switch (missing) {
                case ISSUES -> Set.of(REPOSITORY_ITEM, PULL_REQUEST);
                case FILES -> Set.of(52L);
                case CHANGES -> Set.of(REPOSITORY_ITEM, 52L);
            };
            for (var ref : List.of(root, issue, pull))
                assertThat(cases.confirms(ref, READER, Set.of(REPOSITORY), Set.of()))
                        .isEqualTo(withoutEvidence.contains(ref.itemId()));
        }
    }
}
