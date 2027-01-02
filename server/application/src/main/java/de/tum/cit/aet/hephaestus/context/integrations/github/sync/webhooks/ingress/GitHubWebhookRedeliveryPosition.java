package de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * How far the next redelivery run reads back, in the one row with id {@link #SINGLETON_ID}. It is stored, so a server
 * that starts reads from where the last run stopped. The deliveries are those of the instance's GitHub App, so no
 * workspace owns the row.
 */
@Entity
@Table(name = "webhook_redelivery_position", schema = "github")
@Getter
@AllArgsConstructor
@NoArgsConstructor
public class GitHubWebhookRedeliveryPosition {

    static final long SINGLETON_ID = 1L;

    @Id
    private Long id;

    @Column(name = "read_from", nullable = false)
    private Instant readFrom;
}
