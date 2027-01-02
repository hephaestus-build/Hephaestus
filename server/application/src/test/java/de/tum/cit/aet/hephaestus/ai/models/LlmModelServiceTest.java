package de.tum.cit.aet.hephaestus.ai.models;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.models.config.PersonalModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.ai.models.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceSummaryFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AiModelBrand;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.InPlaceActorPlaces;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestSystemSecrets;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.hibernate.exception.ConstraintViolationException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.server.ResponseStatusException;

class LlmModelServiceTest extends BaseUnitTest {

    private static final SystemSecrets SECRETS = TestSystemSecrets.systemSecrets("0123456789abcdef0123456789abcdef");

    @Mock
    private LlmModelRepository modelRepository;

    @Mock
    private LlmConnectionRepository connectionRepository;

    @Mock
    private LlmModelPriceRepository priceRepository;

    @Mock
    private LlmModelWorkspaceGrantRepository grantRepository;

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private WorkspaceModelAssignmentRepository modelAssignmentRepository;

    @Mock
    private PersonalModelAssignmentRepository personalModelAssignments;

    @Mock
    private AuditLog llmModelAudit;

    @Mock
    private ApplicationEventPublisher events;

    private LlmModelService modelService;

    private LlmModel model;

    @BeforeEach
    void setUp() {
        modelService = new LlmModelService(
                modelRepository,
                connectionRepository,
                priceRepository,
                grantRepository,
                new ModelWorkspaces(grantRepository, new InPlaceActorPlaces(mock()), mock()),
                WorkspaceSummaryFixtures.summaries(workspaceRepository),
                modelAssignmentRepository,
                personalModelAssignments,
                llmModelAudit,
                SECRETS,
                events);
        model = new LlmModel();
        model.setId(7L);
        model.setSlug("gpt-5");
        model.setDisplayName("GPT-5");
        model.setUpstreamModelId("gpt-5");
        LlmConnection connection = new LlmConnection();
        connection.setId(3L);
        connection.setSlug("primary");
        model.setConnection(connection);
        // Not every test looks up model 7 (e.g. the unknown-id 404 case) — lenient so those aren't
        // flagged as unnecessary stubbing. All three finders are stubbed because the service picks a
        // different one per operation.
        lenient().when(modelRepository.findById(7L)).thenReturn(Optional.of(model));
        lenient().when(modelRepository.findByIdWithConnection(7L)).thenReturn(Optional.of(model));
        lenient().when(modelRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(model));
    }

