package de.tum.cit.aet.hephaestus.context.connections.connection;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.io.Serializable;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** A connection listed this member when it was last read. The row goes with the membership and with the connection. */
@Entity
@Table(
        name = "connection_member",
        indexes = @Index(name = "idx_connection_member_connection", columnList = "workspace_id, connection_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class ConnectionMember {
    @EmbeddedId
    private Id id;

    @Embeddable
    record Id(
            @Column(name = "workspace_id", nullable = false) long workspaceId,
            @Column(name = "account_id", nullable = false) long accountId,

            @Column(name = "connection_id", nullable = false)
            long connectionId)
            implements Serializable {}
}
