import { logout, refresh } from "@/api/sdk.gen";
import type { SessionRequests } from "@/runtime/auth/session-requests";

/** How a browser session ends and stays alive. */
export const browserSessionRequests: Pick<SessionRequests, "signOut" | "renew"> = {
	signOut: logout,
	renew: refresh,
};
