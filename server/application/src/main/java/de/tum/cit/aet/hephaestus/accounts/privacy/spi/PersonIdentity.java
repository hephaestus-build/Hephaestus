package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import org.jspecify.annotations.Nullable;

/** GitHub, GitLab and Figma use server and subject. Slack also needs the team. Outline can narrow a server subject to a verified team. */
public record PersonIdentity(
        long providerId, String subject, @Nullable String teamId) {
    public PersonIdentity {
        if (providerId <= 0
                || subject.isBlank()
                || subject.length() > 255
                || (teamId != null && (teamId.isBlank() || teamId.length() > 255))) {
            throw new IllegalArgumentException("An exact provider id and native subject are required");
        }
    }

    public static PersonIdentity of(long providerId, String subject, String providerTeamId) {
        return new PersonIdentity(providerId, subject, providerTeamId.isEmpty() ? null : providerTeamId);
    }

    public String providerTeamId() {
        return providerTeamId(teamId);
    }

    public static String providerTeamId(@Nullable String teamId) {
        return teamId == null ? "" : teamId;
    }
}
