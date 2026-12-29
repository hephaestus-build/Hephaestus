package de.tum.cit.aet.hephaestus.practices.practice.mcp;

import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeChanges;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.practices.practice.StalePracticesException;
import de.tum.cit.aet.hephaestus.practices.practice.dto.PracticeConflictDTO;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.version.Publication.Expectation;
import de.tum.cit.aet.hephaestus.practices.version.Publication.TestState;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** What the tools that publish and use practice versions take and return. */
public final class McpPracticeChanges {
    /** The most digits that every version ID can have and still be a {@code long}. */
    static final String VERSION_ID = "^[1-9][0-9]{0,17}$";

    private static final int MAX_TARGETS = 100;

    private static final String TARGET_FIELDS = """
            "practiceSlug": {"type": "string", "pattern": "^[a-z0-9][a-z0-9-]{0,63}$"},
                 "expectedVersionId": {"type": "string", "pattern": "%1$s",
                   "description": "The practice's current version, as get_practice or list_practice_proposals returned it. For a draft practice it is versionId itself. If the practice changed since, nothing is written"},
                 "versionId": {"type": "string", "pattern": "%1$s", "description": "%2$s"}""";

    static final String PUBLISH_INPUT = """
            {"type": "object", "required": ["targets"], "additionalProperties": false,
             "properties": {
               "confirmNotTested": {"type": "boolean", "description": "True only when the admin said to publish exactly these versions without a trial. Never decide it yourself"},
               "targets": {"type": "array", "minItems": 1, "maxItems": %d,
               "description": "The versions to publish, one for each practice. All are published, or none",
               "items": {"type": "object", "additionalProperties": false,
                 "required": ["practiceSlug", "expectedVersionId", "versionId"],
                 "properties": {
                 %s,
                 "expectation": {"type": "string", "enum": [%s],
                   "description": "Whether the practice still expects the same from the work as the version in use. Required when what Hephaestus checks changed. SAME: earlier and new results count together. NEW: they do not. If the admin is unsure, it is NEW. Ask the admin, and do not decide it yourself"},
                 "reason": {"type": "string", "description": "The admin's reason for the expectation, at most 1,000 characters. Required with it. Do not quote anyone's work"}}}}}}
            """.formatted(
                    MAX_TARGETS,
                    TARGET_FIELDS.formatted(
                            VERSION_ID,
                            "The version to publish: versionId of save_practice_draft, create_practice or list_practice_proposals, or proposedVersionId of update_practice"),
                    codes(Expectation.values()));

    static final String PUBLISH_OUTPUT = """
            {"type": "object", "required": ["practices"], "additionalProperties": false,
             "properties": {"practices": {"type": "array", "items": {
               "type": "object", "additionalProperties": false,
               "required": ["practiceSlug", "versionId", "versionNumber", "inUse", "testState", "expectation"],
               "properties": {
                 "practiceSlug": {"type": "string"},
                 "versionId": {"type": "string", "description": "Pass it to use_practice_version"},
                 "versionNumber": {"type": "integer"},
                 "inUse": {"type": "boolean", "description": "Whether new reviews already use this version. Publishing does not change it"},
                 "testState": {"type": "string", "enum": [%s],
                   "description": "TESTED: a trial of what this version checks gave an answer. NOT_TESTED: it was published without one. NOT_NEEDED: the check comes from the catalog unchanged, or the version changed nothing that Hephaestus checks"},
                 "expectation": {"type": ["string", "null"], "description": "The stored answer, SAME or NEW. It differs from the call when the version was published before. Null when no answer is stored"}}}}}}
            """.formatted(codes(TestState.values()));

    static final String USE_INPUT = """
            {"type": "object", "required": ["targets"], "additionalProperties": false,
             "properties": {"targets": {"type": "array", "minItems": 1, "maxItems": %d,
               "description": "The versions to use, one for each practice. All practices change, or none",
               "items": {"type": "object", "additionalProperties": false,
                 "required": ["practiceSlug", "expectedVersionId", "versionId"],
                 "properties": {
                 %s}}}}}
            """.formatted(
                    MAX_TARGETS,
                    TARGET_FIELDS.formatted(VERSION_ID, "A published version, or one that this practice used before"));

