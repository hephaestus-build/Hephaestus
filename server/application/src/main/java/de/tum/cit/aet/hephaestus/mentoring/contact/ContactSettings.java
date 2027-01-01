package de.tum.cit.aet.hephaestus.mentoring.contact;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonOwned;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * A person's own contact controls (ADR 0139): one row per account, with no workspace. A setting that is empty follows
 * the ADR 0139 default, and a reset empties it again. An account with no row follows every default.
 */
@Entity
@PersonOwned
@Table(name = "contact_settings")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContactSettings {
    @Id
    private long accountId;

    /** How often the personal may start a notification; empty follows Sometimes. */
    @Column(length = 16)
    private @Nullable String initiative;

    /** Where the personal starts a contact; empty follows the app. */
    @Column(length = 16)
    private @Nullable String preferredRoute;

    /** Whether the person paused every contact that the personal starts; empty follows not paused. */
    private @Nullable Boolean paused;

    /** Counts the person's saves, so a save from a stale screen is refused. */
    private long revision;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;
}
