package de.tum.cit.aet.hephaestus.mentor.memory;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonOwned;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

@Entity
@PersonOwned
@Table(name = "personal_goal")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class PersonalGoal {
    static final int MAX_WORDS_LENGTH = 500;

    @Id
    private Long accountId;

    @Column(unique = true)
    private @Nullable UUID goalId;

    @Column(length = MAX_WORDS_LENGTH)
    private @Nullable String words;

    /**
     * The workspace whose private answers may use the goal. It has none after a save outside a workspace, and a goal from
     * before this column has none until its next save.
     */
    private @Nullable Long workspaceId;

    private long revision;

    PersonalGoal(long accountId) {
        this.accountId = accountId;
    }

    void save(String newWords, @Nullable Long workspace) {
        if (words == null) goalId = UUID.randomUUID();
        words = newWords;
        workspaceId = workspace;
        revision++;
    }

    void forget() {
        words = null;
        workspaceId = null;
        // Keep the exact deletion receipt and fence a replay of an earlier save.
        revision++;
    }
}
