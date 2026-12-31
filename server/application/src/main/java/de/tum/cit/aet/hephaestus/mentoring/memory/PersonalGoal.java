package de.tum.cit.aet.hephaestus.mentoring.memory;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonOwned;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.Objects;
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

    /**
     * The revision whose save chose the workspace. A release that does not know the choice still writes new words and a
     * new revision, and says that no answer uses them. The choice then no longer counts.
     */
    private @Nullable Long workspaceRevision;

    private long revision;

    PersonalGoal(long accountId) {
        this.accountId = accountId;
    }

    /** The workspace whose private answers may use the words that the goal has now. */
    @Nullable
    Long getWorkspaceId() {
        return Objects.equals(workspaceRevision, revision) ? workspaceId : null;
    }

    void save(String newWords, @Nullable Long workspace) {
        if (words == null) goalId = UUID.randomUUID();
        words = newWords;
        workspaceId = workspace;
        revision++;
        workspaceRevision = workspace == null ? null : revision;
    }

    void forget() {
        words = null;
        workspaceId = null;
        workspaceRevision = null;
        // Keep the exact deletion receipt and fence a replay of an earlier save.
        revision++;
    }
}
