import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { setImmediate } from "node:timers/promises";

import { createPairingFlow, type PairingState } from "./pairing-flow.ts";

const pairing = {
	pairingId: "12345678-1234-1234-1234-123456789abc",
	userCode: "BCDFGHJK",
	expiresAt: new Date(60_000).toISOString(),
};
const verifier = "x".repeat(43);
const grant = {
	grant: "test-grant",
	expiresAt: new Date(3_600_000).toISOString(),
	account: { name: "Alex" },
	team: { id: "23456789-1234-1234-1234-123456789abc", name: "Team" },
	workspace: { slug: "workspace", name: "Workspace" },
};

function problem(status: number, slug?: string, retryAfter: string | null = null) {
	return {
		kind: "PROBLEM" as const,
		status,
		type: slug === undefined ? undefined : `https://docs.test/errors#${slug}`,
		retryAfter,
	};
}

function fixture(overrides: Partial<Parameters<typeof createPairingFlow>[0]> = {}) {
	let now = 0;
	let timer: { run: () => void | Promise<void>; at: number } | undefined;
	const view: { state: PairingState; opened: string[] } = { state: { kind: "IDLE" }, opened: [] };
	const flow = createPairingFlow({
		codePair: async () => ({ verifier, challenge: "y".repeat(43) }),
		create: async () => ({ kind: "OK", data: pairing }),
		redeem: async () => ({ kind: "OK", data: grant }),
		now: () => now,
		schedule(run, delay) {
			assert.equal(timer, undefined);
			timer = { run, at: now + delay };
			return () => {
				timer = undefined;
			};
		},
		open: (id) => {
			view.opened.push(id);
		},
		render: (state) => {
			view.state = state;
		},
		...overrides,
	});
	return {
		flow,
		view,
		get next() {
			return timer?.at;
		},
		async tick(at = timer?.at ?? now) {
			const due = timer;
			now = at;
			if (due && now >= due.at) {
				timer = undefined;
				await due.run();
			}
		},
	};
}

await test("creates a request, reopens the same page, and polls pending before it connects", async () => {
	let polls = 0;
	const f = fixture({
		create: async (hostKind, challenge) => {
			assert.equal(hostKind, "FIGJAM");
			assert.equal(challenge, "y".repeat(43));
			return { kind: "OK", data: pairing };
		},
		redeem: async (pending) => {
			assert.deepEqual(pending, { ...pairing, verifier });
			polls += 1;
			return polls === 1 ? problem(409, "pairing-pending") : { kind: "OK", data: grant };
		},
	});
	await f.flow.start("FIGJAM");
	assert.equal(f.view.state.kind, "WAITING");
	f.flow.reopen();
	assert.deepEqual(f.view.opened, [pairing.pairingId, pairing.pairingId]);
	assert.equal(f.next, 5000);
	await f.tick(4999);
	assert.equal(polls, 0);
	await f.tick();
	assert.equal(f.view.state.kind, "WAITING");
	assert.equal(f.next, 10_000);
	await f.tick();
	assert.deepEqual(f.view.state, { kind: "CONNECTED", grant });
});

await test("uses the expiry time to tell the two pairing-unavailable cases apart", async () => {
	const ended = fixture({ redeem: async () => problem(404, "pairing-unavailable") });
	await ended.flow.start("FIGMA_DESIGN");
	await ended.tick();
	assert.equal(ended.view.state.kind, "ENDED");
	assert.equal(ended.next, undefined);

	const expired = fixture({
		redeem: async () => {
			await setImmediate();
			return problem(404, "pairing-unavailable");
		},
	});
	await expired.flow.start("FIGMA_DESIGN");
	const inFlight = expired.tick();
	await expired.tick(60_000);
	await inFlight;
	assert.equal(expired.view.state.kind, "EXPIRED");
	assert.equal(expired.next, undefined);
});

await test("honors Retry-After and expires without another poll if the wait is too long", async () => {
	const f = fixture({ redeem: async () => problem(429, "rate-limited", "30") });
	await f.flow.start("FIGJAM");
	await f.tick();
	assert.equal(f.next, 35_000);
	await f.tick();
	assert.equal(f.next, 60_000);
	await f.tick();
	assert.equal(f.view.state.kind, "EXPIRED");
});

await test("Cancel clears the timer and ignores a grant from a poll already in flight", async () => {
	const f = fixture({
		redeem: async () => {
			await setImmediate();
			return { kind: "OK", data: grant };
		},
	});
	await f.flow.start("FIGJAM");
	f.flow.cancel();
	assert.equal(f.next, undefined);

	await f.flow.start("FIGJAM");
	const inFlight = f.tick();
	f.flow.cancel();
	await inFlight;
	assert.equal(f.view.state.kind, "IDLE");
	assert.equal(f.next, undefined);
});

await test("a network failure during creation offers Retry", async () => {
	const f = fixture({
		create: async () => {
			throw new Error("offline");
		},
	});
	await f.flow.start("FIGJAM");
	assert.equal(f.view.state.kind, "CREATE_FAILED");
	assert.deepEqual(f.view.opened, []);
});

await test("no Web Crypto reports the compatibility problem before making a request", async () => {
	const f = fixture({
		codePair: async () => {
			throw new Error("NO_WEB_CRYPTO");
		},
		create: async () => assert.fail("request made without a verifier"),
	});
	await f.flow.start("FIGJAM");
	assert.equal(f.view.state.kind, "NO_WEB_CRYPTO");
});

await test("the panel uses file setup wording for the relaunch button", () => {
	const panel = readFileSync(new URL("ui.html", import.meta.url), "utf8");
	assert.match(panel, /To set up this file: a button on this section/u);
	assert.doesNotMatch(panel, /instructor/iu);
});
