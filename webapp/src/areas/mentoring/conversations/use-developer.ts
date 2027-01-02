import { firstNonBlank } from "@/lib/text";
import { useAuth } from "@/runtime/auth/AuthContext";

import type { MessageAuthor } from "./ConversationMessage";

/** Signs the developer's messages with the signed-in account. */
export function useDeveloper(): MessageAuthor {
	const { userProfile, username, getUserProfilePictureUrl } = useAuth();
	return {
		name: firstNonBlank(userProfile?.name, username) ?? "You",
		avatarUrl: getUserProfilePictureUrl(),
	};
}
