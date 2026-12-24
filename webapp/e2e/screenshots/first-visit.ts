import type { BrowserContext } from "@playwright/test";

import { isRecord } from "@/lib/is-record";

/**
 * Get started as the member onboarding read answers it, whichever account signs in. A reader on their
 * first visit has it; a returning reader hid it, so no sidebar button or line shows.
 */
export async function answerGetStarted(
	context: BrowserContext,
	{ hidden }: { hidden: boolean },
): Promise<void> {
	await context.route(/\/workspaces\/[^/]+\/onboarding\/me$/u, async (route) => {
		if (route.request().method() !== "GET") {
			return route.fallback();
		}
		const response = await route.fetch();
		const onboarding: unknown = response.ok() ? await response.json() : undefined;
		return route.fulfill(
			isRecord(onboarding)
				? { response, json: { ...onboarding, getStartedHidden: hidden } }
				: { response },
		);
	});
}
