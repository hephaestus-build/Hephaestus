package de.tum.cit.aet.hephaestus.practices.feedback;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.UUID;
import lombok.NoArgsConstructor;

@Entity
@IdClass(FeedbackFlagReader.Key.class)
@Table(
        name = "feedback_flag_reader",
        indexes = {
            @Index(name = "idx_feedback_flag_reader_account", columnList = "account_id"),
            @Index(name = "idx_feedback_flag_reader_flag", columnList = "flag_id,workspace_id"),
            @Index(name = "idx_feedback_flag_reader_workspace_id", columnList = "workspace_id")
        })
@NoArgsConstructor
public class FeedbackFlagReader {
    @Id
    @Column(name = "flag_id", nullable = false)
    private UUID flagId;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Id
    @Column(name = "account_id", nullable = false)
    private long accountId;

    public record Key(UUID flagId, long accountId) implements Serializable {}
}
