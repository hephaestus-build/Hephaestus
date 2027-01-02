package de.tum.cit.aet.hephaestus.ai.models.config;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelResolver;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AiModelScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberAiPreferences;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceAiAvailability;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Which model serves whom. A practice review job of a team workspace is authorized by the workspace: it runs on the
 * workspace's assignment, also for a person without a choice. Erasure and No AI keep a person's work from it, and
 * In-house keeps their work from a model that is not declared In-house. The mentor's work on such a review follows the
 * same rule. Everything else is a person's own scope, where their AI choice is a ceiling and a missing choice serves
 * nothing: their conversations, the board reviews that they ask for and the reviews of a personal workspace. {@link
 * AiModelScope} owns which kinds of model each scope allows.
 */
@Service
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class MemberAiRoutingAdapter implements WorkspaceAiAvailability {
    private final WorkspaceModelAssignmentRepository bindings;
    private final MemberAiPreferences preferences;
    private final LlmModelResolver models;
    private final WorkspaceQueries workspaces;
    private final Removals removals;
    private final OwnerScope owners;

    @Transactional(readOnly = true)
    public Optional<WorkspaceModelAssignment> binding(
            long workspaceId, ModelPurpose purpose, @Nullable Long developerId) {
        owners.keepWorkspaceJob(workspaceId);
        return route(workspaceId, purpose, developerId);
    }

    /**
     * Whether {@code model} is the workspace's conversation model for shared work: the one that its binding without a
     * person routes to. Shared work, such as a board, uses only the course-approved model, so a person's own choice of another model may
     * read none of it.
     */
    @Transactional(readOnly = true)
    public boolean isSharedWorkModel(long workspaceId, LlmModelResolver.ConnectionRef model) {
        owners.keepWorkspaceJob(workspaceId);
        return sharedWorkModel(workspaceId, model);
    }

    /** {@link #isSharedWorkModel(long, LlmModelResolver.ConnectionRef)} of a binding. */
    @Transactional(readOnly = true)
    public boolean isSharedWorkModel(long workspaceId, WorkspaceModelAssignment binding) {
        owners.keepWorkspaceJob(workspaceId);
        return sharedWorkModel(workspaceId, models.connectionRef(binding));
    }

    // Self-invocation bypasses Spring's transactional proxy, so both public reads share this one comparison.
    private boolean sharedWorkModel(long workspaceId, LlmModelResolver.ConnectionRef model) {
        return route(workspaceId, ModelPurpose.CONVERSATION, null)
                .map(models::connectionRef)
                .filter(model::equals)
                .isPresent();
    }

    @Transactional(readOnly = true)
    public Optional<WorkspaceModelAssignment> bindingForPeople(
            long workspaceId, ModelPurpose purpose, List<@Nullable Long> people) {
        owners.keepWorkspaceJob(workspaceId);
        return routePeople(workspaceId, purpose, people);
    }

    /** Whether any assignment of the workspace for this purpose is ready, whoever it may serve. */
    @Transactional(readOnly = true)
    public boolean hasReadyModel(long workspaceId, ModelPurpose purpose) {
        owners.keepWorkspaceJob(workspaceId);
        return bindings.findByWorkspaceIdAndPurpose(workspaceId, purpose).stream()
                .anyMatch(this::ready);
    }

    /**
     * Whether a person's choice rules out every ready assignment that could serve this purpose. No AI stops a team
     * review, and In-house stops one that has no ready In-house assignment. For a team review, such a choice is also the
     * cause if nothing is ready and no assignment is within it. A workspace without an In-house assignment thus gives the
     * same answer for both choices at any time. For a conversation or personal review, a missing choice can also stop the
     * call. Erasure is a separate reason, and so is the absence of a usable assignment.
     */
    @Transactional(readOnly = true)
    public boolean choiceExcludesEveryReadyModel(long workspaceId, ModelPurpose purpose, List<@Nullable Long> people) {
        owners.keepWorkspaceJob(workspaceId);
        var named = people.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        if (!removals.removedAccounts(named).isEmpty()) return false;
        if (routePeople(workspaceId, purpose, people).isPresent()) return false;
        if (scope(workspaceId, purpose) == AiModelScope.TEAM_REVIEW) {
            var assigned = bindings.findByWorkspaceIdAndPurpose(workspaceId, purpose);
            return people.stream().anyMatch(person -> person != null && limitsTeamReview(person, assigned));
        }
        // A choice can enable Ask only if a personal ceiling reaches an assignment.
        if (purpose == ModelPurpose.CONVERSATION)
            return loosestOf(
                            bindings.findByWorkspaceIdAndPurpose(workspaceId, purpose),
                            AiModelScope.PERSON.models(AiChoice.CLOUD))
                    .isPresent();
        return routePeople(workspaceId, purpose, Collections.singletonList(null))
                .isPresent();
    }

    private boolean limitsTeamReview(long accountId, List<WorkspaceModelAssignment> assigned) {
        var allowed = AiModelScope.TEAM_REVIEW.models(
                preferences.forDeveloper(accountId).choice());
        if (allowed.containsAll(AiModelScope.TEAM_REVIEW.modelsForNobody())) return false;
        // Another person gets a review now, or no assignment is within the choice, ready or not.
        return assigned.stream().anyMatch(this::ready)
                || assigned.stream().noneMatch(row -> allowed.contains(row.getDataHandlingTier()));
    }

    private Optional<WorkspaceModelAssignment> routePeople(
            long workspaceId, ModelPurpose purpose, List<@Nullable Long> people) {
        if (people.isEmpty())
            throw new IllegalArgumentException("A review must declare its subjects, including nobody");
        var scope = scope(workspaceId, purpose);
        boolean noPerson = people.stream().allMatch(Objects::isNull);
        // The conversation assignment without a person identifies the model for shared work, even if Ask cannot use it.
        boolean sharedWorkModel = noPerson && purpose == ModelPurpose.CONVERSATION;
        var candidates = bindings.findByWorkspaceIdAndPurpose(workspaceId, purpose).stream()
                .filter(row -> sharedWorkModel || scope.modelsForNobody().contains(row.getDataHandlingTier()))
                .filter(this::ready)
                .filter(row -> people.stream().allMatch(person -> permitsAssignment(workspaceId, person, row, scope)));
        var ordered = candidates
                .sorted(Comparator.comparingInt(row -> switch (row.getDataHandlingTier()) {
                    case IN_HOUSE -> 0;
                    case CLOUD -> 1;
                    case UNDECLARED -> 2;
                }))
                .toList();
        // A team review takes the strictest assignment, whoever it is about. Within people's own scope, the loosest one
        // that their ceilings allow serves them.
        return ordered.isEmpty()
                ? Optional.empty()
                : Optional.of(scope == AiModelScope.TEAM_REVIEW || noPerson ? ordered.getFirst() : ordered.getLast());
    }

    private AiModelScope scope(long workspaceId, ModelPurpose purpose) {
        return switch (purpose) {
            case PRACTICE_REVIEW -> reviewScope(workspaceId);
            case CONVERSATION -> AiModelScope.PERSON;
        };
    }

    private AiModelScope reviewScope(long workspaceId) {
        // A workspace that is gone decides nothing, so the person's choice is the ceiling.
        var kind = workspaces
                .findById(workspaceId)
                .map(workspace -> workspace.context().kind())
                .orElse(WorkspaceKind.PERSONAL);
        return ServingUse.REVIEW.scope(kind);
    }

    // Self-invocation bypasses Spring's transactional proxy; route within the caller's transaction.
    private Optional<WorkspaceModelAssignment> route(
            long workspaceId, ModelPurpose purpose, @Nullable Long developerId) {
        if (developerId == null) return routePeople(workspaceId, purpose, Collections.singletonList(null));
        if (removals.removedAccounts(Set.of(developerId)).contains(developerId)) return Optional.empty();
        var allowed =
                AiModelScope.PERSON.models(preferences.forDeveloper(developerId).choice());
        if (allowed.isEmpty()) return Optional.empty();
        return loosestOf(bindings.findByWorkspaceIdAndPurpose(workspaceId, purpose), allowed);
    }

    /**
     * For each purpose and assignment tier of the workspace, the members that the assignment serves now, named by the
     * tier of their choice; {@code UNDECLARED} names the members without a choice. A team workspace's practice reviews
     * run on one assignment. It serves the members who chose {@code IN_HOUSE} only if it is an In-house one. Elsewhere a
     * member without a choice is not served.
     */
    @Transactional(readOnly = true)
    public Map<ModelPurpose, Map<DataHandlingTier, List<DataHandlingTier>>> servedTiers(long workspaceId) {
        owners.keepWorkspaceJob(workspaceId);
        var rows = bindings.findByWorkspaceIdWithModels(workspaceId).stream()
                .collect(Collectors.groupingBy(
                        WorkspaceModelAssignment::getPurpose,
                        () -> new EnumMap<>(ModelPurpose.class),
                        Collectors.toList()));
        var served = new EnumMap<ModelPurpose, Map<DataHandlingTier, List<DataHandlingTier>>>(ModelPurpose.class);
        rows.forEach((purpose, own) -> {
            var bySlot = new EnumMap<DataHandlingTier, List<DataHandlingTier>>(DataHandlingTier.class);
            if (scope(workspaceId, purpose) == AiModelScope.TEAM_REVIEW) {
                routePeople(workspaceId, purpose, Collections.singletonList(null))
                        .map(WorkspaceModelAssignment::getDataHandlingTier)
                        .ifPresent(slot -> bySlot.put(slot, servedByTeamReview(slot)));
            } else {
                for (var choice : List.of(AiChoice.IN_HOUSE_ONLY, AiChoice.CLOUD)) {
                    var allowed = AiModelScope.PERSON.models(choice);
                    loosestOf(own, allowed)
                            .ifPresent(binding -> bySlot.computeIfAbsent(
                                            binding.getDataHandlingTier(), slot -> new ArrayList<>())
                                    .add(Collections.max(allowed)));
                }
            }
            served.put(purpose, bySlot);
        });
        return served;
    }

    /** The members whose work a team's review assignment in {@code slot} may read, named as {@link #servedTiers} does. */
    private static List<DataHandlingTier> servedByTeamReview(DataHandlingTier slot) {
        var served = new ArrayList<DataHandlingTier>();
        if (AiModelScope.TEAM_REVIEW.models(AiChoice.IN_HOUSE_ONLY).contains(slot))
            served.add(DataHandlingTier.IN_HOUSE);
        if (AiModelScope.TEAM_REVIEW.models(AiChoice.CLOUD).contains(slot)) served.add(DataHandlingTier.CLOUD);
        if (AiModelScope.TEAM_REVIEW.models(null).contains(slot)) served.add(DataHandlingTier.UNDECLARED);
        return List.copyOf(served);
    }

    /** Whether {@code model} is within the person's own scope: their conversation or board review. */
    @Transactional(readOnly = true)
    public boolean allows(long workspaceId, @Nullable Long developerId, LlmModelResolver.ConnectionRef model) {
        owners.keepWorkspaceJob(workspaceId);
        return permitsModel(workspaceId, developerId, model, AiModelScope.PERSON);
    }

    /** Whether a practice review job, or the mentor's work on its review, may put the person's work on {@code model}. */
    @Transactional(readOnly = true)
    public boolean allowsInReview(long workspaceId, @Nullable Long developerId, LlmModelResolver.ConnectionRef model) {
        owners.keepWorkspaceJob(workspaceId);
        return permitsModel(workspaceId, developerId, model, reviewScope(workspaceId));
    }

    /**
     * The choice must allow the slot of the assignment and its model. {@link #servedTiers} and {@link #options} report
     * the slot, and the slot for undeclared models can hold a model that was declared In-house later.
     */
    private boolean permitsAssignment(
            long workspaceId, @Nullable Long developerId, WorkspaceModelAssignment row, AiModelScope scope) {
        if (!permitsModel(workspaceId, developerId, models.connectionRef(row), scope)) return false;
        return developerId == null
                || scope.models(preferences.forDeveloper(developerId).choice()).contains(row.getDataHandlingTier());
    }

    private boolean permitsModel(
            long workspaceId, @Nullable Long developerId, LlmModelResolver.ConnectionRef model, AiModelScope scope) {
        if (developerId != null && removals.removedAccounts(Set.of(developerId)).contains(developerId)) return false;
        if (model.workspaceId() == null || model.workspaceId() != workspaceId) return false;
        // Routing chose the kind of a model that serves no person.
        if (developerId == null) return models.dataHandlingTier(model).isPresent();
        var allowed = scope.models(preferences.forDeveloper(developerId).choice());
        if (allowed.isEmpty()) return false;
        return models.dataHandlingTier(model).filter(allowed::contains).isPresent();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Option> options(long workspaceId) {
        owners.keepWorkspaceJob(workspaceId);
        var workspace = workspaces.findById(workspaceId).orElseThrow();
        // Onboarding is a team workspace's page: one assignment runs its reviews, and In-house accepts only an In-house
        // one. The named models are those that answer the person's own questions.
        Optional<DataHandlingTier> reviewTier =
                Boolean.TRUE.equals(workspace.features().practicesEnabled())
                        ? routePeople(workspaceId, ModelPurpose.PRACTICE_REVIEW, Collections.singletonList(null))
                                .map(WorkspaceModelAssignment::getDataHandlingTier)
                        : Optional.empty();
        var conversationRows = bindings.findByWorkspaceIdAndPurpose(workspaceId, ModelPurpose.CONVERSATION);
        var choices = List.of(AiChoice.IN_HOUSE_ONLY, AiChoice.CLOUD);
        var options = new ArrayList<Option>();
        for (var choice : choices) {
            var conversation = loosestOf(conversationRows, AiModelScope.PERSON.models(choice));
            var models =
                    conversation.flatMap(MemberAiRoutingAdapter::model).stream().toList();
            boolean reviewsReady = reviewTier
                    .filter(AiModelScope.TEAM_REVIEW.models(choice)::contains)
                    .isPresent();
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

    private Optional<WorkspaceModelAssignment> loosestOf(
            List<WorkspaceModelAssignment> rows, Set<DataHandlingTier> allowed) {
        return rows.stream()
                .filter(binding -> allowed.contains(binding.getDataHandlingTier()))
                .filter(this::ready)
                .max(Comparator.comparing(WorkspaceModelAssignment::getDataHandlingTier));
    }

    private boolean ready(WorkspaceModelAssignment binding) {
        return binding.isEnabled() && models.isAvailable(binding);
    }
}
