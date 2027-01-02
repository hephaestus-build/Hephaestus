package de.tum.cit.aet.hephaestus.ai.models.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.ai.budgets.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.ai.models.DataHandlingFacts;
import de.tum.cit.aet.hephaestus.ai.models.LlmConnection;
import de.tum.cit.aet.hephaestus.ai.models.LlmDataOperator;
import de.tum.cit.aet.hephaestus.ai.models.LlmModel;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelResolver;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelStarts;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringSwitchFixtures;
import de.tum.cit.aet.hephaestus.mentoring.conversations.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.mentoring.conversations.turn.ConversationRefusal;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AiModelBrand;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.LlmConnectionPlatform;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberAiPreferences;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceAiAvailability;
import de.tum.cit.aet.hephaestus.platform.egress.RestoreHold;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.EmergencyStops;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.test.util.ReflectionTestUtils;

class MemberAiRoutingAdapterTest extends BaseUnitTest {
    @Mock
    private WorkspaceModelAssignmentRepository bindings;

    @Mock
    private MemberAiPreferences preferences;

    @Mock
    private LlmModelResolver models;

    @Mock
    private WorkspaceRepository workspaces;

    @Mock
    private Removals removals;

    private MemberAiRoutingAdapter routing;

    private long assignments;

    @BeforeEach
    void setUp() {
        routing = new MemberAiRoutingAdapter(
                bindings, preferences, models, WorkspacePortFixtures.queries(workspaces), removals, () -> true);
        workspaceOfKind(WorkspaceKind.TEAM);
    }

    private void workspaceOfKind(WorkspaceKind kind) {
        var workspace = new Workspace();
        ReflectionTestUtils.setField(workspace, "kind", kind);
        lenient().when(workspaces.findById(1L)).thenReturn(Optional.of(workspace));
    }

    private WorkspaceModelAssignment ready(DataHandlingTier tier) {
        var binding = new WorkspaceModelAssignment();
        // Assignments are equal by id, so each fixture needs its own.
        binding.setId(++assignments);
        binding.setDataHandlingTier(tier);
        binding.setEnabled(true);
        lenient().when(models.isAvailable(binding)).thenReturn(true);
        return binding;
    }

    private WorkspaceModelAssignment ready(ModelPurpose purpose, DataHandlingTier tier) {
        var binding = ready(tier);
        binding.setPurpose(purpose);
        return binding;
    }

    private void chose(AiChoice choice) {
        when(preferences.forDeveloper(20L)).thenReturn(new MemberAiPreferences.Decision(choice));
    }

    /** A ready review binding of {@code tier} that the workspace's models resolve. */
    private WorkspaceModelAssignment reviewBinding(DataHandlingTier tier, long connection) {
        return resolvedBinding(ModelPurpose.PRACTICE_REVIEW, tier, connection);
    }

