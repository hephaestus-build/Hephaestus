package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRecovery.FailureReason;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRecovery.Replay;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.cfg.EnumFeature;

/**
 * The operator's manifest after recovery read it and checked its form, before the first step.
 *
 * @param administratorAccountId the administrator who decides on external copies, if the manifest names one
 * @param facts the declared facts, in the order of the manifest
 * @param idMarks the highest ID of each journal-named sequence that a fact names
 */
record RecoveryManifest(
        Instant restorePoint,
        @Nullable Long administratorAccountId,
        List<Replay> facts,
        Map<JournalIdSequence, Long> idMarks) {

    /** Why recovery does not take the manifest. It has no cause, because a parser error can quote an identity. */
    static final class Refused extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private final FailureReason reason;

        private Refused(FailureReason reason) {
            super(reason.name());
            this.reason = reason;
        }

        FailureReason reason() {
            return reason;
        }
    }

    @SuppressWarnings("PMD.PreserveStackTrace") // Parser errors can quote identities from the private manifest.
    static RecoveryManifest read(ObjectMapper mapper, byte[] json, Instant now) {
        FailureReason reason = FailureReason.MANIFEST_INVALID;
        try {
            JsonNode tree = mapper.readTree(json);
            // The version comes first: an earlier manifest has other fields, and it must not read as a broken one.
            reason = FailureReason.MANIFEST_VERSION;
            if (!tree.path("version").isIntegralNumber()
                    || tree.path("version").intValue() != PrivacyJournalManifest.VERSION) {
                throw new IllegalStateException();
            }
            // Jackson also reads epoch numbers and quoted decimal seconds, and both can round. PostgreSQL keeps
            // microseconds, so a finer point would no longer match the manifest after it is stored.
            reason = FailureReason.RESTORE_POINT_FORMAT;
            if (!tree.path("restorePoint").isString()) throw new IllegalStateException();
            Instant point = Instant.parse(tree.path("restorePoint").stringValue());
            if (!point.truncatedTo(ChronoUnit.MICROS).equals(point)) throw new IllegalStateException();
            reason = FailureReason.MANIFEST_INVALID;
            ObjectReader strict = mapper.reader()
                    .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .with(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
                    .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
            PrivacyJournalManifest manifest =
                    strict.forType(PrivacyJournalManifest.class).readValue(tree);
            List<PrivacyJournalManifest.Fact> facts = Objects.requireNonNull(manifest.facts());
            if (Objects.requireNonNull(manifest.restorePoint()).isAfter(now)
                    || manifest.noLaterFacts() != facts.isEmpty()) {
                throw new IllegalStateException();
            }
            List<Replay> declared = new ArrayList<>();
            Map<JournalIdSequence, Long> idMarks = new EnumMap<>(JournalIdSequence.class);
            for (var fact : facts) {
                declared.add(replay(mapper, fact, manifest.restorePoint(), strict, now));
                JournalIdSequence.merge(idMarks, fact.idMarks());
            }
            return new RecoveryManifest(manifest.restorePoint(), manifest.administratorAccountId(), declared, idMarks);
        } catch (RuntimeException failure) {
            throw new Refused(reason);
        }
    }

    /**
     * A hand fact without an entry ID takes a name from the recovery point, its recording time, its kind and its
     * references. A restart with the same manifest names the same fact. The same references after a later recovery
     * point name a new fact, such as a person removed from the same team again.
     */
    private static Replay replay(
            ObjectMapper mapper,
            PrivacyJournalManifest.Fact fact,
            Instant restorePoint,
            ObjectReader strict,
            Instant now) {
        Map<String, Object> refs = PrivacyJournalReferences.parse(Objects.requireNonNull(fact.refs()), strict);
        PrivacyJournalReferences.validate(Objects.requireNonNull(fact.kind()), refs);
        Instant recordedAt = fact.recordedAt();
        // The last end of a workspace or a team project wins, so its facts need the order that the journal recorded.
        if ((recordedAt == null && fact.kind() == PrivacyJournalKind.TEAM_WORK_END_CHANGED)
                || (recordedAt != null && recordedAt.isAfter(now))
                || PrivacyJournalReferences.hasFutureEvent(fact.kind(), refs, now)) {
            throw new IllegalStateException();
        }
        UUID given = fact.entryId();
        UUID entryId = given != null
                ? given
                : UUID.nameUUIDFromBytes((restorePoint + " " + recordedAt + " " + fact.kind() + " "
                                + mapper.writeValueAsString(new TreeMap<>(refs)))
                        .getBytes(StandardCharsets.UTF_8));
        return new Replay(entryId, fact.kind(), refs, recordedAt);
    }
}
