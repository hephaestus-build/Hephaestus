package de.tum.cit.aet.hephaestus.agent.config;

import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.core.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.workspace.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspace.spi.MemberAiPreferences;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceAiAvailability;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceQueries;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

// A chosen AI tier is a ceiling; UNDECLARED serves only members without a choice where choice is optional.
@Service
@RequiredArgsConstructor
public class MemberAiRoutingAdapter implements WorkspaceAiAvailability {
    private final WorkspaceModelAssignmentRepository bindings;
    private final MemberAiPreferences preferences;
    private final LlmModelResolver models;
    private final WorkspaceQueries workspaces;
    private final PersonProcessingSuppression suppression;

    @Transactional(readOnly = true)
    public Optional<WorkspaceModelAssignment> binding(
            long workspaceId, ModelPurpose purpose, @Nullable Long developerId) {
        return route(workspaceId, purpose, developerId);
    }

    /**
     * Whether {@code model} is the workspace's conversation model for team work: the one that its binding without a
     * person routes to. Team work uses only the course-approved model, so a person's own choice of another model may
     * read none of it.
     */
    @Transactional(readOnly = true)
    public boolean isTeamModel(long workspaceId, LlmModelResolver.ConnectionRef model) {
        return teamModel(workspaceId, model);
    }

    /** {@link #isTeamModel(long, LlmModelResolver.ConnectionRef)} of a binding. */
    @Transactional(readOnly = true)
    public boolean isTeamModel(long workspaceId, WorkspaceModelAssignment binding) {
        return teamModel(workspaceId, models.connectionRef(binding));
    }

    // Self-invocation bypasses Spring's transactional proxy, so both public reads share this one comparison.
    private boolean teamModel(long workspaceId, LlmModelResolver.ConnectionRef model) {
        return route(workspaceId, ModelPurpose.CONVERSATION, null)
                .map(models::connectionRef)
                .filter(model::equals)
                .isPresent();
    }

    @Transactional(readOnly = true)
    public Optional<WorkspaceModelAssignment> bindingForPeople(
            long workspaceId, ModelPurpose purpose, List<@Nullable Long> people) {
        return routePeople(workspaceId, purpose, people);
    }

    /**
     * Whether the workspace has a ready model for {@code purpose}, and the AI choice of a person (none made, No AI,
     * or a tier ceiling that no ready model is within) keeps every one of them from the review. It is false when the
     * workspace has no ready model at all, which no person can change, and when a person is under erasure: that
     * person's choice is not the cause, and the claim cancels the job with the erasure reason.
     */
    @Transactional(readOnly = true)
    public boolean choiceExcludesEveryReadyModel(long workspaceId, ModelPurpose purpose, List<@Nullable Long> people) {
        if (people.stream().anyMatch(person -> person != null && suppression.isAccountSuppressed(person))) return false;
        return routePeople(workspaceId, purpose, people).isEmpty()
                && routePeople(workspaceId, purpose, Collections.singletonList(null))
                        .isPresent();
    }

    private Optional<WorkspaceModelAssignment> routePeople(
            long workspaceId, ModelPurpose purpose, List<@Nullable Long> people) {
        if (people.isEmpty())
            throw new IllegalArgumentException("A review must declare its subjects, including nobody");
        var candidates = bindings.findByWorkspaceIdAndPurpose(workspaceId, purpose).stream()
                .filter(this::ready)
                .filter(row -> people.stream()
                        .allMatch(person -> permitsModel(workspaceId, person, models.connectionRef(row))));
        var ordered = candidates
                .sorted(Comparator.comparingInt(row -> switch (row.getDataHandlingTier()) {
                    case IN_HOUSE -> 0;
                    case CLOUD -> 1;
                    case UNDECLARED -> 2;
                }))
                .toList();
        return ordered.isEmpty()
                ? Optional.empty()
                : Optional.of(people.stream().allMatch(Objects::isNull) ? ordered.getFirst() : ordered.getLast());
    }

