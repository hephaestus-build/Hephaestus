package de.tum.cit.aet.hephaestus.work.integrations.github.team;

import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record TeamRosterMemberDTO(
        @NonNull UserInfoDTO user,
        @NonNull Long nativeId,
        @Nullable String nativeRole,
        @Nullable String origin) {}
