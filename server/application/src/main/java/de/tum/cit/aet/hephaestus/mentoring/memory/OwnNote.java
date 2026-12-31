package de.tum.cit.aet.hephaestus.mentoring.memory;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonOwned;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** The one text that a person writes about themselves for their Mentor. */
@Entity
@PersonOwned
@Table(name = "own_note")
@Getter(AccessLevel.PACKAGE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class OwnNote {
    /** A new note after a deletion has a new ID, so nobody changes it with the revision of the deleted one. */
    @Id
    private UUID id;

    @Column(nullable = false, unique = true)
    private long accountId;

    @Column(nullable = false, columnDefinition = "text")
    private String text;

    private long revision;

    /**
     * The IDs of the records that this one took in when two accounts of the person became one. A deletion names them
     * too, so a restored backup from before that time does not bring them back.
     */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @ColumnDefault("'{}'::uuid[]")
    @Column(nullable = false)
    private UUID[] joinedIds = new UUID[0];

    OwnNote(UUID id, long accountId, String text) {
        this.id = id;
        this.accountId = accountId;
        this.text = text;
        revision = 1;
    }

    void change(String newText) {
        if (text.equals(newText)) return;
        text = newText;
        revision++;
    }
}
