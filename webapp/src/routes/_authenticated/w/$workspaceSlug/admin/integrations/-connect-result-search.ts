import { z } from "zod";

/**
 * What the answer of the provider adds to the address of an integration's page. Every page loads the
 * search rules of all routes, so this file imports none of the texts.
 */
export const connectResultSearch = {
	status: z.enum(["success", "error"]).optional().catch(undefined),
	reason: z.string().optional().catch(undefined),
};

/** A malformed connection ID must never fall back to another connection. */
export const connectionSearch = {
	connectionId: z.number().int().positive().optional(),
	cleanupConnection: z.number().int().positive().optional().catch(undefined),
};
