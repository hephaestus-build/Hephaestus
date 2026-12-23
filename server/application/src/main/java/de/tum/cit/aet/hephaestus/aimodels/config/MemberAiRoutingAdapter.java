package de.tum.cit.aet.hephaestus.aimodels.config;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiPreferences;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceAiAvailability;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Which model serves whom. A practice review job of a team workspace is authorized by the workspace: it runs on the
 * workspace's assignment, and of a person only erasure and No AI keep their work from it. The mentor's work on such a
 * review follows the same rule. Everything else is a person's own scope, where their AI choice is a ceiling and a
 * missing choice serves nothing: their conversations and the reviews of a personal workspace.
 */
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

    /** Whether any assignment of the workspace for this purpose is ready, whoever it may serve. */
    @Transactional(readOnly = true)
    public boolean hasReadyModel(long workspaceId, ModelPurpose purpose) {
        return bindings.findByWorkspaceIdAndPurpose(workspaceId, purpose).stream()
                .anyMatch(this::ready);
    }

    /**
     * Whether a person's choice rules out every ready assignment that could serve this purpose. Only No AI stops a
     * team review. For a conversation or personal review, a missing choice or a tier ceiling can also stop the call.
     * Erasure and the absence of a usable assignment are separate reasons.
     */
    @Transactional(readOnly = true)
    public boolean choiceExcludesEveryReadyModel(long workspaceId, ModelPurpose purpose, List<@Nullable Long> people) {
        if (people.stream().anyMatch(person -> person != null && suppression.isAccountSuppressed(person))) return false;
        if (routePeople(workspaceId, purpose, people).isPresent()) return false;
        // A choice can enable Ask only if a personal ceiling reaches an assignment.
        if (purpose == ModelPurpose.CONVERSATION)
            return loosestWithin(bindings.findByWorkspaceIdAndPurpose(workspaceId, purpose), DataHandlingTier.CLOUD)
                    .isPresent();
        return routePeople(workspaceId, purpose, Collections.singletonList(null))
                .isPresent();
    }

    private Optional<WorkspaceModelAssignment> routePeople(
            long workspaceId, ModelPurpose purpose, List<@Nullable Long> people) {
        if (people.isEmpty())
            throw new IllegalArgumentException("A review must declare its subjects, including nobody");
        boolean institutional = institutional(workspaceId, purpose);
        boolean noPerson = people.stream().allMatch(Objects::isNull);
        // The conversation assignment without a person identifies the team model, even if Ask cannot use it.
        boolean teamModel = noPerson && purpose == ModelPurpose.CONVERSATION;
        var candidates = bindings.findByWorkspaceIdAndPurpose(workspaceId, purpose).stream()
                .filter(row ->
                        institutional || teamModel || row.getDataHandlingTier().isWithin(DataHandlingTier.CLOUD))
                .filter(this::ready)
                .filter(row -> people.stream()
                        .allMatch(
                                person -> permitsModel(workspaceId, person, models.connectionRef(row), institutional)));
        var ordered = candidates
                .sorted(Comparator.comparingInt(row -> switch (row.getDataHandlingTier()) {
                    case IN_HOUSE -> 0;
                    case CLOUD -> 1;
                    case UNDECLARED -> 2;
                }))
                .toList();
        // The workspace's own assignment serves every member. Within people's ceilings, the loosest one serves them.
        return ordered.isEmpty()
                ? Optional.empty()
                : Optional.of(institutional || noPerson ? ordered.getFirst() : ordered.getLast());
    }

    private boolean institutional(long workspaceId, ModelPurpose purpose) {
        return purpose == ModelPurpose.PRACTICE_REVIEW
                && workspaces
                        .findById(workspaceId)
                        .filter(workspace -> workspace.context().kind() == WorkspaceKind.TEAM)
                        .isPresent();
    }

    // Self-invocation bypasses Spring's transactional proxy; route within the caller's transaction.
    private Optional<WorkspaceModelAssignment> route(
            long workspaceId, ModelPurpose purpose, @Nullable Long developerId) {
        if (developerId == null) return routePeople(workspaceId, purpose, Collections.singletonList(null));
        if (suppression.isAccountSuppressed(developerId)) return Optional.empty();
        return Optional.ofNullable(preferences.forDeveloper(developerId).choice())
                .flatMap(MemberAiRoutingAdapter::ceiling)
                .flatMap(ceiling -> loosestWithin(bindings.findByWorkspaceIdAndPurpose(workspaceId, purpose), ceiling));
    }

    /**
     * For each purpose and assignment tier of the workspace, the members that the assignment serves now, named by the
     * tier of their choice. A team workspace's practice reviews run on one assignment for every member, with or without
     * a choice. Elsewhere {@code IN_HOUSE} and {@code CLOUD} name the members who chose them, and a member without a
     * choice is not served.
     */
    @Transactional(readOnly = true)
    public Map<ModelPurpose, Map<DataHandlingTier, List<DataHandlingTier>>> servedTiers(long workspaceId) {
        var rows = bindings.findByWorkspaceIdWithModels(workspaceId).stream()
                .collect(Collectors.groupingBy(
                        WorkspaceModelAssignment::getPurpose,
                        () -> new EnumMap<>(ModelPurpose.class),
                        Collectors.toList()));
        var served = new EnumMap<ModelPurpose, Map<DataHandlingTier, List<DataHandlingTier>>>(ModelPurpose.class);
        rows.forEach((purpose, own) -> {
            var bySlot = new EnumMap<DataHandlingTier, List<DataHandlingTier>>(DataHandlingTier.class);
            if (institutional(workspaceId, purpose)) {
                routePeople(workspaceId, purpose, Collections.singletonList(null))
                        .ifPresent(binding ->
                                bySlot.put(binding.getDataHandlingTier(), List.of(DataHandlingTier.values())));
            } else {
                for (var ceiling : List.of(DataHandlingTier.IN_HOUSE, DataHandlingTier.CLOUD))
                    loosestWithin(own, ceiling)
                            .ifPresent(binding -> bySlot.computeIfAbsent(
                                            binding.getDataHandlingTier(), slot -> new ArrayList<>())
                                    .add(ceiling));
            }
            served.put(purpose, bySlot);
        });
        return served;
    }

    /** Whether {@code model} is within the person's own scope: their conversation. */
    @Transactional(readOnly = true)
    public boolean allows(long workspaceId, @Nullable Long developerId, LlmModelResolver.ConnectionRef model) {
        return permitsModel(workspaceId, developerId, model, false);
    }

    /** Whether a practice review job, or the mentor's work on its review, may put the person's work on {@code model}. */
    @Transactional(readOnly = true)
    public boolean allowsInReview(long workspaceId, @Nullable Long developerId, LlmModelResolver.ConnectionRef model) {
        return permitsModel(workspaceId, developerId, model, institutional(workspaceId, ModelPurpose.PRACTICE_REVIEW));
    }

    private boolean permitsModel(
            long workspaceId, @Nullable Long developerId, LlmModelResolver.ConnectionRef model, boolean institutional) {
        if (developerId != null && suppression.isAccountSuppressed(developerId)) return false;
        if (model.workspaceId() == null || model.workspaceId() != workspaceId) return false;
        if (developerId == null) return models.dataHandlingTier(model).isPresent();
        var choice = preferences.forDeveloper(developerId).choice();
        if (choice == AiChoice.NO_AI) return false;
        if (institutional) return models.dataHandlingTier(model).isPresent();
        if (choice == null) return false;
        var tier = models.dataHandlingTier(model);
        return ceiling(choice)
                .map(ceiling ->
                        tier.filter(current -> current.isWithin(ceiling)).isPresent())
                .orElse(false);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Option> options(long workspaceId) {
        var workspace = workspaces.findById(workspaceId).orElseThrow();
        // Onboarding is a team workspace's page: reviews there run on the workspace's model whatever the choice is, so
        // the choice only names the models that answer the person's own questions.
        boolean reviewsReady = Boolean.TRUE.equals(workspace.features().practicesEnabled())
                && routePeople(workspaceId, ModelPurpose.PRACTICE_REVIEW, Collections.singletonList(null))
                        .isPresent();
        var conversationRows = bindings.findByWorkspaceIdAndPurpose(workspaceId, ModelPurpose.CONVERSATION);
        var choices = List.of(AiChoice.IN_HOUSE_ONLY, AiChoice.CLOUD);
        var options = new ArrayList<Option>();
        for (var choice : choices) {
            var conversation = ceiling(choice).flatMap(ceiling -> loosestWithin(conversationRows, ceiling));
            var models =
                    conversation.flatMap(MemberAiRoutingAdapter::model).stream().toList();
            options.add(new Option(choice, reviewsReady, conversation.isPresent(), models));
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

    private static Optional<DataHandlingTier> ceiling(AiChoice choice) {
        return switch (choice) {
            case NO_AI -> Optional.empty();
            case IN_HOUSE_ONLY -> Optional.of(DataHandlingTier.IN_HOUSE);
            case CLOUD -> Optional.of(DataHandlingTier.CLOUD);
        };
    }
}
