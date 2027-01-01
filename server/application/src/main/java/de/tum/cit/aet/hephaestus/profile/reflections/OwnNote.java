package de.tum.cit.aet.hephaestus.profile.reflections;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonOwned;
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

/** The one text that a person writes about themselves for Hephaestus. */
@Entity
@PersonOwned
@Table(name = "own_note")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OwnNote {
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

    public OwnNote(UUID id, long accountId, String text) {
        this.id = id;
        this.accountId = accountId;
        this.text = text;
        revision = 1;
    }

    public void change(String newText) {
        if (text.equals(newText)) return;
        text = newText;
        revision++;
    }
}
