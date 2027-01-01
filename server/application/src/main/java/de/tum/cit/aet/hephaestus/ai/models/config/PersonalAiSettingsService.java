package de.tum.cit.aet.hephaestus.ai.models.config;

import de.tum.cit.aet.hephaestus.ai.budgets.config.PersonalAdmissionPolicy;
import de.tum.cit.aet.hephaestus.ai.models.InstanceLlmSettingsRepository.PersonalCaps;
import de.tum.cit.aet.hephaestus.ai.models.InstanceLlmSettingsService;
import de.tum.cit.aet.hephaestus.ai.models.LlmModel;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelPrice;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelRepository;
import de.tum.cit.aet.hephaestus.ai.models.ModelVisibility;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import java.math.BigDecimal;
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
@WorkspaceAgnostic("The organization chooses personal models and budgets outside workspaces")
public class PersonalAiSettingsService {
    private final InstanceLlmSettingsService settings;
    private final PersonalModelAssignmentRepository assignments;
    private final LlmModelRepository models;
    private final LlmModelPriceRepository prices;
    private final AuditLog audit;

    @Transactional(readOnly = true)
    public PersonalAiSettingsDTO get() {
        return view(settings.personalCaps());
    }

    /**
     * The settings row stays locked from the check of {@code expected} on, so a change that started from older settings
     * never undoes a newer one, and no dispatch grant reads new budgets with an old model.
     */
    @Transactional
    public PersonalAiSettingsDTO update(
            UpdatePersonalAiSettingsRequestDTO request, @Nullable EntityTagPrecondition expected) {
        EntityTagPrecondition.requireExact(expected, tag(settings.lockPersonalSettings(), chosen()));
        PersonalCaps saved = settings.setPersonalBudgets(request.monthlyBudgetUsd(), request.personMonthlyBudgetUsd());
        assign(DataHandlingTier.IN_HOUSE, request.inHouseModelId());
        assign(DataHandlingTier.CLOUD, request.cloudModelId());
        assignments.flush();
        if (!audit.adminAction(new AdminAction.PersonalAiChanged(
                request.inHouseModelId(),
                request.cloudModelId(),
                request.monthlyBudgetUsd(),
                request.personMonthlyBudgetUsd()))) {
            throw new IllegalStateException("The audit event of a personal AI change could not be recorded");
        }
        return view(saved);
    }

    /**
     * Only a model that is new to the tier must be able to answer. One that stopped being able to, after an edit in the
     * catalog, stays chosen, so an admin can still change a budget. The new model's row stays locked until the commit:
     * a delete takes the same lock, so it sees this assignment or this assignment sees the model gone. A foreign key
     * alone takes a lock that the delete's row lock does not wait for.
     */
    private void assign(DataHandlingTier tier, @Nullable Long modelId) {
        PersonalModelAssignment current =
                assignments.findById(PersonalModelAssignment.Key.current(tier)).orElse(null);
        if (modelId == null) {
            if (current != null) assignments.delete(current);
            return;
        }
        if (current != null && modelId.equals(current.getModel().getId())) return;
        LlmModel model = models.findByIdForUpdate(modelId)
                .filter(candidate -> candidate.getVisibility() == ModelVisibility.PUBLIC)
                .orElseThrow(PersonalModelUnusableException::gone);
        DataHandlingTier declared = model.getDataHandlingTier();
        if (declared != tier) throw PersonalModelUnusableException.declaredAs(declared);
        PersonalModelProblem problem = PersonalAdmissionPolicy.problem(PersonalAdmissionPolicy.Slot.of(
                tier, model, prices.findByModelIdAndEffectiveToIsNull(modelId).orElse(null)));
        if (problem != null) throw PersonalModelUnusableException.because(problem);
        if (current == null) assignments.save(new PersonalModelAssignment(tier, model, Instant.now()));
        else current.reassign(model, Instant.now());
    }

    private PersonalAiSettingsDTO view(PersonalCaps instance) {
        Map<DataHandlingTier, Long> chosen = chosen();
        List<LlmModel> offered = models.findAllWithConnection().stream()
                .filter(model -> model.getVisibility() == ModelVisibility.PUBLIC)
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
                instance.shared(),
                instance.account(),
                offered.stream()
                        .map(model -> new PersonalAiSettingsDTO.ModelDTO(
                                model.getId(),
                                model.getDisplayName(),
                                model.getDataHandlingTier(),
                                PersonalAdmissionPolicy.problem(PersonalAdmissionPolicy.Slot.of(
                                        model.getDataHandlingTier(), model, current.get(model.getId())))))
                        .toList(),
                EntityTagPrecondition.format(tag(instance, chosen)));
    }

    private Map<DataHandlingTier, Long> chosen() {
        return assignments.findAllWithModel().stream()
                .collect(Collectors.toMap(
                        PersonalModelAssignment::getTier,
                        slot -> Objects.requireNonNull(slot.getModel().getId())));
    }

    /** The four values themselves: the settings row has other settings, whose changes must not refuse this form. */
    private static String tag(PersonalCaps instance, Map<DataHandlingTier, Long> chosen) {
        return "%s_%s_%s_%s"
                .formatted(
                        chosen.get(DataHandlingTier.IN_HOUSE),
                        chosen.get(DataHandlingTier.CLOUD),
                        plain(instance.shared()),
                        plain(instance.account()));
    }

    /** Without trailing zeros, so a budget has one tag before and after the database sets its scale. */
    private static @Nullable String plain(@Nullable BigDecimal budget) {
        return budget == null ? null : budget.stripTrailingZeros().toPlainString();
    }
}