    // Self-invocation bypasses Spring's transactional proxy; route within the caller's transaction.
    private Optional<WorkspaceModelAssignment> route(
            long workspaceId, ModelPurpose purpose, @Nullable Long developerId) {
        if (developerId == null) {
            if (!preferences.forDeveloper(workspaceId, null).permitsAi()) return Optional.empty();
            return routePeople(workspaceId, purpose, Collections.singletonList(null));
        }
        if (suppression.isAccountSuppressed(developerId)) return Optional.empty();
        var decision = preferences.forDeveloper(workspaceId, developerId);
        if (!decision.permitsAi()) return Optional.empty();
        var choice = decision.choice();
        if (choice == null) {
            return bindings.findByWorkspaceIdAndPurposeAndDataHandlingTier(
                            workspaceId, purpose, DataHandlingTier.UNDECLARED)
                    .filter(this::servesUndeclared);
        }
        return ceiling(choice)
                .flatMap(ceiling -> loosestWithin(bindings.findByWorkspaceIdAndPurpose(workspaceId, purpose), ceiling));
    }

    /**
     * For each purpose and binding tier of the workspace, the members that the binding serves now, named by the
     * tier of their choice: {@code IN_HOUSE} and {@code CLOUD} for the members who chose them, and {@code
     * UNDECLARED} for the members who have not chosen, when the workspace lets them leave the choice open.
     */
    @Transactional(readOnly = true)
    public Map<ModelPurpose, Map<DataHandlingTier, List<DataHandlingTier>>> servedTiers(long workspaceId) {
        var rows = bindings.findByWorkspaceIdWithModels(workspaceId).stream()
                .collect(Collectors.groupingBy(
                        WorkspaceModelAssignment::getPurpose,
                        () -> new EnumMap<>(ModelPurpose.class),
                        Collectors.toList()));
        boolean choiceOptional = choiceOptional(workspaceId);
        var served = new EnumMap<ModelPurpose, Map<DataHandlingTier, List<DataHandlingTier>>>(ModelPurpose.class);
        rows.forEach((purpose, own) -> {
            var bySlot = new EnumMap<DataHandlingTier, List<DataHandlingTier>>(DataHandlingTier.class);
            serving(own, choiceOptional)
                    .forEach((member, binding) -> bySlot.computeIfAbsent(
                                    binding.getDataHandlingTier(), slot -> new ArrayList<>())
                            .add(member));
            served.put(purpose, bySlot);
        });
        return served;
    }

    private boolean choiceOptional(long workspaceId) {
        return !preferences.forDeveloper(workspaceId, null).choiceRequired();
    }

    private Map<DataHandlingTier, WorkspaceModelAssignment> serving(
            List<WorkspaceModelAssignment> rows, boolean choiceOptional) {
        var serving = new EnumMap<DataHandlingTier, WorkspaceModelAssignment>(DataHandlingTier.class);
        for (var choice : List.of(AiChoice.IN_HOUSE_ONLY, AiChoice.CLOUD)) {
            var ceiling = ceiling(choice).orElseThrow();
            loosestWithin(rows, ceiling).ifPresent(binding -> serving.put(ceiling, binding));
        }
        if (choiceOptional) {
            rows.stream()
                    .filter(binding -> binding.getDataHandlingTier() == DataHandlingTier.UNDECLARED)
                    .filter(this::servesUndeclared)
                    .findFirst()
                    .ifPresent(binding -> serving.put(DataHandlingTier.UNDECLARED, binding));
        }
        return serving;
    }

    @Transactional(readOnly = true)
    public boolean allows(long workspaceId, @Nullable Long developerId, LlmModelResolver.ConnectionRef model) {
        return permitsModel(workspaceId, developerId, model);
    }

