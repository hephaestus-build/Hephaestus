package de.tum.cit.aet.hephaestus.reviews.disputes;

import static de.tum.cit.aet.hephaestus.reviews.checks.AnswerPeople.CHECK_LEAVES;
import static de.tum.cit.aet.hephaestus.reviews.checks.AnswerPeople.FINDING_LEAVES;

import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks.Correction;
import de.tum.cit.aet.hephaestus.reviews.evidence.ReviewEvidence;
import de.tum.cit.aet.hephaestus.reviews.evidence.ReviewEvidence.Evidence;
import de.tum.cit.aet.hephaestus.reviews.evidence.ReviewEvidence.Proof;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingVersions;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A decision and all its corrections commit under the same item lock. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ReviewDisputes {
    private final JdbcClient jdbc;
    private final CriterionChecks checks;
    private final FindingVersions findings;
    private final ReviewEvidence sources;

    /** @param evidence what the person points at. It goes over to the answer that follows a correction. */
    public record Dispute(
            UUID id,
            @Nullable UUID check,
            @Nullable UUID findingVersion,
            String about,
            String reason,
            long account,
            List<Proof> evidence) {
        public Dispute {
            evidence = List.copyOf(evidence);
        }
    }

    public void dispute(long workspace, Dispute dispute, Instant at) {
        jdbc.sql("""
                INSERT INTO reviews.dispute(id,workspace_id,check_id,finding_version_id,about,reason,created_by_id,created_at)
                VALUES (:id,:workspace,cast(:check AS uuid),cast(:finding AS uuid),:about,:reason,:account,
                    cast(:at AS timestamptz))
                """)
                .param("id", dispute.id())
                .param("workspace", workspace)
                .param("check", dispute.check(), Types.OTHER)
                .param("finding", dispute.findingVersion(), Types.OTHER)
                .param("about", dispute.about())
                .param("reason", dispute.reason())
                .param("account", dispute.account())
                .param("at", Timestamp.from(at))
                .update();
        var evidence = new ArrayList<Evidence>();
        int ordinal = 0;
        for (var proof : dispute.evidence())
            evidence.add(new Evidence(null, null, dispute.id(), ordinal++, false, UUID.randomUUID(), proof));
        sources.record(workspace, evidence);
    }

    /**
     * @param correction what is right instead, exactly for a CORRECTED decision
     * @param seen the version of the Finding that the admin decided about, or null for the one that the dispute names
     * @param withdrawn the version of each Finding that explained the corrected answer and that goes with it. The others
     *     stay: a Finding is a conclusion of its own
     */
    public record Ruling(
            UUID dispute,
            String decision,
            String reason,
            long account,
            @Nullable Correction correction,
            @Nullable UUID seen,
            List<UUID> withdrawn) {
        public Ruling {
            withdrawn = List.copyOf(withdrawn);
        }
    }

    private record Disputed(@Nullable UUID check, @Nullable UUID findingVersion) {}

    /** Whether there was an open dispute of this person to take back. A decision at the same time wins or finds none. */
    public boolean withdraw(long workspace, UUID dispute, long account) {
        return jdbc.sql("""
                        DELETE FROM reviews.dispute
                        WHERE workspace_id=:workspace AND id=:id AND created_by_id=:account AND decision IS NULL
                        """)
                        .param("workspace", workspace)
                        .param("id", dispute)
                        .param("account", account)
                        .update()
                == 1;
    }

    /** A decision that cannot be carried out now, and why in the words for the person who decides. */
    public static final class NotNow extends IllegalStateException {
        private static final long serialVersionUID = 1L;

        private NotNow(String why) {
            super(why);
        }
    }

    /** Records the decision once, and carries it out. An answer that changed since the dispute is not corrected. */
    public void decide(long workspace, Ruling ruling, Instant at) throws IllegalArgumentException, NotNow {
        boolean corrected = ruling.decision().equals("CORRECTED");
        if (corrected != (ruling.correction() != null)) throw new IllegalArgumentException("invalid");
        var disputed = jdbc.sql("""
                UPDATE reviews.dispute SET decision=:decision,decision_reason=:reason,decided_by_id=:account,
                    decided_at=cast(:at AS timestamptz)
                WHERE workspace_id=:workspace AND id=:id AND decision IS NULL RETURNING check_id,finding_version_id
                """)
                .param("workspace", workspace)
                .param("id", ruling.dispute())
                .param("decision", ruling.decision())
                .param("reason", ruling.reason())
                .param("account", ruling.account())
                .param("at", Timestamp.from(at))
                .query((row, _) -> new Disputed(row.getObject(1, UUID.class), row.getObject(2, UUID.class)))
                .optional()
                .orElseThrow(() -> new NotNow("This dispute is already decided or was taken back."));
        if (disputed.findingVersion() != null) {
            var seen = Objects.requireNonNullElse(ruling.seen(), disputed.findingVersion());
            if (!ruling.withdrawn().isEmpty() || !sameFinding(workspace, seen, disputed.findingVersion()))
                throw new IllegalArgumentException("invalid");
            if (ruling.decision().equals("WITHDRAWN")) restate(workspace, seen, "WITHDRAWN", null, at);
            else if (ruling.correction() instanceof Correction.Stated(var statement))
                restate(workspace, seen, "ACTIVE", statement, at);
            else if (corrected) throw new IllegalArgumentException("invalid");
            return;
        }
        if (ruling.seen() != null) throw new IllegalArgumentException("invalid");
        if (ruling.correction() == null) {
            if (!ruling.withdrawn().isEmpty()) throw new IllegalArgumentException("invalid");
            return;
        }
        var from = checks.inForce(workspace, Objects.requireNonNull(disputed.check()))
                .orElseThrow(() -> new NotNow("This answer has changed since. Look at the new one first."));
        refuseWhileErased(workspace, "reviews.review_check c WHERE c.workspace_id=? AND c.id=?", CHECK_LEAVES, from);
        for (var version : ruling.withdrawn()) {
            if (!explains(workspace, version, from)) throw new IllegalArgumentException("invalid");
            restate(workspace, version, "WITHDRAWN", null, at);
        }
        checks.correct(workspace, from, ruling.dispute(), ruling.account(), ruling.correction(), at);
    }

    /**
     * An erasure chooses its rows before it deletes them, so a copy that is made in between would keep the words. The
     * caller holds the copy fence. So no erasure starts before the commit, and one that stopped halfway shows here.
     */
    private void refuseWhileErased(long workspace, String row, String leaves, UUID id) {
        boolean leaving = jdbc.sql("SELECT EXISTS (SELECT FROM " + row + " AND EXISTS (" + leaves + "))")
                .params(workspace, id)
                .query(Boolean.class)
                .single();
        if (leaving) throw new NotNow("We are deleting a person’s data here. Try again in a few minutes.");
    }

    private boolean sameFinding(long workspace, UUID version, UUID other) {
        return jdbc.sql("""
                SELECT count(DISTINCT finding_id)=1 AND count(*)=cardinality(:versions) FROM reviews.finding_version
                WHERE workspace_id=:workspace AND id=ANY(:versions)
                """)
                .param("workspace", workspace)
                .param("versions", Stream.of(version, other).distinct().toArray(UUID[]::new))
                .query(Boolean.class)
                .single();
    }

    private boolean explains(long workspace, UUID version, UUID check) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT FROM reviews.check_finding
                  WHERE workspace_id=? AND finding_version_id=? AND check_id=?)
                """)
                .params(workspace, version, check)
                .query(Boolean.class)
                .single();
    }

    /**
     * Writes what a person decided as the newest version of the Finding, with its evidence and its answers. A Finding that
     * changed since the person saw this version is refused.
     */
    private void restate(long workspace, UUID version, String state, @Nullable String statement, Instant at) {
        refuseWhileErased(workspace, """
                reviews.finding f WHERE f.workspace_id=? AND f.id=(
                  SELECT s.finding_id FROM reviews.finding_version s WHERE s.workspace_id=f.workspace_id AND s.id=?)
                """, FINDING_LEAVES, version);
        if (!findings.restate(workspace, version, state, statement, at))
            throw new NotNow("This Finding has changed since. Look at it first.");
    }
}
