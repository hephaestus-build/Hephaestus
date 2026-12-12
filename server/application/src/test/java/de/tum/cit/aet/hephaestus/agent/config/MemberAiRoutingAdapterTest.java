package de.tum.cit.aet.hephaestus.agent.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agent.catalog.DataHandlingFacts;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmConnection;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmDataOperator;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.agent.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.core.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspace.spi.AiModelBrand;
import de.tum.cit.aet.hephaestus.workspace.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspace.spi.LlmConnectionPlatform;
import de.tum.cit.aet.hephaestus.workspace.spi.MemberAiPreferences;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceAiAvailability;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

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
    private PersonProcessingSuppression suppression;

    private MemberAiRoutingAdapter routing;

    @BeforeEach
    void setUp() {
        routing = new MemberAiRoutingAdapter(
                bindings, preferences, models, WorkspacePortFixtures.queries(workspaces), suppression);
    }

    private WorkspaceModelAssignment ready(DataHandlingTier tier) {
        var binding = new WorkspaceModelAssignment();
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
        when(preferences.forDeveloper(1L, 20L)).thenReturn(new MemberAiPreferences.Decision(true, choice));
    }

    /** A ready review binding of {@code tier} that the workspace's models resolve. */
    private WorkspaceModelAssignment reviewBinding(DataHandlingTier tier, long connection) {
        var binding = ready(ModelPurpose.PRACTICE_REVIEW, tier);
        var reference = new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, connection, connection + 1, 1L);
        lenient().when(models.connectionRef(binding)).thenReturn(reference);
        lenient().when(models.dataHandlingTier(reference)).thenReturn(Optional.of(tier));
        return binding;
    }

    private void choseNothing() {
        lenient().when(preferences.forDeveloper(1L, 20L)).thenReturn(new MemberAiPreferences.Decision(false, null));
    }

    @Test
    void shouldNameTheChoiceWhenAMemberWithoutOneFacesOnlyAnInHouseModel() {
        choseNothing();
        var model = reviewBinding(DataHandlingTier.IN_HOUSE, 8L);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(model));

        assertThat(routing.bindingForPeople(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .isEmpty();
        assertThat(routing.choiceExcludesEveryReadyModel(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .isTrue();
    }

    @Test
    void shouldNameTheChoiceWhenATierCeilingKeepsEveryReadyModelFromTheMember() {
        chose(AiChoice.IN_HOUSE_ONLY);
        var model = reviewBinding(DataHandlingTier.CLOUD, 8L);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(model));

        assertThat(routing.choiceExcludesEveryReadyModel(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .isTrue();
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
    void shouldNeverNameAChoiceForTeamWorkThatNamesNoPerson() {
        var inHouse = reviewBinding(DataHandlingTier.IN_HOUSE, 8L);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(inHouse));

        assertThat(routing.choiceExcludesEveryReadyModel(
                        1L, ModelPurpose.PRACTICE_REVIEW, Collections.singletonList(null)))
                .isFalse();
    }

    @Test
    void shouldNameTheChoiceWhenOnlyTheSecondOfTwoPeopleExcludesTheReadyModel() {
        lenient()
                .when(preferences.forDeveloper(1L, 20L))
                .thenReturn(new MemberAiPreferences.Decision(true, AiChoice.CLOUD));
        lenient()
                .when(preferences.forDeveloper(1L, 21L))
                .thenReturn(new MemberAiPreferences.Decision(true, AiChoice.IN_HOUSE_ONLY));
        var model = reviewBinding(DataHandlingTier.CLOUD, 8L);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(model));

        assertThat(routing.bindingForPeople(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .isPresent();
        assertThat(routing.choiceExcludesEveryReadyModel(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L, 21L)))
                .isTrue();
    }

    @Test
    void shouldNameTheChoiceWhenAPersonExcludesTheReadyModelAndTheOtherSlotNamesNobody() {
        choseNothing();
        var model = reviewBinding(DataHandlingTier.IN_HOUSE, 8L);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(model));

        assertThat(routing.choiceExcludesEveryReadyModel(1L, ModelPurpose.PRACTICE_REVIEW, Arrays.asList(20L, null)))
                .isTrue();
    }

    @Test
    void shouldNotNameTheChoiceOfAMemberUnderErasure() {
        when(suppression.isAccountSuppressed(20L)).thenReturn(true);

        assertThat(routing.choiceExcludesEveryReadyModel(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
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
    void shouldFailClosedWhenChoiceIsRequiredAndDeveloperIsUnknown() {
        when(preferences.forDeveloper(1L, null)).thenReturn(new MemberAiPreferences.Decision(true, null));
        var binding = ready(DataHandlingTier.IN_HOUSE);
        var reference = new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 8L, 9L, 1L);
        lenient()
                .when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(binding));
        lenient().when(models.connectionRef(binding)).thenReturn(reference);
        lenient().when(models.dataHandlingTier(reference)).thenReturn(Optional.of(DataHandlingTier.IN_HOUSE));
        assertThat(routing.binding(1L, ModelPurpose.PRACTICE_REVIEW, null)).isEmpty();
        verifyNoInteractions(bindings, models);
    }

    @Test
    void shouldPickTheLoosestBindingWithinTheChosenCeiling() {
        chose(AiChoice.CLOUD);
        var inHouse = ready(DataHandlingTier.IN_HOUSE);
        var cloud = ready(DataHandlingTier.CLOUD);
        var undeclared = ready(DataHandlingTier.UNDECLARED);
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(undeclared, inHouse, cloud));
        assertThat(routing.binding(1L, ModelPurpose.PRACTICE_REVIEW, 20L)).contains(cloud);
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
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(cloud, undeclared));
        assertThat(routing.binding(1L, ModelPurpose.PRACTICE_REVIEW, 20L)).isEmpty();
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
    void shouldRouteReviewToEligibleFallbackWhenPreferredBindingIsOff() {
        chose(AiChoice.CLOUD);
        var cloud = ready(ModelPurpose.PRACTICE_REVIEW, DataHandlingTier.CLOUD);
        cloud.setId(1L);
        var inHouse = ready(ModelPurpose.PRACTICE_REVIEW, DataHandlingTier.IN_HOUSE);
        inHouse.setId(2L);
        var cloudRef = new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 8L, 9L, 1L);
        var inHouseRef = new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 10L, 11L, 1L);
        when(models.connectionRef(cloud)).thenReturn(cloudRef);
        when(models.connectionRef(inHouse)).thenReturn(inHouseRef);
        when(models.dataHandlingTier(cloudRef)).thenReturn(Optional.of(DataHandlingTier.CLOUD));
        when(models.dataHandlingTier(inHouseRef)).thenReturn(Optional.of(DataHandlingTier.IN_HOUSE));
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(cloud, inHouse));

        assertThat(routing.bindingForPeople(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .contains(cloud);

        cloud.setEnabled(false);

        assertThat(routing.bindingForPeople(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .contains(inHouse);
    }

    @Test
    void shouldUseAnEnabledAssignmentForTheTeamModel() {
        when(preferences.forDeveloper(1L, null)).thenReturn(new MemberAiPreferences.Decision(false, null));
        var inHouse = ready(ModelPurpose.CONVERSATION, DataHandlingTier.IN_HOUSE);
        inHouse.setId(1L);
        var cloud = ready(ModelPurpose.CONVERSATION, DataHandlingTier.CLOUD);
        cloud.setId(2L);
        var inHouseRef = new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 8L, 9L, 1L);
        var cloudRef = new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 10L, 11L, 1L);
        when(models.connectionRef(inHouse)).thenReturn(inHouseRef);
        when(models.connectionRef(cloud)).thenReturn(cloudRef);
        when(models.dataHandlingTier(inHouseRef)).thenReturn(Optional.of(DataHandlingTier.IN_HOUSE));
        when(models.dataHandlingTier(cloudRef)).thenReturn(Optional.of(DataHandlingTier.CLOUD));
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.CONVERSATION))
                .thenReturn(List.of(cloud, inHouse));

        assertThat(routing.isTeamModel(1L, inHouseRef)).isTrue();

        inHouse.setEnabled(false);

        assertThat(routing.isTeamModel(1L, inHouseRef)).isFalse();
        assertThat(routing.isTeamModel(1L, cloudRef)).isTrue();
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
    void shouldKeepChoicesSeparateAcrossWorkspaces() {
        chose(AiChoice.NO_AI);
        when(preferences.forDeveloper(2L, 20L)).thenReturn(new MemberAiPreferences.Decision(true, AiChoice.CLOUD));
        var binding = ready(DataHandlingTier.CLOUD);
        when(bindings.findByWorkspaceIdAndPurpose(2L, ModelPurpose.CONVERSATION))
                .thenReturn(List.of(binding));
        assertThat(routing.binding(1L, ModelPurpose.CONVERSATION, 20L)).isEmpty();
        assertThat(routing.binding(2L, ModelPurpose.CONVERSATION, 20L)).contains(binding);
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

    @Test
    void shouldServeTheUndeclaredSlotOnlyToMembersWhoNeverHadToChoose() {
        when(preferences.forDeveloper(1L, 20L)).thenReturn(new MemberAiPreferences.Decision(false, null));
        var binding = ready(DataHandlingTier.UNDECLARED);
        var model = new LlmModel();
        binding.setInstanceModel(model);
        when(bindings.findByWorkspaceIdAndPurposeAndDataHandlingTier(
                        1L, ModelPurpose.CONVERSATION, DataHandlingTier.UNDECLARED))
                .thenReturn(Optional.of(binding));
        assertThat(routing.binding(1L, ModelPurpose.CONVERSATION, 20L)).contains(binding);
        model.setDataHandling(DataHandlingFacts.of(LlmDataOperator.PROVIDER, null));
        assertThat(routing.binding(1L, ModelPurpose.CONVERSATION, 20L)).isEmpty();
        var ref = new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 8L, 9L, 1L);
        when(models.dataHandlingTier(ref))
                .thenReturn(Optional.of(DataHandlingTier.UNDECLARED))
                .thenReturn(Optional.of(DataHandlingTier.CLOUD));
        assertThat(routing.allows(1L, 20L, ref)).isTrue();
        assertThat(routing.allows(1L, 20L, ref)).isFalse();
        assertThat(routing.allows(1L, 20L, LlmModelResolver.ConnectionRef.NONE)).isFalse();
        verify(bindings, never()).findByWorkspaceIdAndPurpose(anyLong(), any());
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
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(inHouse, cloud));
        when(bindings.findByWorkspaceIdAndPurpose(1L, ModelPurpose.CONVERSATION))
                .thenReturn(List.of(inHouse));
        var options = routing.options(1L);
        assertThat(options.get(0).models())
                .containsExactly(new WorkspaceAiAvailability.Model(
                        "Llama 3.3", AiModelBrand.META, LlmConnectionPlatform.AZURE, DataHandlingTier.IN_HOUSE));
        // Cloud serves reviews from the cloud row and Hephaestus from the in-house row, each named once.
        assertThat(options.get(1).models())
                .containsExactly(
                        new WorkspaceAiAvailability.Model(
                                "GPT-6 Luna", AiModelBrand.OPENAI, LlmConnectionPlatform.AZURE, DataHandlingTier.CLOUD),
                        new WorkspaceAiAvailability.Model(
                                "Llama 3.3",
                                AiModelBrand.META,
                                LlmConnectionPlatform.AZURE,
                                DataHandlingTier.IN_HOUSE));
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

    @Test
    void shouldNameTheMembersEachBindingServesAtTheirOwnCeiling() {
        when(preferences.forDeveloper(1L, null)).thenReturn(new MemberAiPreferences.Decision(false, null));
        var review = ready(ModelPurpose.PRACTICE_REVIEW, DataHandlingTier.IN_HOUSE);
        var undeclaredReview = ready(ModelPurpose.PRACTICE_REVIEW, DataHandlingTier.UNDECLARED);
        var cloudConversation = ready(ModelPurpose.CONVERSATION, DataHandlingTier.CLOUD);
        when(bindings.findByWorkspaceIdWithModels(1L)).thenReturn(List.of(review, undeclaredReview, cloudConversation));

        assertThat(routing.servedTiers(1L))
                .containsOnlyKeys(ModelPurpose.PRACTICE_REVIEW, ModelPurpose.CONVERSATION)
                .containsEntry(
                        ModelPurpose.PRACTICE_REVIEW,
                        Map.of(
                                DataHandlingTier.IN_HOUSE,
                                List.of(DataHandlingTier.IN_HOUSE, DataHandlingTier.CLOUD),
                                DataHandlingTier.UNDECLARED,
                                List.of(DataHandlingTier.UNDECLARED)))
                .containsEntry(
                        ModelPurpose.CONVERSATION, Map.of(DataHandlingTier.CLOUD, List.of(DataHandlingTier.CLOUD)));
    }

    @Test
    void shouldNotRouteErasedIdentityToReviewsOrHephaestusEvenWhenAiChoiceIsOptional() {
        when(suppression.isAccountSuppressed(20L)).thenReturn(true);
        assertThat(routing.binding(1L, ModelPurpose.PRACTICE_REVIEW, 20L)).isEmpty();
        assertThat(routing.binding(1L, ModelPurpose.CONVERSATION, 20L)).isEmpty();
        assertThat(routing.allows(1L, 20L, LlmModelResolver.ConnectionRef.NONE)).isFalse();
        verifyNoInteractions(preferences, bindings, models);
    }
}
