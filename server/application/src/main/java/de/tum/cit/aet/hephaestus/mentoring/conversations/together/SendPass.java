package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.io.Serializable;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** The number at which a sender was last refused. One reading lets it pass news that stops once. */
@Entity
@Table(name = "send_pass")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class SendPass {
    @Embeddable
    record Id(
            @Column(name = "item_id", nullable = false) long itemId,

            @Column(name = "sender", nullable = false, columnDefinition = "TEXT")
            String sender)
            implements Serializable {}

    @EmbeddedId
    private Id id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "n", nullable = false)
    private long n;

    SendPass(long workspaceId, long itemId, String sender) {
        this.id = new Id(itemId, sender);
        this.workspaceId = workspaceId;
    }

    void refusedAt(long number) {
        n = number;
    }
}
