package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRecovery.FailureReason;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRecovery.Replay;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.cfg.EnumFeature;

/**
 * The operator's manifest after recovery read it and checked its form, before the first step.
 *
 * @param administratorAccountIds by organization, the administrator who decides on external copies, if the manifest names one
 * @param facts the facts of each organization in declaration order
 * @param idMarks the highest ID of each journal-named sequence that a fact names
 */
record RecoveryManifest(
        Instant restorePoint,
        Map<Long, Long> administratorAccountIds,
        Map<Long, List<Replay>> facts,
        Map<JournalIdSequence, Long> idMarks) {

    /** Why recovery does not take the manifest. It has no cause, because a parser error can quote an identity. */
    static final class Refused extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private final FailureReason reason;
        private final long organizationId;

        Refused(FailureReason reason) {
            this(reason, 0);
        }

        Refused(FailureReason reason, long organizationId) {
            super(reason.name());
            this.organizationId = organizationId;
            this.reason = reason;
        }

        long organizationId() {
            return organizationId;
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
                    || !tree.path("version").canConvertToInt()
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
            Map<Long, List<Replay>> declared = new LinkedHashMap<>();
            Map<UUID, PrivacyJournalManifest.Fact> entries = new TreeMap<>();
            Map<JournalIdSequence, Long> idMarks = new EnumMap<>(JournalIdSequence.class);
            int index = 0;
            for (var fact : facts) {
                long owner = fact.organizationId();
                if (owner <= 0
                        || !tree.path("facts")
                                .path(index++)
                                .path("organizationId")
                                .isIntegralNumber()) {
                    throw new IllegalArgumentException();
                }
                var replay = replay(mapper, fact, manifest.restorePoint(), strict, now);
                if (replay.kind() == PrivacyJournalKind.ORGANIZATION_ERASED
                        && owner != RecoveryOrder.id(replay, "organizationId")) throw new IllegalArgumentException();
                var previous = entries.putIfAbsent(replay.entryId(), fact);
                if (previous != null) {
                    if (!previous.equals(fact)) throw new IllegalArgumentException();
                    continue;
                }
                declared.computeIfAbsent(owner, ignored -> new ArrayList<>()).add(replay);
                idMarks.merge(JournalIdSequence.ORGANIZATION, owner, Math::max);
                JournalIdSequence.merge(idMarks, fact.idMarks());
            }
            var administrators = Objects.requireNonNullElse(manifest.administratorAccountIds(), Map.<Long, Long>of());
            administrators.forEach((owner, account) -> {
                if (owner <= 0 || account <= 0) throw new IllegalArgumentException();
            });
            return new RecoveryManifest(manifest.restorePoint(), administrators, declared, idMarks);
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
        if ((recordedAt != null && recordedAt.isAfter(now))
                || PrivacyJournalReferences.hasFutureEvent(fact.kind(), refs, now)) {
            throw new IllegalStateException();
        }
        UUID given = fact.entryId();
        UUID entryId = given != null
                ? given
                : UUID.nameUUIDFromBytes((restorePoint + " " + fact.organizationId() + " " + recordedAt + " "
                                + fact.kind() + " " + mapper.writeValueAsString(new TreeMap<>(refs)))
                        .getBytes(StandardCharsets.UTF_8));
        return new Replay(entryId, fact.kind(), refs, recordedAt, fact.idMarks());
    }
}
