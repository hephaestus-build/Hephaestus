package de.tum.cit.aet.hephaestus.context.entities.items;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationRequirement;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.ReviewDescriptors;
import de.tum.cit.aet.hephaestus.testconfig.ToolManifests;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ReviewPartTest {
    @Test
    void refusesUnknownAndConflictingPolicies() {
        var descriptors = ReviewDescriptors.all();
        var diff = new SourceKind("scm.pull-request.diff");
        for (String relation : List.of("closes", "mentions")) {
            assertThat(descriptors.permitsFollow("github.pull_request", "", relation))
                    .as("the tool states these relations about the item")
                    .isTrue();
            assertThat(descriptors.permitsFollow("github.pull_request", "comment", relation))
                    .isFalse();
        }
        assertThat(descriptors.openedSources("github.pull_request", "changed_file"))
                .contains(diff);
        assertThat(descriptors.openedSources("github.pull_request", "commit"))
                .contains(new SourceKind("scm.pull-request.core"));
        assertThat(descriptors.openedSources("github.pull_request", "mentions")).isEmpty();
        assertThat(descriptors.openedSources("github.pull_request", "comment"))
                .containsExactly(
                        new SourceKind("scm.general-review-comments"), new SourceKind("scm.pull-request.comments"));
        assertThat(descriptors.openedSources("github.pull_request", "thread"))
                .as("a thread is opened under the policy of its comments")
                .isEqualTo(descriptors.openedSources("github.pull_request", "comment"));
        assertThat(descriptors.openedSources("github.pull_request", "review"))
                .as("a submitted review is a part of its pull request")
                .containsExactly(new SourceKind("scm.review-threads"));
        assertThat(descriptors.openedSources("outline.document", "text"))
                .containsExactly(new SourceKind("docs.document.core"));
        assertThat(descriptors.openedSources("outline.document", "comment"))
                .containsExactly(new SourceKind("docs.document.comments"));
        assertThat(descriptors.openedSources("outline.document", ReviewPart.VERSIONS))
                .as("the saved revisions are the versions of the document, not a part")
                .containsExactly(new SourceKind("docs.document.revisions"));
        assertThat(descriptors.openedSources("github.issue", "changed_file")).isEmpty();
        assertThat(descriptors.openedSources("github.pull_request", "closes")).isEmpty();
        assertThat(descriptors.requireSource(diff).citation().side()).isEqualTo(CitationRequirement.REQUIRED);
        assertThat(descriptors
                        .requireSource(new SourceKind("scm.repository.tree"))
                        .citation()
                        .commit())
                .isEqualTo(CitationRequirement.OPTIONAL);
        assertThatThrownBy(() -> descriptors.requireSource(new SourceKind("scm.unknown")))
                .isInstanceOf(IllegalArgumentException.class);
        var conflict = mock(ItemDescriptor.class);
        when(conflict.kind()).thenReturn(new ItemKind("test.change"));
        when(conflict.reviewParts()).thenReturn(List.of(new ReviewPart(diff, "changed_file", "Code changes", false)));
        assertThatThrownBy(() -> new ItemDescriptorRegistry(
                        List.of(new PullRequestItemDescriptor(), conflict), ToolManifests.all()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void anOpenOfTheItemCountsForTheSourceOfItsFields() {
        var descriptors = ReviewDescriptors.all();
        assertThat(descriptors.openedSources("github.pull_request", ""))
                .containsExactly(new SourceKind("scm.pull-request.core"));
        assertThat(descriptors.all())
                .filteredOn(ItemDescriptor::reviewable)
                .isNotEmpty()
                .allSatisfy(
                        item -> assertThat(descriptors.openedSources(item.kind().value(), ""))
                                .isNotEmpty()
                                .allMatch(source -> descriptors.isSourceUsePermitted(
                                        source, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW)));
        assertThat(descriptors.openedSources("github.nothing", "")).isEmpty();
    }

    @Test
    void boardContentsStayOutOfConversationAndOperatorViews() {
        assertThat(ReviewDescriptors.all()
                        .requireSource(new SourceKind("design.work.elements"))
                        .uses())
                .containsExactlyInAnyOrder(
                        SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
    }
}
