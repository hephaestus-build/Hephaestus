package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.queries.ObservedItems;
import tools.jackson.databind.json.JsonMapper;

public final class SessionDeliveryFixtures {
    private SessionDeliveryFixtures() {}

    public static SessionDeliveries deliveries(JsonMapper json) {
        return new SessionDeliveries(mock(ItemNewsRepository.class), mock(ObservedItems.class), json);
    }
}