    private WorkspaceModelAssignment resolvedBinding(ModelPurpose purpose, DataHandlingTier tier, long connection) {
        var binding = ready(purpose, tier);
        var reference = new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, connection, connection + 1, 1L);
        lenient().when(models.connectionRef(binding)).thenReturn(reference);
        lenient().when(models.dataHandlingTier(reference)).thenReturn(Optional.of(tier));
        return binding;
    }

    private void choseNothing() {
        lenient().when(preferences.forDeveloper(20L)).thenReturn(new MemberAiPreferences.Decision(null));
    }

    static Stream<Arguments> boardReviews() {
        return Stream.of(
                Arguments.of(
                        null, List.of(DataHandlingTier.CLOUD, DataHandlingTier.IN_HOUSE), DataHandlingTier.IN_HOUSE),
                Arguments.of(null, List.of(DataHandlingTier.CLOUD), DataHandlingTier.CLOUD),
                Arguments.of(
                        AiChoice.IN_HOUSE_ONLY,
                        List.of(DataHandlingTier.CLOUD, DataHandlingTier.IN_HOUSE),
                        DataHandlingTier.IN_HOUSE),
                Arguments.of(AiChoice.CLOUD, List.of(DataHandlingTier.IN_HOUSE), DataHandlingTier.IN_HOUSE),
                Arguments.of(
                        AiChoice.CLOUD,
                        List.of(DataHandlingTier.CLOUD, DataHandlingTier.IN_HOUSE),
                        DataHandlingTier.IN_HOUSE),
                Arguments.of(null, List.of(DataHandlingTier.UNDECLARED), DataHandlingTier.UNDECLARED),
                Arguments.of(AiChoice.CLOUD, List.of(DataHandlingTier.UNDECLARED), DataHandlingTier.UNDECLARED));
    }

    /** The workspace's own order decides for every person whom one of its models may serve. */
    @ParameterizedTest
    @MethodSource("boardReviews")
    void shouldRunABoardReviewOnTheWorkspaceModel(
            @Nullable AiChoice choice, List<DataHandlingTier> ready, DataHandlingTier expected) {
        lenient().when(preferences.forDeveloper(20L)).thenReturn(new MemberAiPreferences.Decision(choice));
        var rows = new ArrayList<WorkspaceModelAssignment>();
        for (var tier : ready) rows.add(reviewBinding(tier, 10L * (rows.size() + 1)));
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(rows);

        assertThat(routing.bindingForPeople(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .get()
                .extracting(WorkspaceModelAssignment::getDataHandlingTier)
                .isEqualTo(expected);
    }

    /** In-house accepts only a model that is declared In-house: neither a provider's nor an undeclared one. */
    @ParameterizedTest
    @EnumSource(
            value = DataHandlingTier.class,
            names = {"CLOUD", "UNDECLARED"})
    void shouldRunNoBoardReviewOfAPersonWhoChoseInHouseWithoutAnInHouseModel(DataHandlingTier tier) {
        chose(AiChoice.IN_HOUSE_ONLY);
        var ready = reviewBinding(tier, 8L);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(ready));

        assertThat(routing.bindingForPeople(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .isEmpty();
        assertThat(routing.choiceExcludesEveryReadyModel(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .isTrue();
    }

    /** An admin declared the model In-house after they put it into the slot for undeclared models. */
    @Test
    void shouldDecideByTheSlotAsTheAdminAndTheMemberReadItWhenAnInHouseModelIsInTheUndeclaredSlot() {
        chose(AiChoice.IN_HOUSE_ONLY);
        var workspace = new Workspace();
        workspace.getFeatures().setPracticesEnabled(true);
        when(workspaces.findById(1L)).thenReturn(Optional.of(workspace));
        var ready = reviewBinding(DataHandlingTier.UNDECLARED, 8L);
        var declaredLater = new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 8L, 9L, 1L);
        lenient().when(models.dataHandlingTier(declaredLater)).thenReturn(Optional.of(DataHandlingTier.IN_HOUSE));
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(ready));
        when(bindings.findByWorkspaceIdWithModels(1L)).thenReturn(List.of(ready));

        assertThat(routing.bindingForPeople(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .isEmpty();
        assertThat(routing.servedTiers(1L).get(ModelPurpose.PRACTICE_REVIEW))
                .isEqualTo(Map.of(
                        DataHandlingTier.UNDECLARED, List.of(DataHandlingTier.CLOUD, DataHandlingTier.UNDECLARED)));
        assertThat(routing.options(1L))
                .extracting(WorkspaceAiAvailability.Option::practiceReviewsReady)
                .containsExactly(false, true);
    }

    @Test
    void shouldRunNoBoardReviewOfTwoPeopleWhenOneChoseInHouseAndOnlyACloudModelIsReady() {
        lenient().when(preferences.forDeveloper(20L)).thenReturn(new MemberAiPreferences.Decision(null));
        lenient()
                .when(preferences.forDeveloper(21L))
                .thenReturn(new MemberAiPreferences.Decision(AiChoice.IN_HOUSE_ONLY));
        var ready = reviewBinding(DataHandlingTier.CLOUD, 8L);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(ready));

        assertThat(routing.bindingForPeople(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .contains(ready);
        assertThat(routing.bindingForPeople(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L, 21L)))
                .isEmpty();
        assertThat(routing.choiceExcludesEveryReadyModel(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L, 21L)))
                .isTrue();
    }

    @Test
    void shouldRunABoardReviewOfTwoPeopleWithDifferentCeilingsOnTheWorkspaceModel() {
        lenient().when(preferences.forDeveloper(20L)).thenReturn(new MemberAiPreferences.Decision(AiChoice.CLOUD));
        lenient()
                .when(preferences.forDeveloper(21L))
                .thenReturn(new MemberAiPreferences.Decision(AiChoice.IN_HOUSE_ONLY));
        var inHouse = reviewBinding(DataHandlingTier.IN_HOUSE, 8L);
        var cloud = reviewBinding(DataHandlingTier.CLOUD, 10L);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(cloud, inHouse));

        assertThat(routing.bindingForPeople(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L, 21L)))
                .contains(inHouse);
    }

    /**
     * ADR 0160, amendment of 2026-12-23: a person who never chose gets the review of shared work and its private result,
     * and nothing else. A new purpose does not compile here until somebody decides it.
     */
    @ParameterizedTest
    @EnumSource(ModelPurpose.class)
    void shouldServeAPersonWithoutAChoiceOnlyTheReviewOfSharedWork(ModelPurpose purpose) {
        choseNothing();
        var ready = resolvedBinding(purpose, DataHandlingTier.IN_HOUSE, 8L);
        var model = new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 8L, 9L, 1L);
        lenient().when(bindings.findByWorkspaceIdAndPurpose(1L, purpose)).thenReturn(List.of(ready));
        boolean served = switch (purpose) {
            case PRACTICE_REVIEW -> true;
            case CONVERSATION -> false;
        };

        assertThat(routing.bindingForPeople(1L, purpose, List.of(20L)).isPresent())
                .isEqualTo(served);
        assertThat(routing.binding(1L, purpose, 20L)).as("their own scope").isEmpty();
        assertThat(routing.allows(1L, 20L, model)).as("their own scope").isFalse();
    }

    @Test
    void shouldKeepAPersonalWorkspaceReviewFromAPersonWithoutAChoice() {
        workspaceOfKind(WorkspaceKind.PERSONAL);
        choseNothing();
        var ready = reviewBinding(DataHandlingTier.IN_HOUSE, 8L);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(ready));

        assertThat(routing.bindingForPeople(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .isEmpty();
        assertThat(routing.choiceExcludesEveryReadyModel(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .isTrue();
    }

    @Test
    void shouldKeepTheCeilingOfAPersonInTheReviewsOfAPersonalWorkspace() {
        workspaceOfKind(WorkspaceKind.PERSONAL);
        chose(AiChoice.IN_HOUSE_ONLY);
        var ready = reviewBinding(DataHandlingTier.CLOUD, 8L);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(ready));

        assertThat(routing.bindingForPeople(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .isEmpty();

        assertThat(routing.choiceExcludesEveryReadyModel(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .isTrue();
    }

    @ParameterizedTest
    @CsvSource({"IN_HOUSE, true", "CLOUD, true", "UNDECLARED, false"})
    void shouldAskForAChoiceOnlyWhenAChoiceCanEnableConversation(DataHandlingTier tier, boolean canChoose) {
        choseNothing();
        var assignment = resolvedBinding(ModelPurpose.CONVERSATION, tier, 8L);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.CONVERSATION))
                .thenReturn(List.of(assignment));

        assertThat(routing.choiceExcludesEveryReadyModel(1L, ModelPurpose.CONVERSATION, List.of(20L)))
                .isEqualTo(canChoose);
    }

    @Test
    void shouldNotBlameAMissingChoiceForAnUndeclaredPersonalReviewAssignment() {
        workspaceOfKind(WorkspaceKind.PERSONAL);
        choseNothing();
        var assignment = reviewBinding(DataHandlingTier.UNDECLARED, 8L);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(assignment));

        assertThat(routing.choiceExcludesEveryReadyModel(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .isFalse();
    }

    @Test
    void shouldStillNameNoAiWhenABoardReviewHasOnlyAnUndeclaredAssignment() {
        chose(AiChoice.NO_AI);
        var assignment = reviewBinding(DataHandlingTier.UNDECLARED, 8L);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(assignment));

        assertThat(routing.choiceExcludesEveryReadyModel(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .isTrue();
    }

    /**
     * Without an In-house assignment, the two choices give one answer at any time. An In-house assignment that is off is
     * an outage for a person who chose In-house, and their review waits as everybody's does.
     */
    @ParameterizedTest
    @CsvSource({
        "NO_AI, CLOUD, true",
        "IN_HOUSE_ONLY, CLOUD, true",
        "NO_AI, IN_HOUSE, true",
        "IN_HOUSE_ONLY, IN_HOUSE, false",
        "CLOUD, CLOUD, false"
    })
    void shouldNameTheChoiceThatNoAssignmentIsWithinWhenNoModelIsReady(
            AiChoice choice, DataHandlingTier assigned, boolean named) {
        chose(choice);
        var off = reviewBinding(assigned, 8L);
        off.setEnabled(false);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(off));

        assertThat(routing.choiceExcludesEveryReadyModel(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .isEqualTo(named);
    }

    @Test
    void shouldNotNameTheChoiceWhenTheWorkspaceHasNoReadyModel() {
        choseNothing();
        var off = reviewBinding(DataHandlingTier.IN_HOUSE, 8L);
        off.setEnabled(false);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(off));

        assertThat(routing.choiceExcludesEveryReadyModel(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .isFalse();
    }

    @Test
    void shouldNotNameTheChoiceWhenTheMemberChoseInHouseAndAnInHouseModelIsReady() {
        chose(AiChoice.IN_HOUSE_ONLY);
        var inHouse = reviewBinding(DataHandlingTier.IN_HOUSE, 8L);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(inHouse));

        assertThat(routing.bindingForPeople(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .contains(inHouse);
        assertThat(routing.choiceExcludesEveryReadyModel(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .isFalse();
    }

    @Test
    void shouldNeverNameAChoiceForSharedWorkThatNamesNoPerson() {
        var inHouse = reviewBinding(DataHandlingTier.IN_HOUSE, 8L);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(inHouse));

        assertThat(routing.choiceExcludesEveryReadyModel(
                        1L, ModelPurpose.PRACTICE_REVIEW, Collections.singletonList(null)))
                .isFalse();
    }

    @Test
    void shouldNameTheChoiceWhenOnlyTheSecondOfTwoPeopleChoseNoAi() {
        lenient().when(preferences.forDeveloper(20L)).thenReturn(new MemberAiPreferences.Decision(AiChoice.CLOUD));
        lenient().when(preferences.forDeveloper(21L)).thenReturn(new MemberAiPreferences.Decision(AiChoice.NO_AI));
        var ready = reviewBinding(DataHandlingTier.CLOUD, 8L);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(ready));

        assertThat(routing.bindingForPeople(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .isPresent();
        assertThat(routing.choiceExcludesEveryReadyModel(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L, 21L)))
                .isTrue();
    }

    @Test
    void shouldNameTheChoiceWhenAPersonChoseNoAiAndTheOtherSlotNamesNobody() {
        chose(AiChoice.NO_AI);
        var ready = reviewBinding(DataHandlingTier.IN_HOUSE, 8L);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(ready));

        assertThat(routing.choiceExcludesEveryReadyModel(1L, ModelPurpose.PRACTICE_REVIEW, Arrays.asList(20L, null)))
                .isTrue();
    }

    @Test
    void shouldNotNameTheChoiceOfAMemberUnderErasure() {
        when(removals.removedAccounts(Set.of(20L, 21L))).thenReturn(Set.of(20L));

        assertThat(routing.choiceExcludesEveryReadyModel(
                        1L, ModelPurpose.PRACTICE_REVIEW, Arrays.asList(21L, null, 20L)))
                .isFalse();
        verifyNoInteractions(bindings);
    }

    @Test
    void shouldNeverResolveAModelWhenMemberChoosesNoAi() {
        chose(AiChoice.NO_AI);
        assertThat(routing.binding(1L, ModelPurpose.PRACTICE_REVIEW, 20L)).isEmpty();
        assertThat(routing.binding(1L, ModelPurpose.CONVERSATION, 20L)).isEmpty();
        assertThat(routing.allows(1L, 20L, LlmModelResolver.ConnectionRef.NONE)).isFalse();
        verifyNoInteractions(bindings, models);
    }

    @Test
    void shouldPickTheLoosestBindingWithinTheChosenCeiling() {
        chose(AiChoice.CLOUD);
        var inHouse = ready(DataHandlingTier.IN_HOUSE);
        var cloud = ready(DataHandlingTier.CLOUD);
        var undeclared = ready(DataHandlingTier.UNDECLARED);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.CONVERSATION))
                .thenReturn(List.of(undeclared, inHouse, cloud));
        assertThat(routing.binding(1L, ModelPurpose.CONVERSATION, 20L)).contains(cloud);
    }

    @Test
    void shouldServeAnInHouseOnlyConversationFromTheInHouseModelOnly() {
        chose(AiChoice.IN_HOUSE_ONLY);
        var inHouse = ready(DataHandlingTier.IN_HOUSE);
        var cloud = ready(DataHandlingTier.CLOUD);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.CONVERSATION))
                .thenReturn(List.of(cloud, inHouse));
        assertThat(routing.binding(1L, ModelPurpose.CONVERSATION, 20L)).contains(inHouse);
    }

    @Test
    void shouldServeNoConversationToAPersonWithoutAChoice() {
        choseNothing();
        assertThat(routing.binding(1L, ModelPurpose.CONVERSATION, 20L)).isEmpty();
        verifyNoInteractions(bindings, models);
    }

    @Test
    void shouldServeACloudMemberFromTheInHouseBindingWhenTheCloudTierIsUnbound() {
        chose(AiChoice.CLOUD);
        var inHouse = ready(DataHandlingTier.IN_HOUSE);
        var undeclared = ready(DataHandlingTier.UNDECLARED);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.CONVERSATION))
                .thenReturn(List.of(undeclared, inHouse));
        assertThat(routing.binding(1L, ModelPurpose.CONVERSATION, 20L)).contains(inHouse);
    }

    @Test
    void shouldNotFallBackToALooserOrUndeclaredBinding() {
        chose(AiChoice.IN_HOUSE_ONLY);
        var cloud = ready(DataHandlingTier.CLOUD);
        var undeclared = ready(DataHandlingTier.UNDECLARED);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.CONVERSATION))
                .thenReturn(List.of(cloud, undeclared));
        assertThat(routing.binding(1L, ModelPurpose.CONVERSATION, 20L)).isEmpty();
    }

    @Test
    void shouldSkipABindingThatIsOff() {
        chose(AiChoice.CLOUD);
        var off = ready(DataHandlingTier.CLOUD);
        off.setEnabled(false);
        var inHouse = ready(DataHandlingTier.IN_HOUSE);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.CONVERSATION))
                .thenReturn(List.of(off, inHouse));
        assertThat(routing.binding(1L, ModelPurpose.CONVERSATION, 20L)).contains(inHouse);
    }

    @Test
    void shouldRouteABoardReviewToTheNextReadyAssignmentWhenTheFirstIsOff() {
        chose(AiChoice.CLOUD);
        var cloud = ready(ModelPurpose.PRACTICE_REVIEW, DataHandlingTier.CLOUD);
        var inHouse = ready(ModelPurpose.PRACTICE_REVIEW, DataHandlingTier.IN_HOUSE);
        var cloudRef = new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 8L, 9L, 1L);
        var inHouseRef = new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 10L, 11L, 1L);
        when(models.connectionRef(cloud)).thenReturn(cloudRef);
        when(models.connectionRef(inHouse)).thenReturn(inHouseRef);
        when(models.dataHandlingTier(cloudRef)).thenReturn(Optional.of(DataHandlingTier.CLOUD));
        when(models.dataHandlingTier(inHouseRef)).thenReturn(Optional.of(DataHandlingTier.IN_HOUSE));
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(cloud, inHouse));

        assertThat(routing.bindingForPeople(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .contains(inHouse);

        inHouse.setEnabled(false);

        assertThat(routing.bindingForPeople(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .contains(cloud);
    }

    private void useUndeclaredSharedWorkModel() {
        var review = reviewBinding(DataHandlingTier.UNDECLARED, 8L);
        var conversation = resolvedBinding(ModelPurpose.CONVERSATION, DataHandlingTier.UNDECLARED, 8L);
        lenient()
                .when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(review));
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.CONVERSATION))
                .thenReturn(List.of(conversation));
    }

    @Test
    void shouldRecognizeTheSameUndeclaredModelForSharedWorkMentorWork() {
        useUndeclaredSharedWorkModel();
        var review = routing.binding(1L, ModelPurpose.PRACTICE_REVIEW, null).orElseThrow();

        assertThat(routing.isSharedWorkModel(1L, review)).isTrue();
        assertThat(routing.isSharedWorkModel(1L, LlmModelResolver.ConnectionRef.NONE))
                .isFalse();
    }

    @Test
    void shouldReportAskUnavailableWhenOnlyTheUndeclaredSharedWorkModelIsReady() {
        useUndeclaredSharedWorkModel();
        choseNothing();
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("runtime", mock(RuntimeClient.class));
        var admission = new ConversationAdmission(
                beans.getBeanProvider(RuntimeClient.class),
                new RunModelRoutesAdapter(routing, models),
                preferences,
                removals,
                mock(RunModelStarts.class),
                mock(RunModelBudgets.class),
                new SimpleMeterRegistry(),
                EmergencyStops.off(),
                MentoringSwitchFixtures.allOn(),
                mock(RestoreHold.class));

        assertThat(admission.refusal(1L, 20L)).contains(ConversationRefusal.UNAVAILABLE);
    }

    /** Conversation readiness reads this route: its tier is within Cloud exactly when an assignment can answer someone. */
    @ParameterizedTest
    @CsvSource({
        "true, true, true, IN_HOUSE",
        "false, true, true, CLOUD",
        "false, false, true, UNDECLARED",
        "false, false, false,",
    })
    void shouldRouteTheConversationOfNobodyToTheStrictestReadyTier(
            boolean inHouse, boolean cloud, boolean undeclared, @Nullable DataHandlingTier expected) {
        var off = resolvedBinding(ModelPurpose.CONVERSATION, DataHandlingTier.IN_HOUSE, 10);
        off.setEnabled(inHouse);
        var unavailable = resolvedBinding(ModelPurpose.CONVERSATION, DataHandlingTier.CLOUD, 20);
        lenient().when(models.isAvailable(unavailable)).thenReturn(cloud);
        var loose = resolvedBinding(ModelPurpose.CONVERSATION, DataHandlingTier.UNDECLARED, 30);
        loose.setEnabled(undeclared);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.CONVERSATION))
                .thenReturn(List.of(loose, unavailable, off));

        assertThat(routing.binding(1L, ModelPurpose.CONVERSATION, null)
                        .map(WorkspaceModelAssignment::getDataHandlingTier))
                .isEqualTo(Optional.ofNullable(expected));
    }

    @Test
    void shouldUseAnEnabledAssignmentForTheSharedWorkModel() {
        var inHouse = ready(ModelPurpose.CONVERSATION, DataHandlingTier.IN_HOUSE);
        var cloud = ready(ModelPurpose.CONVERSATION, DataHandlingTier.CLOUD);
        var inHouseRef = new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 8L, 9L, 1L);
        var cloudRef = new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 10L, 11L, 1L);
        when(models.connectionRef(inHouse)).thenReturn(inHouseRef);
        when(models.connectionRef(cloud)).thenReturn(cloudRef);
        when(models.dataHandlingTier(inHouseRef)).thenReturn(Optional.of(DataHandlingTier.IN_HOUSE));
        when(models.dataHandlingTier(cloudRef)).thenReturn(Optional.of(DataHandlingTier.CLOUD));
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.CONVERSATION))
                .thenReturn(List.of(cloud, inHouse));

        assertThat(routing.isSharedWorkModel(1L, inHouseRef)).isTrue();

        inHouse.setEnabled(false);

        assertThat(routing.isSharedWorkModel(1L, inHouseRef)).isFalse();
        assertThat(routing.isSharedWorkModel(1L, cloudRef)).isTrue();
    }

    @Test
    void shouldSkipABindingWhoseModelIsNotAvailable() {
        chose(AiChoice.CLOUD);
        var unavailable = ready(DataHandlingTier.CLOUD);
        when(models.isAvailable(unavailable)).thenReturn(false);
        var inHouse = ready(DataHandlingTier.IN_HOUSE);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.CONVERSATION))
                .thenReturn(List.of(unavailable, inHouse));
        assertThat(routing.binding(1L, ModelPurpose.CONVERSATION, 20L)).contains(inHouse);
    }

    @Test
    void shouldAllowAModelWithinTheCeilingAndRejectOneThatLoosenedAfterTheChoice() {
        var model = new LlmModelResolver.ConnectionRef(UsageFundingSource.WORKSPACE, 8L, 9L, 1L);
        chose(AiChoice.IN_HOUSE_ONLY);
        when(models.dataHandlingTier(model))
                .thenReturn(Optional.of(DataHandlingTier.IN_HOUSE))
                .thenReturn(Optional.of(DataHandlingTier.CLOUD))
                .thenReturn(Optional.empty());
        assertThat(routing.allows(1L, 20L, model)).isTrue();
        assertThat(routing.allows(1L, 20L, model)).isFalse();
        assertThat(routing.allows(1L, 20L, model)).isFalse();
    }

    static Stream<Arguments> reviewCalls() {
        var team = WorkspaceKind.TEAM;
        var personal = WorkspaceKind.PERSONAL;
        return Stream.of(
                Arguments.of(team, null, false, DataHandlingTier.CLOUD, 1L, true),
                Arguments.of(team, null, false, DataHandlingTier.UNDECLARED, 1L, true),
                Arguments.of(team, AiChoice.CLOUD, false, DataHandlingTier.UNDECLARED, 1L, true),
                Arguments.of(team, AiChoice.IN_HOUSE_ONLY, false, DataHandlingTier.IN_HOUSE, 1L, true),
                Arguments.of(team, AiChoice.IN_HOUSE_ONLY, false, DataHandlingTier.CLOUD, 1L, false),
                Arguments.of(team, AiChoice.IN_HOUSE_ONLY, false, DataHandlingTier.UNDECLARED, 1L, false),
                Arguments.of(team, AiChoice.NO_AI, false, DataHandlingTier.IN_HOUSE, 1L, false),
                Arguments.of(team, null, true, DataHandlingTier.IN_HOUSE, 1L, false),
                Arguments.of(team, AiChoice.CLOUD, false, null, 1L, false),
                Arguments.of(team, null, false, DataHandlingTier.CLOUD, 2L, false),
                Arguments.of(personal, null, false, DataHandlingTier.IN_HOUSE, 1L, false),
                Arguments.of(personal, AiChoice.IN_HOUSE_ONLY, false, DataHandlingTier.CLOUD, 1L, false),
                Arguments.of(personal, AiChoice.CLOUD, false, DataHandlingTier.CLOUD, 1L, true));
    }

    /** What the claim and the model proxy ask about a review's frozen model. */
    @ParameterizedTest
    @MethodSource("reviewCalls")
    void shouldRecheckAReviewModelByTheRuleThatRoutedIt(
            WorkspaceKind kind,
            @Nullable AiChoice choice,
            boolean suppressed,
            @Nullable DataHandlingTier tier,
            long modelWorkspace,
            boolean allowed) {
        workspaceOfKind(kind);
        var model = new LlmModelResolver.ConnectionRef(UsageFundingSource.WORKSPACE, 8L, 9L, modelWorkspace);
        lenient().when(removals.removedAccounts(Set.of(20L))).thenReturn(suppressed ? Set.of(20L) : Set.of());
        lenient().when(preferences.forDeveloper(20L)).thenReturn(new MemberAiPreferences.Decision(choice));
        lenient().when(models.dataHandlingTier(model)).thenReturn(Optional.ofNullable(tier));

        assertThat(routing.allowsInReview(1L, 20L, model)).isEqualTo(allowed);
    }

    @Test
    void shouldAllowNoModelForTheOwnScopeOfAPersonWithoutAChoice() {
        choseNothing();
        var model = new LlmModelResolver.ConnectionRef(UsageFundingSource.WORKSPACE, 8L, 9L, 1L);

        assertThat(routing.allows(1L, 20L, model)).isFalse();
    }

    @Test
    void shouldOfferTheTwoAiChoicesWithReadinessHonouringTheCeilingAndReviewSwitch() {
        var workspace = new Workspace();
        workspace.getFeatures().setPracticesEnabled(false);
        when(workspaces.findById(1L)).thenReturn(Optional.of(workspace));
        var cloud = ready(DataHandlingTier.CLOUD);
        var undeclared = ready(DataHandlingTier.UNDECLARED);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.CONVERSATION))
                .thenReturn(List.of(cloud, undeclared));
        assertThat(routing.options(1L))
                .containsExactly(
                        new WorkspaceAiAvailability.Option(AiChoice.IN_HOUSE_ONLY, false, false, List.of()),
                        new WorkspaceAiAvailability.Option(AiChoice.CLOUD, false, true, List.of()));
        // One query per purpose, shared by both choices; reviews that are off load nothing.
        verify(bindings, times(1)).findByWorkspaceIdAndPurpose(1L, ModelPurpose.CONVERSATION);
        verify(bindings, never()).findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW);
    }

    @Test
    void shouldNotSuggestModelsExistWhenNothingIsSetUp() {
        var workspace = new Workspace();
        workspace.getFeatures().setPracticesEnabled(false);
        when(workspaces.findById(1L)).thenReturn(Optional.of(workspace));
        assertThat(routing.options(1L)).allSatisfy(option -> {
            assertThat(option.practiceReviewsReady()).isFalse();
            assertThat(option.conversationReady()).isFalse();
        });
    }

    @Test
    void shouldUseDeclaredBrandWithoutInferringHost() {
        var workspace = new Workspace();
        workspace.getFeatures().setPracticesEnabled(true);
        when(workspaces.findById(1L)).thenReturn(Optional.of(workspace));
        var inHouse = ready(DataHandlingTier.IN_HOUSE);
        var inHouseModel =
                model("Llama 3.3", "meta-llama/Llama-3.3-70B", "https://org-operated-vm.example/v1", AiModelBrand.META);
        inHouseModel.setDataHandling(DataHandlingFacts.of(LlmDataOperator.OWN_ORGANISATION, null));
        inHouseModel.getConnection().setConnectionPlatform(LlmConnectionPlatform.AZURE);
        inHouse.setInstanceModel(inHouseModel);
        var cloud = ready(DataHandlingTier.CLOUD);
        var azureModel = model("GPT-6 Luna", "gpt-6-luna", "https://acme.openai.azure.com/openai", AiModelBrand.OPENAI);
        azureModel.getConnection().setConnectionPlatform(LlmConnectionPlatform.AZURE);
        azureModel.setDataHandling(DataHandlingFacts.of(LlmDataOperator.PROVIDER, null));
        cloud.setInstanceModel(azureModel);
        var review = reviewBinding(DataHandlingTier.CLOUD, 8L);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(review));
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.CONVERSATION))
                .thenReturn(List.of(inHouse, cloud));
        // The workspace has only a cloud review model, so its reviews are not ready for In-house.
        assertThat(routing.options(1L))
                .containsExactly(
                        new WorkspaceAiAvailability.Option(
                                AiChoice.IN_HOUSE_ONLY,
                                false,
                                true,
                                List.of(new WorkspaceAiAvailability.Model(
                                        "Llama 3.3",
                                        AiModelBrand.META,
                                        LlmConnectionPlatform.AZURE,
                                        DataHandlingTier.IN_HOUSE))),
                        new WorkspaceAiAvailability.Option(
                                AiChoice.CLOUD,
                                true,
                                true,
                                List.of(new WorkspaceAiAvailability.Model(
                                        "GPT-6 Luna",
                                        AiModelBrand.OPENAI,
                                        LlmConnectionPlatform.AZURE,
                                        DataHandlingTier.CLOUD))));
    }

    @Test
    void shouldOfferReviewsForBothChoicesWhenAnInHouseReviewModelIsReady() {
        var workspace = new Workspace();
        workspace.getFeatures().setPracticesEnabled(true);
        when(workspaces.findById(1L)).thenReturn(Optional.of(workspace));
        var cloud = reviewBinding(DataHandlingTier.CLOUD, 8L);
        var inHouse = reviewBinding(DataHandlingTier.IN_HOUSE, 10L);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(cloud, inHouse));

        assertThat(routing.options(1L))
                .extracting(WorkspaceAiAvailability.Option::practiceReviewsReady)
                .containsExactly(true, true);
    }

    @Test
    void shouldLeaveBrandUnknownWhenAdminDidNotDeclareIt() {
        var workspace = new Workspace();
        when(workspaces.findById(1L)).thenReturn(Optional.of(workspace));
        var cloud = ready(DataHandlingTier.CLOUD);
        var cloudModel = model("Custom model", "gpt-5", "https://api.openai.com/v1", null);
        cloudModel.setDataHandling(DataHandlingFacts.of(LlmDataOperator.PROVIDER, null));
        cloud.setInstanceModel(cloudModel);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.CONVERSATION))
                .thenReturn(List.of(cloud));
        assertThat(routing.options(1L).get(1).models())
                .containsExactly(new WorkspaceAiAvailability.Model("Custom model", null, null, DataHandlingTier.CLOUD));
    }

    private static LlmModel model(String name, String upstreamId, String baseUrl, @Nullable AiModelBrand brand) {
        var connection = new LlmConnection();
        connection.setBaseUrl(baseUrl);
        var model = new LlmModel();
        model.setDisplayName(name);
        model.setBrand(brand);
        model.setUpstreamModelId(upstreamId);
        model.setConnection(connection);
        return model;
    }

    static Stream<Arguments> servedReviewSlots() {
        return Stream.of(
                Arguments.of(WorkspaceKind.TEAM, Map.of(DataHandlingTier.IN_HOUSE, List.of(DataHandlingTier.values()))),
                Arguments.of(
                        WorkspaceKind.PERSONAL,
                        Map.of(DataHandlingTier.IN_HOUSE, List.of(DataHandlingTier.IN_HOUSE, DataHandlingTier.CLOUD))));
    }

    /** A provider's or an undeclared review model serves the members who chose Cloud or nothing, not In-house. */
    @ParameterizedTest
    @EnumSource(
            value = DataHandlingTier.class,
            names = {"CLOUD", "UNDECLARED"})
    void shouldNotNameInHouseMembersForABoardReviewModelThatIsNotInHouse(DataHandlingTier tier) {
        var review = reviewBinding(tier, 8L);
        when(bindings.findByWorkspaceIdWithModels(1L)).thenReturn(List.of(review));
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(review));

        assertThat(routing.servedTiers(1L))
                .containsExactly(Map.entry(
                        ModelPurpose.PRACTICE_REVIEW,
                        Map.of(tier, List.of(DataHandlingTier.CLOUD, DataHandlingTier.UNDECLARED))));
    }

    /** A workspace's In-house review model serves every member; the own scope serves each choice within its ceiling. */
    @ParameterizedTest
    @MethodSource("servedReviewSlots")
    void shouldNameTheMembersEachBindingServes(
            WorkspaceKind kind, Map<DataHandlingTier, List<DataHandlingTier>> reviews) {
        workspaceOfKind(kind);
        var review = reviewBinding(DataHandlingTier.IN_HOUSE, 8L);
        var undeclaredReview = reviewBinding(DataHandlingTier.UNDECLARED, 10L);
        var cloudConversation = ready(ModelPurpose.CONVERSATION, DataHandlingTier.CLOUD);
        when(bindings.findByWorkspaceIdWithModels(1L)).thenReturn(List.of(review, undeclaredReview, cloudConversation));
        lenient()
                .when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(undeclaredReview, review));

        assertThat(routing.servedTiers(1L))
                .containsOnlyKeys(ModelPurpose.PRACTICE_REVIEW, ModelPurpose.CONVERSATION)
                .containsEntry(ModelPurpose.PRACTICE_REVIEW, reviews)
                .containsEntry(
                        ModelPurpose.CONVERSATION, Map.of(DataHandlingTier.CLOUD, List.of(DataHandlingTier.CLOUD)));
    }

    @Test
    void shouldNotRouteAnErasedIdentityToReviewsOrHephaestus() {
        when(removals.removedAccounts(Set.of(20L))).thenReturn(Set.of(20L));
        assertThat(routing.binding(1L, ModelPurpose.PRACTICE_REVIEW, 20L)).isEmpty();
        assertThat(routing.binding(1L, ModelPurpose.CONVERSATION, 20L)).isEmpty();
        assertThat(routing.allows(1L, 20L, LlmModelResolver.ConnectionRef.NONE)).isFalse();
        verifyNoInteractions(preferences, bindings, models);
    }
}
