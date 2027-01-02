import { currentUserRequests } from "@/modules/accounts/privacy/current-user-cache";
import { browserSessionRequests } from "@/modules/accounts/signin/session-cache";
import { installSessionRequests } from "@/runtime/auth/session-requests";

/** Call it before the first read of who is signed in. */
export function installSession() {
	installSessionRequests({ ...currentUserRequests, ...browserSessionRequests });
}
