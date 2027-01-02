import type { AnyRouter } from "@tanstack/react-router";
import type { Client } from "@/api/client";
import {
	installBrowserFaults,
	reportFailedRequests,
	rootErrorHandlers,
} from "@/modules/operations/health/browser-faults-cache";
import { reportVisitVitals } from "@/modules/operations/health/web-vitals-cache";
import { installPasskeyChallenge } from "@/runtime/auth/passkey-challenge";
import { installPreloadErrorReload } from "@/runtime/preload-error";
import { nameResponseStatus } from "@/runtime/response-status";

export function installBrowserHandlers(router: AnyRouter, client: Client) {
	const faults = installBrowserFaults(router);
	reportFailedRequests(client, faults);
	nameResponseStatus(client);
	installPasskeyChallenge(router);
	reportVisitVitals(router);
	installPreloadErrorReload(router, faults);
	return rootErrorHandlers(faults);
}
