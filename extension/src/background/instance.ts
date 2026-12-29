import { z } from "zod";

import { publicApi, requireSupportedExtension } from "~/background/api";
import { WorkerError } from "~/background/errors";
import { versionMismatch } from "~/background/server-fit";
import type { InstanceConfig } from "~/background/storage";
import {
	INSTANCE_ORIGIN_MESSAGES,
	isLoopbackHost,
	parseInstanceOrigin,
} from "~/shared/instance-url";

// Just enough of `/identity-providers` to tell the API from a web app's HTML fallback page.
const providerListSchema = z.array(z.object({ registrationId: z.string().optional() }));

async function answersAsApi(apiBase: string): Promise<boolean> {
	try {
		return providerListSchema.safeParse(await publicApi.identityProviders(apiBase)).success;
	} catch {
		return false;
	}
}

/**
 * Finds an instance's API, which every server serves under `/api` of its origin. A development build on a
 * loopback origin may name a separate web app origin, for a web app served by its own development server; every
 * link out goes there, never to the API server. Otherwise the web app is the instance origin.
 */
export async function discoverInstance(
	input: { origin: string; webAppOrigin?: string },
	developmentBuild: boolean,
): Promise<InstanceConfig> {
	const parsed = parseInstanceOrigin(input.origin, { allowLoopbackHttp: developmentBuild });
	if (!parsed.ok) {
		throw new WorkerError("invalid", INSTANCE_ORIGIN_MESSAGES[parsed.reason]);
	}
	const { origin } = parsed;
	await versionMismatch(origin);
	await requireSupportedExtension(origin);
	if (!(await answersAsApi(`${origin}/api`))) {
		throw new WorkerError(
			"invalid",
			"No Hephaestus instance answered at that address. Enter the address you sign in at, not a workspace address, and check that you allowed access in Chrome.",
		);
	}
	const apiBase = `${origin}/api`;
	if (
		!developmentBuild ||
		!isLoopbackHost(new URL(origin).hostname) ||
		input.webAppOrigin === undefined
	) {
		return { origin, apiBase, webAppOrigin: origin };
	}
	const webApp = parseInstanceOrigin(input.webAppOrigin, { allowLoopbackHttp: true });
	if (!webApp.ok) {
		throw new WorkerError("invalid", INSTANCE_ORIGIN_MESSAGES[webApp.reason]);
	}
	return { origin, apiBase, webAppOrigin: webApp.origin };
}
