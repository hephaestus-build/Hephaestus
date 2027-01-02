import type { QueryKey } from "@tanstack/react-query";

import type { CurrentUserView } from "@/api/types.gen";

interface Answer<T> {
	data?: T;
	error?: unknown;
	response?: Response;
}

/** What a browser session asks the server. */
export interface SessionRequests {
	identityKey: () => QueryKey;
	readIdentity: (signal: AbortSignal) => Promise<Answer<CurrentUserView>>;
	signOut: () => Promise<Answer<unknown>>;
	renew: () => Promise<Answer<unknown>>;
}

let installed: SessionRequests | undefined;

/** The app gives the requests once, before it draws a page. Accounts owns the operations behind them. */
export function installSessionRequests(requests: SessionRequests) {
	installed = requests;
}

export function sessionRequests() {
	if (installed === undefined) {
		throw new Error("No session requests are installed");
	}
	return installed;
}
