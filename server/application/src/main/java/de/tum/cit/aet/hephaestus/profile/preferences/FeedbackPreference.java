package de.tum.cit.aet.hephaestus.profile.preferences;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonOwned;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/** How a person wants feedback, always or on one practice or place. */
@Entity
@PersonOwned
@Table(
        name = "feedback_preference",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uq_feedback_preference_on",
                        columnNames = {"account_id", "on_kind", "on_id"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FeedbackPreference {
    @Id
    private UUID id;

    private long accountId;

    /** The kind and the ID of a practice or a place. Both are empty when the preference applies always. */
    @Column(columnDefinition = "text")
    private @Nullable String onKind;

    @Column(columnDefinition = "text")
    private @Nullable String onId;

    @Column(nullable = false, columnDefinition = "text")
    private String words;

    /**
     * The IDs of the records that this one took in when two accounts of the person became one. A deletion names them
     * too, so a restored backup from before that time does not bring them back.
     */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @ColumnDefault("'{}'::uuid[]")
    @Column(nullable = false)
    private UUID[] joinedIds = new UUID[0];

    public FeedbackPreference(UUID id, long accountId, @Nullable String onKind, @Nullable String onId, String words) {
        this.id = id;
        this.accountId = accountId;
        this.onKind = onKind;
        this.onId = onId;
        this.words = words;
    }

    public void change(String newWords) {
        words = newWords;
    }
}
