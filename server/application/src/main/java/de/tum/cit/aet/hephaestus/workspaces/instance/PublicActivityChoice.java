package de.tum.cit.aet.hephaestus.workspaces.instance;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

/** What an instance admin decided about public activity pages: one row for the instance, with its own version. */
@Entity
@Table(name = "public_activity_policy")
@Getter
@Setter
@NoArgsConstructor
public class PublicActivityChoice {

    static final long SINGLETON_ID = 1L;

    @Id
    private Long id;

    /** Null: no admin decided, so the configured default decides. */
    @Column(name = "allowed")
    private @Nullable Boolean allowed;

    @Version
    @Column(name = "version", nullable = false)
    @ColumnDefault("0")
    private long version;

    static PublicActivityChoice undecided() {
        var choice = new PublicActivityChoice();
        choice.setId(SINGLETON_ID);
        return choice;
    }
}
