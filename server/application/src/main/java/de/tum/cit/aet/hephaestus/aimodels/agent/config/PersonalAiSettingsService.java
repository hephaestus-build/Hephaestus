package de.tum.cit.aet.hephaestus.aimodels.agent.config;

import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.InstanceLlmSettings;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.InstanceLlmSettingsService;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.auth.spi.LlmSettingsAudit;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sets the models and the two monthly budgets of personal conversations. No model or a missing budget leaves them not
 * set up, so clearing a value is also how an admin turns them off.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("Personal conversations have no workspace; the instance provides their models and budgets")
public class PersonalAiSettingsService {
    private final InstanceLlmSettingsService settings;
    private final PersonalModelAssignmentRepository assignments;
    private final LlmModelRepository models;
    private final LlmModelPriceRepository prices;
    private final LlmSettingsAudit audit;

    @Transactional(readOnly = true)
    public PersonalAiSettingsDTO get() {
        return view(settings.get());
    }

    /** The settings row stays locked from here on, so no dispatch grant reads new budgets with an old model. */
    @Transactional
    public PersonalAiSettingsDTO update(UpdatePersonalAiSettingsRequestDTO request) {
        InstanceLlmSettings saved =
                settings.setPersonalBudgets(request.monthlyBudgetUsd(), request.personMonthlyBudgetUsd());
        assign(DataHandlingTier.IN_HOUSE, request.inHouseModelId());
        assign(DataHandlingTier.CLOUD, request.cloudModelId());
        assignments.flush();
        audit.personalAiChanged(
                request.inHouseModelId(),
                request.cloudModelId(),
                request.monthlyBudgetUsd(),
                request.personMonthlyBudgetUsd());
        return view(saved);
    }

    /**
     * Only a model that is new to the tier must be able to answer. One that stopped being able to, after an edit in the
     * catalog, stays chosen, so an admin can still change a budget.
     */
    private void assign(DataHandlingTier tier, @Nullable Long modelId) {
        PersonalModelAssignment current = assignments.findById(tier).orElse(null);
        if (modelId == null) {
            if (current != null) assignments.delete(current);
            return;
        }
        if (current != null && modelId.equals(current.getModel().getId())) return;
        LlmModel model = models.findByIdWithConnection(modelId)
                .orElseThrow(() -> new EntityNotFoundException("LlmModel", modelId));
        DataHandlingTier declared = model.getDataHandlingTier();
        if (declared == DataHandlingTier.UNDECLARED) throw ModelAssignmentSlotMismatchException.undeclared();
        if (declared != tier) throw ModelAssignmentSlotMismatchException.declaredAs(declared);
        PersonalModelProblem problem = PersonalAdmissionPolicy.problem(PersonalAdmissionPolicy.Slot.of(
                tier, model, prices.findByModelIdAndEffectiveToIsNull(modelId).orElse(null)));
        if (problem != null) throw new PersonalModelUnusableException(problem);
        if (current == null) assignments.save(new PersonalModelAssignment(tier, model, Instant.now()));
        else current.reassign(model, Instant.now());
    }

    private PersonalAiSettingsDTO view(InstanceLlmSettings instance) {
        Map<DataHandlingTier, Long> chosen = assignments.findAllWithModel().stream()
                .collect(Collectors.toMap(
                        PersonalModelAssignment::getTier,
                        slot -> Objects.requireNonNull(slot.getModel().getId())));
        List<LlmModel> offered = models.findAllWithConnection().stream()
                .filter(model -> model.getDataHandlingTier() != DataHandlingTier.UNDECLARED
                        || chosen.containsValue(model.getId()))
                .toList();
        Map<Long, LlmModelPrice> current =
                prices
                        .findByModelIdInAndEffectiveToIsNull(
                                offered.stream().map(LlmModel::getId).toList())
                        .stream()
                        .collect(Collectors.toMap(price -> price.getModel().getId(), Function.identity()));
        return new PersonalAiSettingsDTO(
                chosen.get(DataHandlingTier.IN_HOUSE),
                chosen.get(DataHandlingTier.CLOUD),
                instance.getPersonalMonthlyBudgetUsd(),
                instance.getPersonalAccountMonthlyBudgetUsd(),
                offered.stream()
                        .map(model -> new PersonalAiSettingsDTO.ModelDTO(
                                model.getId(),
                                model.getDisplayName(),
                                model.getDataHandlingTier(),
                                PersonalAdmissionPolicy.problem(PersonalAdmissionPolicy.Slot.of(
                                        model.getDataHandlingTier(), model, current.get(model.getId())))))
                        .toList());
    }
}
