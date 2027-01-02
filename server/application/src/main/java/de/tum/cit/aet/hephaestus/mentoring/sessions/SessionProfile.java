package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationAddress;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.AddressedPeople;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.People;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.plans.goals.GoalDTO;
import de.tum.cit.aet.hephaestus.plans.goals.Goals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.StorableText;
import de.tum.cit.aet.hephaestus.profile.ProfileDTO;
import de.tum.cit.aet.hephaestus.profile.Profiles;
import de.tum.cit.aet.hephaestus.profile.preferences.FeedbackPreferenceOnItem;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** The goals and the profile of the person as the Mentor reads them, and the changes that the person asked it for. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SessionProfile {
    private final Goals goals;
    private final Profiles profiles;
    private final AddressedPeople addressed;
    private final Members members;
    private final Clock clock;
    private final ConversationAddress conversation;

    JsonNode read(long workspace, long account) {
        return shape(goals.forSession(workspace, account), profiles.forSession(account))
                .put("app", conversation.of(workspace));
    }

    JsonNode change(long workspace, long account, String key, JsonNode change) {
        switch (text(change, "op")) {
            case "goal" -> {
                var goal = change.path("goal");
                var id = goal.has("id") ? UUID.fromString(text(goal, "id")) : null;
                // A new goal needs words. A changed one keeps its own when the change gives none.
                var words = id == null || goal.has("words") ? text(goal, "words") : null;
                goals.saveFromSession(workspace, account, id, key, words, text(goal, "state"));
            }
            case "preference" -> {
                var preference = change.path("preference");
                var on = preference.path("on");
                boolean always = on.isString() && "always".equals(on.asString());
                var kind = always ? null : text(on, "kind");
                var target = always ? null : text(on, "id");
                if (change.path("remove").asBoolean(false)) profiles.removePreferenceFromSession(account, kind, target);
                else profiles.savePreferenceFromSession(account, kind, target, key, text(preference, "words"));
            }
            // Only the person writes their own note.
            default -> throw new IllegalArgumentException("unsupported");
        }
        return read(workspace, account);
    }

    /**
     * How the people to whom the session of this item writes want feedback. Only the person's own transaction reads
     * their profile, so the caller must have no transaction.
     */
    Map<Long, List<FeedbackPreferenceOnItem>> preferencesOn(long workspace, long item) {
        var found = new TreeMap<Long, List<FeedbackPreferenceOnItem>>();
        for (long account : addressed.on(workspace, item))
            found.put(account, profiles.feedbackPreferencesOn(account, workspace, item));
        return found;
    }

    /**
     * Adds these preferences to what the session sees of its item. The words come from a private profile, so they reach
     * only a model that serves the person's own questions.
     */
    void addPreferences(
            long workspace,
            Map<Long, List<FeedbackPreferenceOnItem>> found,
            DataHandlingTier tier,
            ObjectNode picture) {
        var preferences = JsonNodeFactory.instance.arrayNode();
        found.forEach((account, rows) -> {
            if (rows.isEmpty() || !serves(workspace, account, tier)) return;
            for (var one : rows) {
                var row = preferences.addObject().put("person", People.person(account));
                if (one.practice() != null) row.put("practice", one.practice());
                row.put("words", one.words());
            }
        });
        if (!preferences.isEmpty()) picture.set("preferences", preferences);
    }

    private boolean serves(long workspace, long account, DataHandlingTier tier) {
        var work = new Members.Work(
                workspace, new Members.People(Set.of(account)), ServingUse.PERSONAL_QUESTION, clock.instant());
        return members.mayServe(work) instanceof ServingAnswer.Go(var models) && models.contains(tier);
    }

    private static String text(JsonNode node, String field) {
        var value = node.path(field);
        if (!value.isString() || value.asString().isBlank() || !StorableText.isStorable(value.asString()))
            throw new IllegalArgumentException("invalid");
        return value.asString();
    }

    private static ObjectNode shape(List<GoalDTO> own, ProfileDTO profile) {
        var result = JsonNodeFactory.instance.objectNode();
        var goals = result.putArray("goals");
        for (var goal : own) {
            var row = goals.addObject()
                    .put("id", goal.id().toString())
                    .put("startedBy", lower(goal.startedBy()))
                    .put("state", lower(goal.state()));
            if (goal.words() != null) row.put("words", goal.words());
            var outcome = goal.outcome();
            if (outcome != null) row.put("competency", outcome.name());
        }
        var preferences = result.putArray("preferences");
        for (var one : profile.preferences()) {
            var row = preferences.addObject().put("words", one.words());
            on(one.onKind(), one.onId(), row);
        }
        var note = profile.note();
        if (note != null) result.putObject("note").put("text", note.text()).put("revision", note.revision());
        return result;
    }

    private static void on(@Nullable String kind, @Nullable String id, ObjectNode row) {
        if (kind == null) row.put("on", "always");
        else row.putObject("on").put("kind", kind).put("id", id);
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
