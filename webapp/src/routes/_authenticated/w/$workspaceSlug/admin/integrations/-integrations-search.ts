import { z } from "zod";

import { detailStackSchema } from "@/components/patterns/details/drawer/detail-stack";

/**
 * What the Integrations list keeps in the address, on its own page and in the setup of a new
 * workspace. Every page loads the search rules of all routes, so this file imports none of the texts.
 */
export const INTEGRATION_LEVELS = ["connection", "add"] as const;

/** `tool` names what the provider answered about. `reason` is a code, and the page has the text for it. */
export const connectResultSearch = {
	status: z.enum(["success", "error"]).optional().catch(undefined),
	reason: z.string().optional().catch(undefined),
	tool: z.string().min(1).max(32).optional().catch(undefined),
};

export const integrationsSearch = {
	...detailStackSchema(INTEGRATION_LEVELS).shape,
	repository: z.string().min(1).optional().catch(undefined),
	...connectResultSearch,
};

export type IntegrationsSearch = z.infer<z.ZodObject<typeof integrationsSearch>>;

/** A malformed connection ID must never fall back to another connection. */
export function connectionIdOf(id: string) {
	const value = Number(id);
	return /^[1-9]\d*$/u.test(id) && Number.isSafeInteger(value) ? value : undefined;
}
