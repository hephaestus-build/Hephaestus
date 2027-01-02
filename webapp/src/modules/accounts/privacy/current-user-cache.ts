import { getCurrentUserQueryKey } from "@/api/@tanstack/react-query.gen";
import { getCurrentUser } from "@/api/sdk.gen";
import type { SessionRequests } from "@/runtime/auth/session-requests";

/** How a browser session reads who is signed in. */
export const currentUserRequests: Pick<SessionRequests, "identityKey" | "readIdentity"> = {
	identityKey: getCurrentUserQueryKey,
	readIdentity: async (signal) => getCurrentUser({ signal }),
};
