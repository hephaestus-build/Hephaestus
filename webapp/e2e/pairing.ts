import { createHash, randomUUID } from "node:crypto";

import { z } from "zod";

import { expect } from "./fixtures.ts";
import { E2E_API_URL } from "./urls.ts";

const pairingSchema = z.object({ pairingId: z.uuid(), userCode: z.string().length(8) });

/**
 * A pairing request lives five minutes, so a page gets a new one from the endpoint that the Figma plugin calls. The
 * endpoint refuses a session cookie, so the call does not go through the signed-in browser context.
 */
export async function startPairing(deviceLabel: string): Promise<{ path: string; code: string }> {
	const response = await fetch(`${E2E_API_URL}/host/pairings`, {
		method: "POST",
		headers: { "Content-Type": "application/json" },
		body: JSON.stringify({
			clientKind: "FIGMA_PLUGIN",
			deviceLabel,
			codeChallenge: createHash("sha256").update(randomUUID()).digest("base64url"),
			codeChallengeMethod: "S256",
		}),
	});
	expect(response.status).toBe(201);
	const { pairingId, userCode } = pairingSchema.parse(await response.json());
	// The page shows the code in the two groups that the editor shows.
	return {
		path: `/pair?request=${pairingId}`,
		code: `${userCode.slice(0, 4)}-${userCode.slice(4)}`,
	};
}
