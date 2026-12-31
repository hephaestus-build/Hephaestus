package de.tum.cit.aet.hephaestus.mentoring.runtime;

import de.tum.cit.aet.hephaestus.mentoring.memory.MentorProfileDTO;
import de.tum.cit.aet.hephaestus.mentoring.memory.MentorProfiles;
import de.tum.cit.aet.hephaestus.platform.persistence.StorableText;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** The person's profile as their Mentor reads it, and the changes that the person asked the Mentor for. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SessionProfile {
    private final MentorProfiles profiles;

    JsonNode read(long account) {
        return shape(profiles.forSession(account));
    }

    JsonNode change(long account, String key, JsonNode change) {
        switch (text(change, "op")) {
            case "goal" -> {
                var goal = change.path("goal");
                var id = goal.has("id") ? UUID.fromString(text(goal, "id")) : null;
                profiles.mentorSetsGoal(account, id, key, text(goal, "words"), text(goal, "state"));
            }
            case "preference" -> {
                var preference = change.path("preference");
                var on = preference.path("on");
                boolean always = on.isString() && "always".equals(on.asString());
                var kind = always ? null : text(on, "kind");
                var target = always ? null : text(on, "id");
                if (change.path("remove").asBoolean(false)) profiles.mentorRemovesPreference(account, kind, target);
                else profiles.mentorSetsPreference(account, kind, target, key, text(preference, "words"));
            }
            // Only the person writes their own note.
            default -> throw new IllegalArgumentException("unsupported");
        }
        return read(account);
    }

    private static String text(JsonNode node, String field) {
        var value = node.path(field);
        if (!value.isString() || value.asString().isBlank() || !StorableText.isStorable(value.asString()))
            throw new IllegalArgumentException("invalid");
        return value.asString();
    }

    private static JsonNode shape(MentorProfileDTO profile) {
        var result = JsonNodeFactory.instance.objectNode();
        var goals = result.putArray("goals");
        for (var goal : profile.goals())
            goals.addObject()
                    .put("id", goal.id().toString())
                    .put("words", goal.words())
                    .put("startedBy", lower(goal.startedBy()))
                    .put("state", lower(goal.state()));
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
