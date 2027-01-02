package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.workflows.Criteria;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowsInUse;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ToolManifests;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class TrialGateTest extends BaseUnitTest {
    private static final ItemKind KIND = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
    private final JsonMapper json = new JsonMapper();
    private final WorkflowsInUse workflows = mock(WorkflowsInUse.class);
    private final Criteria criteria = mock(Criteria.class);
    private final TrialGate gate = new TrialGate(
            mock(ReviewGate.class),
            new ItemDescriptorRegistry(List.of(new PullRequestItemDescriptor()), ToolManifests.all()),
            workflows,
            criteria);
    private final WorkflowsInUse.Trial selected = new WorkflowsInUse.Trial(15, "wording", true, Set.of(7L));

    @Test
    void refusesAnExperimentOfAnotherWorkflow() {
        when(workflows.trials(1, KIND, 9, 15L)).thenReturn(List.of(selected));
        assertThatThrownBy(() -> gate.select(1, KIND, 9, 15L, "other")).isInstanceOf(ReviewRequestRejected.class);
    }

    @Test
    void asksOnlyTheQuestionsOfTheNamedVersionThatHaveThisPracticeAsTheirBasis() {
        when(workflows.trials(1, KIND, 9, 15L)).thenReturn(List.of(selected));
        var one = new Criteria.Criterion(1, 7, json.readTree("""
                {"question":"Is it clear?","expectation":"Use plain words.","responsible":{"scope":"ITEM","role":"author"}}
                """), json.createArrayNode());
        var other =
                new Criteria.Criterion(2, 8, json.createObjectNode().put("question", "Other?"), json.createArrayNode());
        when(criteria.of(1, 15))
                .thenReturn(Optional.of(new Criteria.Questions(json.createArrayNode(), List.of(other, one))));
        var plan = gate.select(1, KIND, 9, 15L, "wording");
        assertThat(plan.questions().text()).isEqualTo("Is it clear?");
        assertThat(plan.questions().expectation()).isEqualTo("Use plain words.");
        assertThat(plan.questions().about()).isEqualTo(AboutRole.AUTHOR);
        assertThat(plan.needsModel()).isTrue();
    }
}