    static final String USE_OUTPUT = """
            {"type": "object", "required": ["practices"], "additionalProperties": false,
             "properties": {"practices": {"type": "array", "items": {
               "type": "object", "additionalProperties": false,
               "required": ["practiceSlug", "state", "versionId", "versionNumber", "feedbackMode"],
               "properties": {
                 "practiceSlug": {"type": "string"},
                 "state": {"type": "string", "enum": [%s], "description": "STOPPED: an admin stopped the practice, so no review uses it until set_practice_state resumes it"},
                 "versionId": {"type": "string", "description": "The version in use now"},
                 "versionNumber": {"type": "integer"},
                 "feedbackMode": {"type": ["string", "null"], "description": "The practice's own feedback mode. OFF after its first use. Null when it inherits the mode of its group or of the workspace"}}}}}}
            """.formatted(codes(PracticeState.ACTIVE, PracticeState.STOPPED));

    private McpPracticeChanges() {}

    /**
     * Runs a change. The conflict that a client gets names the versions only: who saved a version and what is in it
     * needs a read, which the scope to publish does not include, and a person's name is never for a client (ADR 0110).
     */
    public static <T> T withoutContentOfConflicts(Supplier<T> change) {
        try {
            return change.get();
        } catch (StalePracticesException stale) {
            var refused = new ResponseStatusException(HttpStatus.CONFLICT, stale.getMessage(), stale);
            refused.getBody().setType(ProblemType.PRACTICE_VERSION_CHANGED.uri());
            refused.getBody().setTitle("Practice version changed");
            refused.getBody()
                    .setProperty(
                            "conflicts",
                            stale.conflicts().stream()
                                    .map(PracticeConflictDTO::versionsOnly)
                                    .toList());
            throw refused;
        }
    }

    /** The targets of a call that the input schema let through. */
    static List<PracticeChanges.Answered> answered(Map<String, Object> arguments) {
        return targets(arguments).stream()
                .map(row -> new PracticeChanges.Answered(
                        target(row),
                        row.get("expectation") instanceof String answer ? Expectation.valueOf(answer) : null,
                        row.get("reason") instanceof String reason ? reason : null))
                .toList();
    }

    static List<PracticeChanges.Target> chosen(Map<String, Object> arguments) {
        return targets(arguments).stream().map(McpPracticeChanges::target).toList();
    }

    private static List<Map<?, ?>> targets(Map<String, Object> arguments) {
        return ((List<?>) Objects.requireNonNull(arguments.get("targets")))
                .stream().<Map<?, ?>>map(row -> (Map<?, ?>) row).toList();
    }

    private static PracticeChanges.Target target(Map<?, ?> row) {
        return new PracticeChanges.Target(
                String.valueOf(row.get("practiceSlug")),
                Long.parseLong(String.valueOf(row.get("expectedVersionId"))),
                Long.parseLong(String.valueOf(row.get("versionId"))));
    }

    private static String codes(Enum<?>... values) {
        return Arrays.stream(values).map(value -> "\"" + value.name() + "\"").collect(Collectors.joining(", "));
    }

    record PublishedVersions(List<PublishedVersion> practices) {
        static PublishedVersions of(List<PracticeChanges.Published> published) {
            return new PublishedVersions(
                    published.stream().map(PublishedVersion::of).toList());
        }
    }

    record PublishedVersion(
            String practiceSlug,
            String versionId,
            int versionNumber,
            boolean inUse,
            String testState,
            @Nullable String expectation) {
        static PublishedVersion of(PracticeChanges.Published published) {
            var practice = published.practice();
            var expectation = published.expectation();
            return new PublishedVersion(
                    practice.getSlug(),
                    id(published.version()),
                    published.version().getNumber(),
                    practice.getState() != PracticeState.DRAFT
                            && id(published.version()).equals(id(practice.getCurrentVersion())),
                    published.testState().name(),
                    expectation == null ? null : expectation.name());
        }
    }

    record PracticesInUse(List<PracticeInUse> practices) {
        static PracticesInUse of(List<Practice> practices) {
            return new PracticesInUse(practices.stream().map(PracticeInUse::of).toList());
        }
    }

    record PracticeInUse(
            String practiceSlug,
            String state,
            String versionId,
            int versionNumber,
            @Nullable String feedbackMode) {
        static PracticeInUse of(Practice practice) {
            var mode = practice.getFeedbackMode();
            return new PracticeInUse(
                    practice.getSlug(),
                    practice.getState().name(),
                    id(practice.getCurrentVersion()),
                    practice.getCurrentVersion().getNumber(),
                    mode == null ? null : mode.name());
        }
    }

    private static String id(PracticeVersion version) {
        return String.valueOf(version.getId());
    }
}
