package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonOwned;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectKind;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractReason;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * One post that the mentor will write: a request's receipt or terminal effect, a notice to a person, which is the
 * retention notice on a binding or an unprompted notice, or the removal of one of those posts. Its key, route, scope
 * stamp and marker are fixed when it is admitted, and its outcome is set once. It holds references only, never text: an
 * answer's words stay in the runtime's answer record. A notice has no request.
 */
@Entity
@PersonOwned
@Table(
        name = "mentor_effect",
        uniqueConstraints = {
            // One effect per key and owner: a person's keys by the account, a team's by the team.
            @UniqueConstraint(
                    name = "uk_mentor_effect_key",
                    columnNames = {"account_id", "owner_kind", "effect_key"}),
            @UniqueConstraint(
                    name = "uk_mentor_effect_team_key",
                    columnNames = {"team_id", "workspace_id", "effect_key"}),
            @UniqueConstraint(name = "uk_mentor_effect_action", columnNames = "action_id"),
            // The keys that a retract's reference to its original names: the original's owner and id.
            @UniqueConstraint(
                    name = "uk_mentor_effect_owner_id",
                    columnNames = {"account_id", "owner_kind", "id"}),
            @UniqueConstraint(
                    name = "uk_mentor_effect_team_id",
                    columnNames = {"team_id", "workspace_id", "id"})
        },
        indexes = {
            @Index(name = "idx_mentor_effect_request", columnList = "account_id, owner_kind, request_id"),
            @Index(name = "idx_mentor_effect_team_request", columnList = "team_id, workspace_id, request_id"),
            @Index(name = "idx_mentor_effect_workspace", columnList = "workspace_id"),
            @Index(name = "idx_mentor_effect_original", columnList = "account_id, owner_kind, retracts_effect_id"),
            @Index(name = "idx_mentor_effect_team_original", columnList = "team_id, workspace_id, retracts_effect_id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MentorEffect implements ScopeColumns {
    @Id
    private UUID id;

    /**
     * The person who asked: the request's account, also of a team's effect, or the notice's person. The database requires
     * it, and requires the route's linked account to be the same ({@code ck_mentor_effect_route_owner}).
     */
    @Column(name = "account_id")
    private Long accountId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private OwnerKind ownerKind;

    /** The owning team, set only for a {@link OwnerKind#TEAM} row. */
    private @Nullable UUID teamId;

    /** The route's workspace. A team row's team is of this workspace. */
    private long workspaceId;

    /** The request and the version that the effect answers. A notice has neither. */
    private @Nullable UUID requestId;

    private @Nullable Integer requestVersion;

    /**
     * The delivery key ({@code slack:v1:…} or {@code notify:v1:…}, DELIVERY-KEY-INTERFACE § I-1), derived from the
     * question's source key or the notice's cause. A retract keeps {@code retract:<original id>}.
     */
    @Column(nullable = false, length = 128)
    private String effectKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private EffectKind kind;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Transport audienceTransport;

    private @Nullable Long audienceConnectionId;

    @Column(nullable = false)
    private String audienceContainerId;

    private @Nullable String audienceThreadRoot;

    /** Where the effect is written: the fields of {@code Route}, and its fingerprint. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Transport transport;

    @Column(nullable = false)
    private String routeTeamId;

    @Column(nullable = false)
    private String routeChannelId;

    private @Nullable String routeOutboundParent;

    @Column(nullable = false, length = 64)
    private String routeSourceTs;

    private long routeConnectionId;

    private long routeLinkedAccountId;

    @Column(nullable = false)
    private String routeNativeAskerId;

    @Column(nullable = false, length = 64)
    private String routeFingerprint;

    /** The scope stamp, as the request stores it. The scope columns below are set for its authority alone. */
    private long scopeAccountGeneration;

    private long scopeReaderEpoch;

    private long scopeConsentEpoch;

    @Column(nullable = false, length = 16)
    private String scopeAuthority;

    private @Nullable Long scopeWorkspaceId;

    private @Nullable Long scopeWorkspaceGeneration;

    private @Nullable Long scopeBindingId;

    private @Nullable Long scopeBindingGeneration;

    private @Nullable String scopeNativeActorId;

    /** The evidence basis that an answer was written from. */
    private @Nullable UUID basisId;

    @Column(nullable = false)
    private Instant deadline;

    /** HMAC-SHA-256 of the key under the instance's marker key, so a restore derives the same marker. */
    @Column(nullable = false, length = 64)
    private String marker;

    /** The outbox action that carries the effect, set once when it is enqueued. */
    private @Nullable UUID actionId;

    /** The request's delivery generation that the commit read. A notice has none. */
    private @Nullable Long deliveryGeneration;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private @Nullable Outcome outcome;

    /** The provider's reference of a delivered effect, such as the Slack message timestamp. */
    private @Nullable String outcomeProviderRef;

    /** Why a refused effect was refused: a proof refusal or the transport's reason code. */
    @Column(length = 64)
    private @Nullable String outcomeReason;

    private @Nullable Instant settledAt;

    @Column(nullable = false)
    private Instant createdAt;

    /** The effect that a retract removes, of the same owner and request. Only a retract has one. */
    private @Nullable UUID retractsEffectId;

    /** Why a retract removes its original. */
    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private @Nullable RetractReason retractReason;

    /** How the transport ended the effect, set once. */
    public enum Outcome {
        DELIVERED,
        REFUSED,
        UNCONFIRMED,
        EXPIRED
    }
}