    @Test
    void shouldKeepThePreviousCapabilityWhenTheConnectionChangesDuringAProbe() {
        var connection = model.getConnection();
        connection.setBaseUrl("https://model.example");
        connection.setApiProtocol(LlmApiProtocol.OPENAI_COMPLETIONS);
        connection.replaceApiKey("new-key", SECRETS);
        model.setForcedToolChoice(true);
        var oldTarget = new LlmProbeTarget(
                "https://model.example", LlmAuthMode.BEARER, "old-key", LlmApiProtocol.OPENAI_COMPLETIONS);
        assertThatThrownBy(() ->
                        modelService.recordCapability(7L, "gpt-5", oldTarget, LlmModelCapabilitiesDTO.finished(false)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(model.getForcedToolChoice()).isTrue();
        verifyNoInteractions(llmModelAudit);
    }

    @Test
    void shouldKeepAPreviousCapabilityWhenItsNewProbeIsInconclusive() {
        var connection = model.getConnection();
        connection.setBaseUrl("https://model.example");
        connection.setApiProtocol(LlmApiProtocol.OPENAI_COMPLETIONS);
        model.setForcedToolChoice(true);
        var target = new LlmProbeTarget(
                connection.getBaseUrl(), connection.getAuthMode(), null, connection.getApiProtocol());
        modelService.recordCapability(
                7L, "gpt-5", target, LlmModelCapabilitiesDTO.notFinished(ToolChoiceTestError.TIMEOUT));
        assertThat(model.getForcedToolChoice()).isTrue();
        verifyNoInteractions(llmModelAudit);
    }

    private void stubModelSavePassthrough() {
        // create()/update() flush synchronously; updateSharing() never touches upstream_model_id and
        // still calls plain save().
        lenient().when(modelRepository.save(any(LlmModel.class))).thenAnswer(invocation -> invocation.getArgument(0));
        lenient()
                .when(modelRepository.saveAndFlush(any(LlmModel.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static @Nullable BigDecimal rate(@Nullable String value) {
        return value == null ? null : new BigDecimal(value);
    }

    private UpdateLlmModelPriceRequestDTO pricedRequest(String input, String output) {
        return new UpdateLlmModelPriceRequestDTO(
                PricingMode.PRICED, new BigDecimal(input), new BigDecimal(output), null, null, null);
    }

    @Test
    void shouldFillOnlyMissingRatesAndRejectAnyOverwriteEvenOfZero() {
        when(llmModelAudit.adminAction(any(AdminAction.ModelPriceCompleted.class)))
                .thenReturn(true);
        var price = new LlmModelPrice();
        price.setPricingMode(PricingMode.PRICED);
        price.setPer1mInputUsd(BigDecimal.ONE);
        price.setPer1mOutputUsd(BigDecimal.TEN);
        when(priceRepository.findByIdAndModelId(11L, 7L)).thenReturn(Optional.of(price));

        assertThatThrownBy(() -> modelService.completePrice(
                        7L, 11L, new CompleteLlmModelPriceRequestDTO(LlmPriceValidation.MAX_RATE_EXCLUSIVE, null)))
                .isInstanceOf(InvalidInputException.class);
        modelService.completePrice(7L, 11L, new CompleteLlmModelPriceRequestDTO(BigDecimal.ZERO, null));
        assertThat(price.getPer1mCacheReadUsd()).isEqualByComparingTo("0");
        assertThat(price.getPer1mCacheWriteUsd()).isNull();
        assertThatThrownBy(() -> modelService.completePrice(
                        7L, 11L, new CompleteLlmModelPriceRequestDTO(BigDecimal.ONE, BigDecimal.TEN)))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(price.getPer1mCacheWriteUsd()).isNull();

        modelService.completePrice(7L, 11L, new CompleteLlmModelPriceRequestDTO(null, BigDecimal.ONE));
        assertThat(price.getPer1mCacheReadUsd()).isEqualByComparingTo("0");
        assertThat(price.getPer1mCacheWriteUsd()).isEqualByComparingTo("1");
        assertThat(price.getPer1mInputUsd()).isEqualByComparingTo("1");
        assertThat(price.getPer1mOutputUsd()).isEqualByComparingTo("10");
        assertThat(price.getEffectiveTo()).isNull();
        verify(llmModelAudit).adminAction(new AdminAction.ModelPriceCompleted(7L, 11L, true, false));
        verify(llmModelAudit).adminAction(new AdminAction.ModelPriceCompleted(7L, 11L, false, true));
    }

    @Test
    void shouldRefuseEmptyRepairsAndOtherPricingModes() {
        var price = new LlmModelPrice();
        when(priceRepository.findByIdAndModelId(11L, 7L)).thenReturn(Optional.of(price));
        price.setPricingMode(PricingMode.PRICED);
        assertThatThrownBy(() -> modelService.completePrice(7L, 11L, new CompleteLlmModelPriceRequestDTO(null, null)))
                .isInstanceOf(InvalidInputException.class);
        for (var mode : List.of(PricingMode.NO_CHARGE, PricingMode.UNPRICED)) {
            price.setPricingMode(mode);
            assertThatThrownBy(() -> modelService.completePrice(
                            7L, 11L, new CompleteLlmModelPriceRequestDTO(BigDecimal.ONE, null)))
                    .isInstanceOf(ResponseStatusException.class);
        }
        verifyNoInteractions(llmModelAudit, events);
    }

    @Nested
    class PriceSupersede {

        @Test
        void repricingWithNoExistingPriceOnlyInsertsTheNewOpenRow() {
            when(priceRepository.findByModelIdAndEffectiveToIsNull(7L)).thenReturn(Optional.empty());
            when(priceRepository.save(any(LlmModelPrice.class))).thenAnswer(invocation -> invocation.getArgument(0));

            LlmModelPrice result = modelService.updatePrice(7L, pricedRequest("3.00", "9.00"));

            verify(priceRepository, times(1)).save(any(LlmModelPrice.class));
            assertThat(result.getPricingMode()).isEqualTo(PricingMode.PRICED);
            assertThat(result.getPer1mInputUsd()).isEqualByComparingTo("3.00");
            assertThat(result.getEffectiveTo()).isNull();

            // Never the rate itself passed to the audit port — just enough to say what changed, never a
            // value that could be mistaken for credential material.
            verify(llmModelAudit).adminAction(new AdminAction.ModelPriceChanged(7L, "PRICED"));
        }

        @Test
        void repricingClosesThePriorOpenRowAndInsertsANewOne() {
            LlmModelPrice open = new LlmModelPrice();
            open.setId(1L);
            open.setModel(model);
            open.setPricingMode(PricingMode.PRICED);
            open.setPer1mInputUsd(new BigDecimal("1.00"));
            open.setPer1mOutputUsd(new BigDecimal("2.00"));
            when(priceRepository.findByModelIdAndEffectiveToIsNull(7L)).thenReturn(Optional.of(open));
            when(priceRepository.saveAndFlush(any(LlmModelPrice.class)))
                    .thenAnswer(invocation -> invocation.getArgument(0));
            when(priceRepository.save(any(LlmModelPrice.class))).thenAnswer(invocation -> invocation.getArgument(0));

            modelService.updatePrice(7L, pricedRequest("3.00", "9.00"));

            // The close must reach the database BEFORE the insert, not merely before commit.
            // ux_llm_model_price_open allows one open row per model, and the new row is
            // IDENTITY-generated (its INSERT fires at persist, ahead of any pending UPDATE), so a
            // deferred close would make the reprice collide with the row it is superseding. Hence
            // saveAndFlush on the closing row, asserted in order here.
            ArgumentCaptor<LlmModelPrice> closed = ArgumentCaptor.forClass(LlmModelPrice.class);
            ArgumentCaptor<LlmModelPrice> inserted = ArgumentCaptor.forClass(LlmModelPrice.class);
            InOrder inOrder = inOrder(priceRepository);
            inOrder.verify(priceRepository).saveAndFlush(closed.capture());
            inOrder.verify(priceRepository).save(inserted.capture());
            verify(priceRepository, never()).save(open);

            assertThat(closed.getValue()).isSameAs(open);
            assertThat(closed.getValue().getEffectiveTo()).isNotNull();

            assertThat(inserted.getValue()).isNotSameAs(open);
            assertThat(inserted.getValue().getEffectiveTo()).isNull();
            assertThat(inserted.getValue().getPer1mInputUsd()).isEqualByComparingTo("3.00");
        }

        @ParameterizedTest(name = "{5}")
        @CsvSource(
                nullValues = "NULL",
                value = {
                    "PRICED, 3.00, NULL, NULL, an input rate and an output rate, a price missing its output rate",
                    "PRICED, -1.00, 2.00, NULL, zero or greater, a negative rate",
                    "PRICED, 0, 0, NULL, choose No metered API cost, an all-zero price that would bill as verified $0"
                            + " forever",
                    "NO_CHARGE, NULL, NULL, NULL, Explain why this model has no metered API cost, a model with no"
                            + " metered API cost and no explanation",
                    "UNPRICED, 1.00, NULL, NULL, Clear the rates, rates carried by a model with no price",
                })
        void updatePriceRejectsAnInvalidRateCombination(
                PricingMode pricingMode,
                String per1mInputUsd,
                String per1mOutputUsd,
                String priceNote,
                String expectedMessage,
                String why) {
            UpdateLlmModelPriceRequestDTO request = new UpdateLlmModelPriceRequestDTO(
                    pricingMode, rate(per1mInputUsd), rate(per1mOutputUsd), null, null, priceNote);

            assertThatThrownBy(() -> modelService.updatePrice(7L, request))
                    .as(why)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining(expectedMessage);
            verify(priceRepository, never()).save(any());
        }

        @Test
        void pricedModeAcceptsOneZeroRateAsLongAsAnotherIsPositive() {
            when(priceRepository.findByModelIdAndEffectiveToIsNull(7L)).thenReturn(Optional.empty());
            when(priceRepository.save(any(LlmModelPrice.class))).thenAnswer(invocation -> invocation.getArgument(0));
            UpdateLlmModelPriceRequestDTO request = new UpdateLlmModelPriceRequestDTO(
                    PricingMode.PRICED, BigDecimal.ZERO, new BigDecimal("9.00"), null, null, null);

            LlmModelPrice result = modelService.updatePrice(7L, request);

            assertThat(result.getPricingMode()).isEqualTo(PricingMode.PRICED);
        }

        @Test
        void noMeteredApiCostWithExplanationAndNoRatesSucceeds() {
            when(priceRepository.findByModelIdAndEffectiveToIsNull(7L)).thenReturn(Optional.empty());
            when(priceRepository.save(any(LlmModelPrice.class))).thenAnswer(invocation -> invocation.getArgument(0));
            UpdateLlmModelPriceRequestDTO request = new UpdateLlmModelPriceRequestDTO(
                    PricingMode.NO_CHARGE, null, null, null, null, "Self-hosted, internally funded");

            LlmModelPrice result = modelService.updatePrice(7L, request);

            assertThat(result.getPricingMode()).isEqualTo(PricingMode.NO_CHARGE);
            assertThat(result.getNote()).isEqualTo("Self-hosted, internally funded");
        }

        @Test
        void enabledModelCannotBeRepricedToUnpricedAndExistingPriceStaysOpen() {
            model.setEnabled(true);
            UpdateLlmModelPriceRequestDTO request =
                    new UpdateLlmModelPriceRequestDTO(PricingMode.UNPRICED, null, null, null, null, null);

            assertThatThrownBy(() -> modelService.updatePrice(7L, request))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Disable the model before you change its price");

            verifyNoInteractions(priceRepository);
        }

        @Test
        void unknownModelRaisesNotFound() {
            when(modelRepository.findByIdForUpdate(404L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> modelService.updatePrice(404L, pricedRequest("1.00", "2.00")))
                    .isInstanceOf(EntityNotFoundException.class);
        }
    }

    @Nested
    class SharingReplace {

        private void granted(Long... workspaces) {
            when(grantRepository.findWorkspacesWithModels()).thenReturn(List.of(workspaces));
            when(grantRepository.existsByIdModelIdAndIdWorkspaceId(eq(7L), anyLong()))
                    .thenReturn(true);
        }

        /**
         * Replace-all grant updates must read the row through the write-locked finder, or two admins
         * editing the same model's grant set at once silently overwrite each other.
         */
        @Test
        void locksTheModelWhileReplacingItsGrantSet() {
            stubModelSavePassthrough();
            // A decoy behind the NON-locking finder, lenient because it must stay unused while the code
            // is correct — if updateSharing ever reads through it, the assertions below fail.
            LlmModel unlockedCopy = new LlmModel();
            unlockedCopy.setId(7L);
            unlockedCopy.setVisibility(ModelVisibility.PUBLIC);
            lenient().when(modelRepository.findByIdWithConnection(7L)).thenReturn(Optional.of(unlockedCopy));

            LlmModel result = modelService.updateSharing(
                    7L, new UpdateLlmModelSharingRequestDTO(ModelVisibility.GRANTED, List.of()));

            assertThat(result)
                    .as("the row that was mutated and saved must be the write-locked one")
                    .isSameAs(model);
            assertThat(model.getVisibility()).isEqualTo(ModelVisibility.GRANTED);
            assertThat(unlockedCopy.getVisibility())
                    .as("the unlocked read must not be the one that gets written")
                    .isEqualTo(ModelVisibility.PUBLIC);
        }

        @Test
        void publicVisibilityDeletesAllExistingGrants() {
            stubModelSavePassthrough();
            granted(1L);

            LlmModel result =
                    modelService.updateSharing(7L, new UpdateLlmModelSharingRequestDTO(ModelVisibility.PUBLIC, null));

            verify(grantRepository).deleteById(new LlmModelWorkspaceGrant.Id(7L, 1L));
            verify(grantRepository, never()).save(any());
            assertThat(result.getVisibility()).isEqualTo(ModelVisibility.PUBLIC);

            verify(llmModelAudit).adminAction(new AdminAction.ModelSharingChanged(7L, "PUBLIC", 0));
        }

        @Test
        void grantedVisibilityRejectsUnknownWorkspaceIds() {
            when(workspaceRepository.findAllById(Set.of(1L, 2L))).thenReturn(List.of(workspaceWithId(1L)));

            UpdateLlmModelSharingRequestDTO request =
                    new UpdateLlmModelSharingRequestDTO(ModelVisibility.GRANTED, List.of(1L, 2L));

            assertThatThrownBy(() -> modelService.updateSharing(7L, request))
                    .isInstanceOf(InvalidInputException.class)
                    .hasMessage("One of the chosen workspaces no longer exists. Reload and choose again.");
            verify(grantRepository, never()).deleteById(any());
            verify(grantRepository, never()).save(any());
        }

        @Test
        void grantedVisibilityReplacesGrantSetWithExactlyTheRequestedWorkspaces() {
            stubModelSavePassthrough();
            granted(1L, 2L);
            when(workspaceRepository.findAllById(Set.of(1L, 3L)))
                    .thenReturn(List.of(workspaceWithId(1L), workspaceWithId(3L)));

            UpdateLlmModelSharingRequestDTO request =
                    new UpdateLlmModelSharingRequestDTO(ModelVisibility.GRANTED, List.of(1L, 3L));

            LlmModel result = modelService.updateSharing(7L, request);

            verify(grantRepository).deleteById(new LlmModelWorkspaceGrant.Id(7L, 2L));
            var added = ArgumentCaptor.forClass(LlmModelWorkspaceGrant.class);
            verify(grantRepository).save(added.capture());
            assertThat(added.getValue().getId().getWorkspaceId()).isEqualTo(3L);

            assertThat(result.getVisibility()).isEqualTo(ModelVisibility.GRANTED);
        }

        @Test
        void grantedVisibilityWithEmptyRequestClearsAllGrantsWithoutValidatingWorkspaces() {
            stubModelSavePassthrough();
            granted(1L);

            LlmModel result = modelService.updateSharing(
                    7L, new UpdateLlmModelSharingRequestDTO(ModelVisibility.GRANTED, List.of()));

            assertThat(result.getVisibility())
                    .as("an empty grant list still means GRANTED — shared with nobody, not made public")
                    .isEqualTo(ModelVisibility.GRANTED);
            verify(workspaceRepository, never()).findAllById(anyCollection());
            verify(grantRepository).deleteById(new LlmModelWorkspaceGrant.Id(7L, 1L));
            verify(grantRepository, never()).save(any());
        }
    }

    @Nested
    class UpstreamIdConflict {

        private CreateLlmModelRequestDTO createRequest(String upstreamModelId) {
            return new CreateLlmModelRequestDTO(
                    "gpt-5-eu", "GPT-5 EU", upstreamModelId, null, null, null, null, null, null, null, null);
        }

        @Test
        void metadataUpdateRevalidatesAnEnabledModel() {
            model.setEnabled(true);
            model.getConnection().setEnabled(true);
            when(priceRepository.findByModelIdAndEffectiveToIsNull(7L)).thenReturn(Optional.empty());
            UpdateLlmModelRequestDTO request = new UpdateLlmModelRequestDTO(
                    "Renamed", null, null, null, null, null, null, null, null, null, null, null, null, null, null);

            assertThatThrownBy(() -> modelService.update(7L, request))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Activate the connection and set a price before you activate the model.");
            verify(modelRepository, never()).saveAndFlush(any());
        }

        private void stubModelInsert() {
            LlmConnection connection = new LlmConnection();
            connection.setId(3L);
            when(connectionRepository.findById(3L)).thenReturn(Optional.of(connection));
            when(modelRepository.findByConnectionIdAndSlug(3L, "gpt-5-eu")).thenReturn(Optional.empty());
            when(modelRepository.existsByConnectionIdAndUpstreamModelId(3L, "gpt-5"))
                    .thenReturn(false);
            when(modelRepository.saveAndFlush(any(LlmModel.class))).thenAnswer(invocation -> {
                LlmModel saved = invocation.getArgument(0);
                saved.setId(8L);
                return saved;
            });
        }

        @Test
        void createSucceedsWhenTheUpstreamIdIsUniqueOnTheConnection() {
            stubModelInsert();

            LlmModel result = modelService.create(3L, createRequest("gpt-5"));

            assertThat(result.getUpstreamModelId()).isEqualTo("gpt-5");
            verify(llmModelAudit).adminAction(new AdminAction.ModelCreated(8L, 3L, "gpt-5-eu"));
        }

        @Test
        void updateKeepsImmutableUpstreamModelIdAndAuditsTheModelAndConnectionItChanged() {
            stubModelSavePassthrough();
            UpdateLlmModelRequestDTO request = new UpdateLlmModelRequestDTO(
                    "Renamed", null, null, null, null, null, null, null, null, null, null, null, null, null, null);

            LlmModel result = modelService.update(7L, request);

            assertThat(result.getUpstreamModelId()).isEqualTo("gpt-5");
            verify(llmModelAudit).adminAction(new AdminAction.ModelUpdated(7L, 3L, "gpt-5"));
            verify(llmModelAudit, never()).adminAction(any(AdminAction.ModelCreated.class));
        }

        @Test
        void shouldKeepTheDeclarationUnlessAnUpdateSendsOrClearsIt() {
            stubModelSavePassthrough();
            model.setDataHandling(DataHandlingFacts.of(LlmDataOperator.PROVIDER, "EU"));

            LlmModel declared = modelService.update(
                    7L,
                    new UpdateLlmModelRequestDTO(
                            null,
                            null,
                            null,
                            null,
                            null,
                            LlmDataOperator.OWN_ORGANISATION,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null));
            assertThat(declared.getDataHandlingTier()).isEqualTo(DataHandlingTier.IN_HOUSE);
            assertThat(declared.getDataHandling().getNote()).isNull();

            LlmModel renamed = modelService.update(
                    7L,
                    new UpdateLlmModelRequestDTO(
                            "Renamed", null, null, null, null, null, null, null, null, null, null, null, null, null,
                            null));
            assertThat(renamed.getDataHandlingTier()).isEqualTo(DataHandlingTier.IN_HOUSE);

            LlmModel noted = modelService.update(
                    7L,
                    new UpdateLlmModelRequestDTO(
                            null, null, null, null, null, null, "EU", null, null, null, null, null, null, null, null));
            assertThat(noted.getDataHandlingTier()).isEqualTo(DataHandlingTier.IN_HOUSE);
            assertThat(noted.getDataHandling().getNote()).isEqualTo("EU");

            LlmModel undeclared = modelService.update(
                    7L,
                    new UpdateLlmModelRequestDTO(
                            null, null, null, null, null, null, null, null, null, null, true, null, null, null, null));
            assertThat(undeclared.getDataHandlingTier()).isEqualTo(DataHandlingTier.UNDECLARED);
            assertThat(undeclared.getDataHandling().getNote()).isNull();
        }

        @Test
        void shouldKeepAndClearDeclaredBrandOnUpdate() {
            stubModelSavePassthrough();
            model.setBrand(AiModelBrand.QWEN);

            modelService.update(
                    7L,
                    new UpdateLlmModelRequestDTO(
                            "Renamed", null, null, null, null, null, null, null, null, null, null, null, null, null,
                            null));
            assertThat(model.getBrand()).isEqualTo(AiModelBrand.QWEN);

            modelService.update(
                    7L,
                    new UpdateLlmModelRequestDTO(
                            null, null, null, null, null, null, null, null, null, true, null, null, null, null, null));
            assertThat(model.getBrand()).isNull();
        }

        @Test
        void createStoresTheRequestedReasoningEffort() {
            stubModelInsert();

            LlmModel result = modelService.create(
                    3L,
                    new CreateLlmModelRequestDTO(
                            "gpt-5-eu",
                            "GPT-5 EU",
                            "gpt-5",
                            null,
                            null,
                            ReasoningEffort.HIGH,
                            null,
                            null,
                            null,
                            null,
                            null));

            assertThat(result.getReasoningEffort()).isEqualTo(ReasoningEffort.HIGH);
        }

        @Test
        void updateKeepsTheEffortWhenAbsentAndClearsItToTheProviderDefaultOnRequest() {
            stubModelSavePassthrough();
            model.setReasoningEffort(ReasoningEffort.LOW);

            modelService.update(
                    7L,
                    new UpdateLlmModelRequestDTO(
                            "Renamed", null, null, null, null, null, null, null, null, null, null, null, null, null,
                            null));
            assertThat(model.getReasoningEffort()).isEqualTo(ReasoningEffort.LOW);

            modelService.update(
                    7L,
                    new UpdateLlmModelRequestDTO(
                            null,
                            null,
                            null,
                            ReasoningEffort.XHIGH,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null));
            assertThat(model.getReasoningEffort()).isEqualTo(ReasoningEffort.XHIGH);

            modelService.update(
                    7L,
                    new UpdateLlmModelRequestDTO(
                            null, null, null, null, true, null, null, null, null, null, null, null, null, null, null));
            assertThat(model.getReasoningEffort()).isNull();
        }

        @Test
        void refusesToCreateAModelThatIsAlreadyActive() {
            CreateLlmModelRequestDTO active = new CreateLlmModelRequestDTO(
                    "gpt-5-eu", "GPT-5 EU", "gpt-5", null, null, null, null, null, true, null, null);

            assertThatThrownBy(() -> modelService.create(3L, active))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Create the model disabled, set its price, then activate it.");

            verify(connectionRepository, never()).findById(any());
            verify(modelRepository, never()).saveAndFlush(any());
            verifyNoInteractions(llmModelAudit);
        }

        /**
         * The fast-path {@code existsByConnectionIdAndUpstreamModelId} check is racy, so the unique
         * constraint {@code ux_llm_model_connection_upstream} is the real backstop — but it only fires
         * on an actual flush. {@code save()} alone can defer a generated-id entity's write to the
         * transaction's implicit end-of-method flush, OUTSIDE the try/catch; {@code saveAndFlush()}
         * forces it inside, so the violation becomes a 409 instead of an uncaught 500.
         */
        @Test
        void createTranslatesAFlushTimeConstraintViolationInto409() {
            LlmConnection connection = new LlmConnection();
            connection.setId(3L);
            when(connectionRepository.findById(3L)).thenReturn(Optional.of(connection));
            when(modelRepository.findByConnectionIdAndSlug(3L, "gpt-5-eu")).thenReturn(Optional.empty());
            when(modelRepository.existsByConnectionIdAndUpstreamModelId(3L, "gpt-5"))
                    .thenReturn(false);
            when(modelRepository.saveAndFlush(any(LlmModel.class))).thenThrow(upstreamIdConstraintViolation());

            assertThatThrownBy(() -> modelService.create(3L, createRequest("gpt-5")))
                    .isInstanceOf(LlmModelUpstreamIdConflictException.class);
        }

        private DataIntegrityViolationException upstreamIdConstraintViolation() {
            ConstraintViolationException cve = new ConstraintViolationException(
                    "duplicate", new SQLException("duplicate"), "ux_llm_model_connection_upstream");
            return new DataIntegrityViolationException("duplicate", cve);
        }
    }

    @Nested
    class Deletion {

        @Test
        void deletingAModelStillBoundToAModelAssignmentIsRejected() {
            when(grantRepository.findWorkspacesWithModels()).thenReturn(List.of(4L, 5L));
            when(modelAssignmentRepository.existsByWorkspaceIdAndInstanceModelId(4L, 7L))
                    .thenReturn(false);
            when(modelAssignmentRepository.existsByWorkspaceIdAndInstanceModelId(5L, 7L))
                    .thenReturn(true);

            assertThatThrownBy(() -> modelService.delete(7L))
                    .isInstanceOf(LlmModelInUseException.class)
                    .hasMessage("You cannot delete LLM model 7 because a workspace still assigns it.");
            verify(modelRepository, never()).delete(any());
        }

        @Test
        void deletingAModelThatQuestionsOutsideAWorkspaceUseIsRejectedWithThatReason() {
            when(personalModelAssignments.existsByModelId(7L)).thenReturn(true);

            assertThatThrownBy(() -> modelService.delete(7L))
                    .isInstanceOf(LlmModelInUseException.class)
                    .hasMessage("You cannot delete LLM model 7 because Questions outside a workspace still uses it.");
            verify(modelRepository, never()).delete(any());
        }

        @Test
        void deletingAModelDoesNotAuditWhenTheGuardRejectsIt() {
            when(grantRepository.findWorkspacesWithModels()).thenReturn(List.of(4L, 5L));
            when(modelAssignmentRepository.existsByWorkspaceIdAndInstanceModelId(4L, 7L))
                    .thenReturn(false);
            when(modelAssignmentRepository.existsByWorkspaceIdAndInstanceModelId(5L, 7L))
                    .thenReturn(true);

            assertThatThrownBy(() -> modelService.delete(7L)).isInstanceOf(LlmModelInUseException.class);

            verifyNoInteractions(llmModelAudit);
        }
    }

    private static Workspace workspaceWithId(Long id) {
        Workspace workspace = new Workspace();
        workspace.setId(id);
        return workspace;
    }
}
