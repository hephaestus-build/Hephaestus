import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { test } from "node:test";

import { canWait, createCodePair, formatUserCode, POLL_INTERVAL_MS, pollStep } from "./pairing.ts";

await test("createCodePair: a 43-character base64url verifier and its S256 challenge (RFC 7636)", async () => {
	const { verifier, challenge } = await createCodePair(globalThis.crypto);
	assert.match(verifier, /^[\w-]{43}$/u);
	assert.equal(challenge, createHash("sha256").update(verifier).digest("base64url"));
	const second = await createCodePair(globalThis.crypto);
	assert.notEqual(second.verifier, verifier);
});

await test("createCodePair: refuses without Web Crypto instead of using a weaker source", async () => {
	await assert.rejects(createCodePair(undefined), /NO_WEB_CRYPTO/u);
});

await test("formatUserCode: groups the 8 characters as the approval page reads them", () => {
	assert.equal(formatUserCode("BCDFGHJK"), "BCDF-GHJK");
});

const PROBLEM = "https://docs.hephaestus.build/contributor/api-error-handling#";

await test("pollStep: 409 pairing-pending waits the interval, 404 ends, 200 is the grant", () => {
	assert.deepEqual(pollStep(409, `${PROBLEM}pairing-pending`, null), {
		kind: "WAIT",
		afterMs: POLL_INTERVAL_MS,
	});
	assert.deepEqual(pollStep(409, `${PROBLEM}concurrent-modification`, null), {
		kind: "WAIT",
		afterMs: POLL_INTERVAL_MS,
	});
	assert.deepEqual(pollStep(404, `${PROBLEM}pairing-unavailable`, null), { kind: "ENDED" });
	assert.deepEqual(pollStep(200, undefined, null), { kind: "GRANTED" });
});

await test("pollStep: 429 waits as Retry-After says, never sooner than every 5 seconds", () => {
	assert.deepEqual(pollStep(429, `${PROBLEM}rate-limited`, "30"), {
		kind: "WAIT",
		afterMs: 30_000,
	});
	assert.deepEqual(pollStep(429, `${PROBLEM}rate-limited`, "1"), {
		kind: "WAIT",
		afterMs: POLL_INTERVAL_MS,
	});
	assert.deepEqual(
		pollStep(
			429,
			`${PROBLEM}rate-limited`,
			"Wed, 02 Dec 2026 12:00:00 GMT",
			Date.parse("2026-12-02T11:59:30Z"),
		),
		{
			kind: "WAIT",
			afterMs: 30_000,
		},
	);
});

await test("pollStep: an answer the contract does not name stops the polling", () => {
	for (const [status, reason] of [
		[409, `${PROBLEM}pairing-unavailable`],
		[409, "about:blank"],
		[400, undefined],
		[404, undefined],
		[429, "about:blank"],
		[500, undefined],
	] as const) {
		assert.deepEqual(pollStep(status, reason, null), { kind: "FAILED" });
	}
});

await test("canWait: no poll is planned after the request ends", () => {
	assert.equal(canWait(0, POLL_INTERVAL_MS, 10_000), true);
	assert.equal(canWait(6000, POLL_INTERVAL_MS, 10_000), false);
});