    private boolean permitsModel(long workspaceId, @Nullable Long developerId, LlmModelResolver.ConnectionRef model) {
        if (developerId != null && suppression.isAccountSuppressed(developerId)) return false;
        if (model.workspaceId() == null || model.workspaceId() != workspaceId) return false;
        if (developerId == null) return models.dataHandlingTier(model).isPresent();
        var decision = preferences.forDeveloper(workspaceId, developerId);
        if (!decision.permitsAi()) return false;
        var tier = models.dataHandlingTier(model);
        var choice = decision.choice();
        if (choice == null)
            return tier.filter(DataHandlingTier.UNDECLARED::equals).isPresent();
        return ceiling(choice)
                .map(ceiling ->
                        tier.filter(current -> current.isWithin(ceiling)).isPresent())
                .orElse(false);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Option> options(long workspaceId) {
        var workspace = workspaces.findById(workspaceId).orElseThrow();
        // Reviews that are off have no rows worth loading; each purpose is loaded once and shared by both
        // choices.
        var reviewRows = rowsIfEnabled(
                workspaceId, ModelPurpose.PRACTICE_REVIEW, workspace.features().practicesEnabled());
        var conversationRows = bindings.findByWorkspaceIdAndPurpose(workspaceId, ModelPurpose.CONVERSATION);
        var choices = List.of(AiChoice.IN_HOUSE_ONLY, AiChoice.CLOUD);
        var options = new ArrayList<Option>();
        for (var choice : choices) {
            var review = ceiling(choice).flatMap(ceiling -> loosestWithin(reviewRows, ceiling));
            var conversation = ceiling(choice).flatMap(ceiling -> loosestWithin(conversationRows, ceiling));
            var models = Stream.concat(review.stream(), conversation.stream())
                    .map(MemberAiRoutingAdapter::model)
                    .flatMap(Optional::stream)
                    .distinct()
                    .toList();
            options.add(new Option(choice, review.isPresent(), conversation.isPresent(), models));
        }
        return List.copyOf(options);
    }

    /** The ready binding's model declarations; the connection URL stays on the server. */
    private static Optional<WorkspaceAiAvailability.Model> model(WorkspaceModelAssignment binding) {
        var instance = binding.getInstanceModel();
        if (instance != null) {
            return Optional.of(new WorkspaceAiAvailability.Model(
                    instance.getDisplayName(),
                    instance.getBrand(),
                    instance.getConnection().getConnectionPlatform(),
                    instance.getDataHandlingTier()));
        }
        var own = binding.getWorkspaceModel();
        if (own != null) {
            return Optional.of(new WorkspaceAiAvailability.Model(
                    own.getDisplayName(),
                    own.getBrand(),
                    own.getConnection().getConnectionPlatform(),
                    own.getDataHandlingTier()));
        }
        return Optional.empty();
    }

    private List<WorkspaceModelAssignment> rowsIfEnabled(
            long workspaceId, ModelPurpose purpose, @Nullable Boolean featureEnabled) {
        return Boolean.TRUE.equals(featureEnabled)
                ? bindings.findByWorkspaceIdAndPurpose(workspaceId, purpose)
                : List.of();
    }

    private Optional<WorkspaceModelAssignment> loosestWithin(
            List<WorkspaceModelAssignment> rows, DataHandlingTier ceiling) {
        return rows.stream()
                .filter(binding -> binding.getDataHandlingTier().isWithin(ceiling))
                .filter(this::ready)
                .max(Comparator.comparing(WorkspaceModelAssignment::getDataHandlingTier));
    }

    private boolean ready(WorkspaceModelAssignment binding) {
        return binding.isEnabled() && models.isAvailable(binding);
    }

    private boolean servesUndeclared(WorkspaceModelAssignment binding) {
        return ready(binding) && currentTier(binding) == DataHandlingTier.UNDECLARED;
    }

    private static DataHandlingTier currentTier(WorkspaceModelAssignment binding) {
        var instance = binding.getInstanceModel();
        if (instance != null) return instance.getDataHandlingTier();
        var own = binding.getWorkspaceModel();
        return own != null ? own.getDataHandlingTier() : DataHandlingTier.UNDECLARED;
    }

    private static Optional<DataHandlingTier> ceiling(AiChoice choice) {
        return switch (choice) {
            case NO_AI -> Optional.empty();
            case IN_HOUSE_ONLY -> Optional.of(DataHandlingTier.IN_HOUSE);
            case CLOUD -> Optional.of(DataHandlingTier.CLOUD);
        };
    }
}
