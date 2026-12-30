package de.tum.cit.aet.hephaestus.reviews.runtime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import tools.jackson.databind.JsonNode;

@Entity
@Table(name = "run_event")
@IdClass(RunEvent.Id.class)
@NoArgsConstructor
@AllArgsConstructor
@Getter
class RunEvent {
    @jakarta.persistence.Id
    @Column(name = "workspace_id")
    private long workspaceId;

    @jakarta.persistence.Id
    @Column(name = "run_id")
    private UUID runId;

    @jakarta.persistence.Id
    private long position;

    private String digest;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private JsonNode event;

    record Id(long workspaceId, UUID runId, long position) implements Serializable {}
}
