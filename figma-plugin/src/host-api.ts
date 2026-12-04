import { client } from "./api/client.gen.js";
import { createHostPairing, redeemHostPairing } from "./api/sdk.gen.js";
import {
	isRecord,
	readConnection,
	readPairing,
	type HostKind,
	type HostResult,
	type PendingPairing,
} from "./pairing-data.ts";

client.setConfig({
	baseUrl: `${HEPHAESTUS_PLUGIN_ORIGIN}/api`,
	credentials: "omit",
	redirect: "error",
});

function result<T>(
	response: Response | undefined,
	error: unknown,
	data: T | undefined,
	status: number,
): HostResult<T> {
	if (response?.status === status && data !== undefined) {
		return { kind: "OK", data };
	}
	return {
		kind: "PROBLEM",
		status: response?.status ?? 0,
		type: isRecord(error) && typeof error.type === "string" ? error.type : undefined,
		retryAfter: response?.headers.get("Retry-After") ?? null,
	};
}

export async function createPairing(hostKind: HostKind, codeChallenge: string) {
	const { data, error, response } = await createHostPairing({
		body: { hostKind, codeChallenge, codeChallengeMethod: "S256" },
	});
	return result(response, error, readPairing(data), 201);
}

export async function redeemPairing({ pairingId, verifier }: PendingPairing) {
	const { data, error, response } = await redeemHostPairing({
		path: { pairingId },
		body: { codeVerifier: verifier },
	});
	return result(response, error, readConnection(data), 200);
}
