package de.tum.cit.aet.hephaestus.mentor.contact;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonOwned;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Initiative;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Route;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
@Table(name = "mentor_contact_settings")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MentorContactSettings {
    @Id
    private long accountId;

    /** How often the mentor may start a notification; empty follows Sometimes. */
    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private @Nullable Initiative initiative;

    /** Where the mentor starts a contact; empty follows the app. */
    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private @Nullable Route preferredRoute;

    /** Whether the person paused every contact that the mentor starts; empty follows not paused. */
    private @Nullable Boolean paused;

    /** Counts the person's saves, so a save from a stale screen is refused. */
    private long revision;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;
}
