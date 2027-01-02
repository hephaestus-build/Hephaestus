import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { test, type TestContext } from "node:test";
import { setImmediate } from "node:timers/promises";

import type { HostWorkspace } from "./api/types.gen.ts";
import type { SessionState } from "./host-session.ts";
import { createCodePair, pairingLink } from "./pairing.ts";
import {
	createClientSessionStore,
	handleStorageCommand,
	parseSessionMessage,
	parseStorageReply,
	type SavedSession,
	isRecord,
} from "./session-storage.ts";
import { generatedClientLoader } from "./test-client-loader.ts";

const loader = generatedClientLoader();
const { createHostSession, SESSION_REQUEST_TIMEOUT_MS, SUBMIT_TIMEOUT_MS } =
	await import("./host-session.ts");
const { createReviewFlow } = await import("./review-flow.ts");
loader.deregister();

const origin = "https://example.test";
const route = {
	list: "/api/host/workspaces",
	refresh: "/api/host/session/refresh",
	logout: "/api/host/session/logout",
	pair: "/api/host/pairings",
};
const boardKey = "0f6c2a4e-8b1d-4c3f-9e7a-5d2b1c0a9f88";
const pairingId = "10e2a861-3c36-46e6-957f-5b2745342543";
const initial: SavedSession = {
	pairingId,
	revision: 0,
	refreshToken: "sample-refresh",
};
const initialAccess = "sample-access";
const rotated = { accessToken: "sample-access-next", refreshToken: "sample-refresh-next" };

function refreshReply(tokens: { accessToken: string; refreshToken?: string }) {
	return Response.json({
		...tokens,
		accessTokenExpiresAt: "2026-12-10T12:15:00Z",
		sessionExpiresAt: "2027-01-09T12:00:00Z",
	});
}
const autumn: HostWorkspace = {
	slug: "autumn-course",
	name: "Autumn course",
	boardReviews: true,
	managesPractices: false,
};
const winter: HostWorkspace = {
	slug: "winter-course",
	name: "Winter course",
	boardReviews: true,
	managesPractices: false,
};

function clientStorage(saved?: SavedSession) {
	const data = new Map<string, unknown>();
	if (saved !== undefined) {
		data.set(origin, { pairingId: saved.pairingId });
		data.set(`${origin}:${saved.pairingId}:${saved.revision}`, saved);
	}
	return {
		data,
		async getAsync(key: string) {
			return data.get(key);
		},
		setAsync: async (key: string, value: unknown) => {
			data.set(key, value);
		},
		async deleteAsync(key: string) {
			data.delete(key);
		},
		async keysAsync() {
			return [...data.keys()];
		},
	};
}

function barrier() {
	let release: (() => void) | undefined;
	// oxlint-disable-next-line promise/avoid-new -- Pause a storage or network step while the other panel runs.
	const waiting = new Promise<void>((resolve) => {
		release = resolve;
	});
	return { waiting, release: () => release?.() };
}

function includesSpentMark(value: unknown) {
	return typeof value === "object" && value !== null && "spent" in value && value.spent === true;
}

function pauseFirstSpend(t: TestContext, disk: ReturnType<typeof clientStorage>) {
	const reached = barrier();
	const resumeSpend = barrier();
	const set = disk.setAsync;
	let paused = false;
	t.mock.method(disk, "setAsync", async (key: string, value: unknown) => {
		if (includesSpentMark(value) && !paused) {
			paused = true;
			reached.release();
			await resumeSpend.waiting;
		}
		await set(key, value);
	});
	return { reached, resumeSpend };
}

function harness(
	respond: (path: string, request: Request) => Response | Promise<Response>,
	disk = clientStorage(),
) {
	let time = Date.parse("2026-12-10T12:00:00Z");
	let loads = 0;
	let pairing = false;
	const store = createClientSessionStore(disk, origin);
	const requests: { path: string; time: number; origin: string }[] = [];
	const requestOrigins: string[] = [];
	const refreshBodies: unknown[] = [];
	const states: SessionState[] = [];
	const session = createHostSession({
		origin,
		fetch: async (request) => {
			assert.ok(request instanceof Request);
			const url = new URL(request.url);
			const path = url.pathname;
			requestOrigins.push(url.origin);
			requests.push({ path, time, origin: url.origin });
			assert.equal(request.credentials, "omit");
			assert.equal(request.redirect, "error");
			assert.equal(url.search, "");
			if (path === route.refresh) {
				refreshBodies.push(await request.clone().json());
			}
			if (pairing) {
				return path === route.pair
					? Response.json({ pairingId, userCode: "BCDFGHJK", expiresAt: "2026-12-10T12:05:00Z" })
					: refreshReply({ accessToken: initialAccess, refreshToken: initial.refreshToken });
			}
			return respond(path, request);
		},
		store: {
			...store,
			spend: async (owner, revision) => store.spend(owner, revision),
			async read(after) {
				loads += 1;
				return store.read(after);
			},
		},
		crypto: globalThis.crypto,
		now: () => time,
		async wait(delay: number, signal: AbortSignal) {
			await Promise.resolve();
			signal.throwIfAborted();
			time += delay;
		},
		onState: (state) => {
			states.push(state);
		},
	});
	return {
		pair: async () => {
			const openedAt = time;
			pairing = true;
			await session.connect();
			pairing = false;
			time = openedAt;
			requests.length = 0;
			states.splice(0, states.length - 1);
		},
		session,
		requests,
		requestOrigins,
		refreshBodies,
		states,
		store,
		stored: async () => store.read(),
		advance: (delay: number) => {
			time += delay;
		},
		now: () => time,
		loads: () => loads,
	};
}

for (const status of [400, 401]) {
	await test(`refresh ${status} clears the session and leaves a reconnect action`, async () => {
		const { session, pair, requests, states, stored } = harness(
			(path) => new Response(null, { status: path === route.refresh ? status : 401 }),
		);
		await pair();
		assert.equal(await session.listWorkspaces(), undefined);
		assert.deepEqual(states.at(-1), { kind: "reconnect" });
		assert.equal(await stored(), undefined);
		assert.equal(await session.listWorkspaces(), undefined);
		assert.deepEqual(
			requests.map(({ path }) => path),
			[route.list, route.refresh],
		);
	});
}

await test("401 rotates the tokens and retries the original call once", async () => {
	const { session, pair, requests, stored } = harness(async (path, request) => {
		if (path === route.refresh) {
			assert.deepEqual(await request.json(), { refreshToken: initial.refreshToken });
			return refreshReply(rotated);
		}
		return request.headers.get("Authorization") === `Bearer ${rotated.accessToken}`
			? Response.json([autumn])
			: new Response(null, { status: 401 });
	});
	await pair();
	assert.deepEqual(await session.listWorkspaces(), [autumn]);
	assert.deepEqual(await stored(), { pairingId, revision: 1, refreshToken: rotated.refreshToken });
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.list, route.refresh, route.list],
	);
});

await test("two overlapping 401s share one refresh and each retries with its result", async () => {
	let finish: (() => void) | undefined;
	// oxlint-disable-next-line promise/avoid-new -- Hold the response until both original calls reach fetch.
	const pending = new Promise<void>((resolve) => {
		finish = resolve;
	});
	const { session, pair, requests } = harness(async (path, request) => {
		if (path === route.refresh) {
			await pending;
			return refreshReply(rotated);
		}
		return request.headers.get("Authorization") === `Bearer ${rotated.accessToken}`
			? Response.json([autumn])
			: new Response(null, { status: 401 });
	});
	await pair();
	const calls = Promise.all([session.listWorkspaces(), session.listWorkspaces()]);
	await setImmediate();
	assert.equal(requests.filter(({ path }) => path === route.list).length, 2);
	assert.equal(requests.filter(({ path }) => path === route.refresh).length, 1);
	finish?.();
	assert.deepEqual(await calls, [[autumn], [autumn]]);
	assert.equal(requests.filter(({ path }) => path === route.list).length, 4);
	assert.equal(requests.filter(({ path }) => path === route.refresh).length, 1);
});

await test("the next refresh uses only the latest stored secret", async () => {
	const secrets: unknown[] = [];
	let generation = 0;
	let accepted = "";
	const { session, pair, stored } = harness(async (path, request) => {
		if (path === route.refresh) {
			secrets.push(await request.json());
			generation += 1;
			accepted = `sample-access-${generation}`;
			return refreshReply({ accessToken: accepted, refreshToken: `sample-refresh-${generation}` });
		}
		return request.headers.get("Authorization") === `Bearer ${accepted}`
			? Response.json([autumn])
			: new Response(null, { status: 401 });
	});
	await pair();
	assert.deepEqual(await session.listWorkspaces(), [autumn]);
	accepted = "";
	assert.deepEqual(await session.listWorkspaces(), [autumn]);
	assert.deepEqual(secrets, [
		{ refreshToken: initial.refreshToken },
		{ refreshToken: "sample-refresh-1" },
	]);
	const latest = await stored();
	assert.equal(latest?.refreshToken, "sample-refresh-2");
});

const replacement: SavedSession = {
	pairingId: "20e2a861-3c36-46e6-957f-5b2745342543",
	revision: 0,
	refreshToken: "sample-other-refresh",
};

function storedPairingId(value: unknown) {
	assert.ok(typeof value === "object" && value !== null && "pairingId" in value);
	return value.pairingId;
}

function pairingResponse(saved: SavedSession, path: string) {
	if (path === route.pair) {
		return Response.json({
			pairingId: saved.pairingId,
			userCode: "BCDFGHJK",
			expiresAt: "2026-12-10T12:05:00Z",
		});
	}
	return path === `${route.pair}/${saved.pairingId}/session`
		? refreshReply({ accessToken: initialAccess, refreshToken: saved.refreshToken })
		: undefined;
}

await test("a redeemed session that Figma cannot save is logged out once", async (t) => {
	const disk = clientStorage();
	t.mock.method(disk, "setAsync", () => {
		throw new Error("Figma could not save the connection.");
	});
	const { session, requests, states, stored } = harness(async (path, request) => {
		const pairing = pairingResponse(initial, path);
		if (pairing) {
			return pairing;
		}
		assert.equal(path, route.logout);
		assert.deepEqual(await request.json(), { refreshToken: initial.refreshToken });
		return new Response(null, { status: 204 });
	}, disk);
	await session.connect();
	assert.deepEqual(states.at(-1), { kind: "reconnect", pairingChanged: true });
	assert.equal(await stored(), undefined);
	assert.equal(requests.filter(({ path }) => path === route.logout).length, 1);
});

await test("two reconnects that both reach installation revoke the losing redemption", async (t) => {
	const expired = {
		pairingId: "30e2a861-3c36-46e6-957f-5b2745342543",
		revision: 0,
		refreshToken: "sample-expired",
	};
	const disk = clientStorage(expired);
	const aInstalling = barrier();
	const bWroteOwner = barrier();
	const allowAInstall = barrier();
	const allowBAck = barrier();
	const write = disk.setAsync;
	t.mock.method(disk, "setAsync", async (name: string, value: unknown) => {
		if (name === origin && storedPairingId(value) === pairingId) {
			aInstalling.release();
			await allowAInstall.waiting;
		}
		await write(name, value);
		if (name === origin && storedPairingId(value) === replacement.pairingId) {
			bWroteOwner.release();
			await allowBAck.waiting;
		}
	});
	const revoked: unknown[] = [];
	function replyFor(saved: SavedSession) {
		return async (path: string, request: Request) => {
			const pairing = pairingResponse(saved, path);
			if (pairing) {
				return pairing;
			}
			if (path === route.logout) {
				revoked.push(await request.json());
				return new Response(null, { status: 204 });
			}
			if (path === route.refresh) {
				const body: unknown = await request.json();
				assert.ok(typeof body === "object" && body !== null && "refreshToken" in body);
				return body.refreshToken === expired.refreshToken
					? new Response(null, { status: 401 })
					: refreshReply(rotated);
			}
			return Response.json([autumn]);
		};
	}
	const a = harness(replyFor(initial), disk);
	const b = harness(replyFor(replacement), disk);
	await a.session.restore();
	await b.session.restore();
	assert.equal(await a.session.listWorkspaces(), undefined);
	assert.equal(await b.session.listWorkspaces(), undefined);
	assert.deepEqual(a.states.at(-1), { kind: "reconnect" });
	assert.deepEqual(b.states.at(-1), { kind: "reconnect" });
	const aConnect = a.session.connect();
	await aInstalling.waiting;
	const bConnect = b.session.connect();
	await bWroteOwner.waiting;
	allowAInstall.release();
	await aConnect;
	allowBAck.release();
	await bConnect;
	assert.deepEqual(a.states.at(-1), { kind: "connected" });
	assert.deepEqual(b.states.at(-1), { kind: "reconnect", pairingChanged: true });
	assert.deepEqual(revoked, [{ refreshToken: replacement.refreshToken }]);
	assert.deepEqual(await a.stored(), initial);
	assert.equal(disk.data.has(`${origin}:${replacement.pairingId}:0`), false);
	await b.session.connect();
	assert.deepEqual(b.states.at(-1), { kind: "checking" });
	assert.deepEqual(await b.session.listWorkspaces(), [autumn]);
	assert.equal(b.requests.filter(({ path }) => path === route.pair).length, 1);
	assert.deepEqual([...new Set([...a.requestOrigins, ...b.requestOrigins])], [origin]);
	assert.deepEqual(a.refreshBodies, [{ refreshToken: expired.refreshToken }]);
	assert.deepEqual(b.refreshBodies, [{ refreshToken: initial.refreshToken }]);
});

await test("an install displaced after its read-back logs out when it next checks ownership", async (t) => {
	const disk = clientStorage();
	const bBeforeOwner = barrier();
	const allowBOwner = barrier();
	const write = disk.setAsync;
	t.mock.method(disk, "setAsync", async (key: string, value: unknown) => {
		if (key === origin && storedPairingId(value) === replacement.pairingId) {
			bBeforeOwner.release();
			await allowBOwner.waiting;
		}
		await write(key, value);
	});
	const revoked: unknown[] = [];
	const a = harness(async (path, request) => {
		if (path === route.logout) {
			revoked.push(await request.json());
			return new Response(null, { status: 204 });
		}
		return pairingResponse(initial, path) ?? Response.json([autumn]);
	}, disk);
	const b = harness((path) => pairingResponse(replacement, path) ?? Response.json([autumn]), disk);
	const bConnect = b.session.connect();
	await bBeforeOwner.waiting;
	await a.session.connect();
	assert.deepEqual(a.states.at(-1), { kind: "connected" });
	allowBOwner.release();
	await bConnect;
	assert.deepEqual(b.states.at(-1), { kind: "connected" });
	assert.equal(await a.session.listWorkspaces(), undefined);
	assert.deepEqual(a.states.at(-1), { kind: "reconnect" });
	assert.deepEqual(revoked, [{ refreshToken: initial.refreshToken }]);
	assert.equal(disk.data.has(`${origin}:${pairingId}:0`), false);
	assert.deepEqual(await b.session.listWorkspaces(), [autumn]);
	assert.deepEqual(await b.stored(), replacement);
	assert.deepEqual([...new Set([...a.requestOrigins, ...b.requestOrigins])], [origin]);
	assert.deepEqual([a.refreshBodies, b.refreshBodies], [[], []]);
});

await test("install read-back adopts a newer revision of its own pairing", async (t) => {
	const disk = clientStorage();
	const ownerWritten = barrier();
	const finishInstall = barrier();
	const write = disk.setAsync;
	t.mock.method(disk, "setAsync", async (key: string, value: unknown) => {
		await write(key, value);
		if (key === origin) {
			ownerWritten.release();
			await finishInstall.waiting;
		}
	});
	const a = harness((path) => pairingResponse(initial, path) ?? Response.json([autumn]), disk);
	const b = harness(
		(path) => (path === route.refresh ? refreshReply(rotated) : Response.json([autumn])),
		disk,
	);
	const installing = a.session.connect();
	await ownerWritten.waiting;
	await b.session.restore();
	assert.deepEqual(await b.session.listWorkspaces(), [autumn]);
	finishInstall.release();
	await installing;
	assert.deepEqual(a.states.at(-1), { kind: "connected" });
	assert.deepEqual(await a.session.listWorkspaces(), [autumn]);
	assert.deepEqual(a.states.at(-1), { kind: "connected" });
	assert.equal(
		a.requests.some(({ path }) => path === route.logout),
		false,
	);
	assert.deepEqual(a.refreshBodies, []);
	assert.deepEqual(b.refreshBodies, [{ refreshToken: initial.refreshToken }]);
});

await test("an install that displaces a pending rotation makes the losing panel revoke the rotated token", async (t) => {
	const disk = clientStorage(initial);
	const rotationWriting = barrier();
	const allowRotation = barrier();
	const write = disk.setAsync;
	t.mock.method(disk, "setAsync", async (key: string, value: unknown) => {
		if (key === `${origin}:${pairingId}:1`) {
			rotationWriting.release();
			await allowRotation.waiting;
		}
		await write(key, value);
	});
	const revoked: unknown[] = [];
	const a = harness(async (path, request) => {
		if (path === route.logout) {
			revoked.push(await request.json());
			return new Response(null, { status: 204 });
		}
		assert.equal(path, route.refresh);
		return refreshReply(rotated);
	}, disk);
	const b = harness((path) => pairingResponse(replacement, path) ?? Response.json([autumn]), disk);
	await a.session.restore();
	const rotating = a.session.listWorkspaces();
	await rotationWriting.waiting;
	await b.session.restore();
	assert.equal(await b.session.listWorkspaces(), undefined);
	await b.session.connect();
	assert.deepEqual(b.states.at(-1), { kind: "connected" });
	allowRotation.release();
	assert.equal(await rotating, undefined);
	assert.deepEqual(a.states.at(-1), { kind: "reconnect" });
	assert.deepEqual(revoked, [{ refreshToken: rotated.refreshToken }]);
	assert.deepEqual(await b.stored(), replacement);
	assert.deepEqual([...new Set([...a.requestOrigins, ...b.requestOrigins])], [origin]);
	assert.deepEqual(
		[a.refreshBodies, b.refreshBodies],
		[[{ refreshToken: initial.refreshToken }], []],
	);
});

await test("a different stored session logs out the held secret exactly once", async () => {
	const loggedOut: unknown[] = [];
	const { session, pair, store, requests, states, stored } = harness(async (path, request) => {
		assert.equal(path, route.logout);
		loggedOut.push(await request.json());
		return new Response(null, { status: 204 });
	});
	await pair();
	assert.equal(await store.write(replacement), false);
	await store.clear(initial.pairingId);
	assert.equal(await store.write(replacement), true);
	assert.deepEqual(await Promise.all([session.listWorkspaces(), session.listWorkspaces()]), [
		undefined,
		undefined,
	]);
	assert.equal(states.at(-1)?.kind, "reconnect");
	assert.deepEqual(await stored(), replacement);
	await store.write(initial);
	assert.equal(await session.listWorkspaces(), undefined);
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.logout],
	);
	assert.deepEqual(loggedOut, [{ refreshToken: initial.refreshToken }]);
});

await test("a revoked session cannot clear the connection of a different account", async () => {
	const { session, pair, store, states, requests, stored } = harness(async (path) => {
		if (path === route.refresh) {
			await store.clear(initial.pairingId);
			await store.write(replacement);
		}
		return new Response(null, { status: 401 });
	});
	await pair();
	assert.equal(await session.listWorkspaces(), undefined);
	assert.equal(states.at(-1)?.kind, "reconnect");
	assert.deepEqual(await stored(), replacement);
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.list, route.refresh],
	);
});

await test("a second 401 stops the retry and signs out the panel", async () => {
	const { session, pair, requests, states } = harness((path) =>
		path === route.refresh ? refreshReply(rotated) : new Response(null, { status: 401 }),
	);
	await pair();
	assert.equal(await session.listWorkspaces(), undefined);
	assert.deepEqual(states.at(-1), { kind: "reconnect" });
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.list, route.refresh, route.list],
	);
});

await test("a grace reply keeps the spent revision and signs out at expiry without resending it", async () => {
	const { session, pair, requests, stored, advance, states } = harness(async (path, request) => {
		if (path === route.refresh) {
			return refreshReply({ accessToken: rotated.accessToken });
		}
		if (path === route.logout) {
			assert.deepEqual(await request.json(), { refreshToken: initial.refreshToken });
			return new Response(null, { status: 204 });
		}
		return request.headers.get("Authorization") === `Bearer ${rotated.accessToken}`
			? Response.json([autumn])
			: new Response(null, { status: 401 });
	});
	await pair();
	assert.deepEqual(await session.listWorkspaces(), [autumn]);
	assert.deepEqual(await stored(), { ...initial, spent: true });
	advance(900_000);
	assert.equal(await session.listWorkspaces(), undefined);
	assert.deepEqual(states.at(-1), { kind: "reconnect" });
	assert.equal(await stored(), undefined);
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.list, route.refresh, route.list, route.logout],
	);
});

await test("panel A adopts the valid revision that panel B rotated", async () => {
	const disk = clientStorage();
	const next = { accessToken: "sample-access-third", refreshToken: "sample-refresh-third" };
	const a = harness(async (path, request) => {
		if (path === route.refresh) {
			assert.deepEqual(await request.json(), { refreshToken: rotated.refreshToken });
			return refreshReply(next);
		}
		return request.headers.get("Authorization") === `Bearer ${next.accessToken}`
			? Response.json([autumn])
			: new Response(null, { status: 401 });
	}, disk);
	const b = harness(async (path, request) => {
		if (path === route.refresh) {
			assert.deepEqual(await request.json(), { refreshToken: initial.refreshToken });
			return refreshReply(rotated);
		}
		return Response.json([autumn]);
	}, disk);
	await a.pair();
	await b.session.restore();
	assert.deepEqual(await b.session.listWorkspaces(), [autumn]);
	assert.deepEqual(await a.session.listWorkspaces(), [autumn]);
	assert.deepEqual(
		a.requests.map(({ path }) => path),
		[route.list, route.refresh, route.list],
	);
	assert.deepEqual(a.states, [{ kind: "connected" }, { kind: "checking" }, { kind: "connected" }]);
	assert.deepEqual(await a.stored(), { pairingId, revision: 2, refreshToken: next.refreshToken });
});

await test("a lost rotation acknowledgment adopts the newer revision and keeps the new access token", async (t) => {
	const disk = clientStorage(initial);
	const savedFirstRotation = barrier();
	const dropAck = barrier();
	const write = disk.setAsync;
	t.mock.method(disk, "setAsync", async (key: string, value: unknown) => {
		await write(key, value);
		if (key === `${origin}:${pairingId}:1` && !includesSpentMark(value)) {
			savedFirstRotation.release();
			await dropAck.waiting;
			throw new Error("Figma storage acknowledgment was lost.");
		}
	});
	const second = { accessToken: "sample-access-second", refreshToken: "sample-refresh-second" };
	const a = harness((path) => {
		if (path === route.refresh) {
			return refreshReply(rotated);
		}
		assert.equal(path, route.list);
		return Response.json([autumn]);
	}, disk);
	const b = harness(
		(path) => (path === route.refresh ? refreshReply(second) : Response.json([autumn])),
		disk,
	);
	await a.session.restore();
	const check = a.session.listWorkspaces();
	await savedFirstRotation.waiting;
	await b.session.restore();
	assert.deepEqual(await b.session.listWorkspaces(), [autumn]);
	dropAck.release();
	assert.deepEqual(await check, [autumn]);
	assert.deepEqual(a.states, [{ kind: "checking" }, { kind: "connected" }]);
	assert.deepEqual(a.refreshBodies, [{ refreshToken: initial.refreshToken }]);
	assert.deepEqual(b.refreshBodies, [{ refreshToken: rotated.refreshToken }]);
	assert.deepEqual(
		a.requests.map(({ path }) => path),
		[route.refresh, route.list],
	);
});

await test("two panels alternating six calls keep their valid access tokens and rotate once", async () => {
	const disk = clientStorage();
	const valid = new Set([`Bearer ${initialAccess}`, `Bearer ${rotated.accessToken}`]);
	function serve(path: string, request: Request) {
		if (path === route.refresh) {
			return refreshReply(rotated);
		}
		return valid.has(request.headers.get("Authorization") ?? "")
			? Response.json([autumn])
			: new Response(null, { status: 401 });
	}
	const a = harness(serve, disk);
	const b = harness(serve, disk);
	await a.pair();
	await b.session.restore();
	for (let index = 0; index < 3; index += 1) {
		assert.deepEqual(await b.session.listWorkspaces(), [autumn]);
		assert.deepEqual(await a.session.listWorkspaces(), [autumn]);
	}
	assert.deepEqual(a.refreshBodies, []);
	assert.deepEqual(b.refreshBodies, [{ refreshToken: initial.refreshToken }]);
});

await test("a failed rotation save logs out the new secret once even if Figma still holds the old revision", async (t) => {
	const disk = clientStorage(initial);
	const write = disk.setAsync;
	t.mock.method(disk, "setAsync", async (key: string, value: unknown) => {
		if (key === `${origin}:${pairingId}:1`) {
			throw new Error("Figma refused to save the revision.");
		}
		await write(key, value);
	});
	const loggedOut: unknown[] = [];
	const { session, requests, states, stored } = harness(async (path, request) => {
		if (path === route.refresh) {
			return refreshReply(rotated);
		}
		assert.equal(path, route.logout);
		loggedOut.push(await request.json());
		return new Response(null, { status: 204 });
	}, disk);
	await session.restore();
	assert.equal(await session.listWorkspaces(), undefined);
	assert.equal(await session.listWorkspaces(), undefined);
	assert.deepEqual(loggedOut, [{ refreshToken: rotated.refreshToken }]);
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.refresh, route.logout],
	);
	assert.deepEqual(states.at(-1), { kind: "reconnect" });
	assert.equal(await stored(), undefined);
});

await test("a refused spend logs out the held secret once when another pairing took over", async (t) => {
	const disk = clientStorage(initial);
	const loggedOut: unknown[] = [];
	const { session, store, requests, states, stored } = harness(async (path, request) => {
		assert.equal(path, route.logout);
		loggedOut.push(await request.json());
		return new Response(null, { status: 204 });
	}, disk);
	const other = createClientSessionStore(disk, origin);
	const mark = store.spend.bind(store);
	t.mock.method(store, "spend", async (pairing: string, revision: number) => {
		await other.clear(pairing);
		assert.equal(await other.write(replacement), true);
		return mark(pairing, revision);
	});
	await session.restore();
	assert.equal(await session.listWorkspaces(), undefined);
	assert.equal(await session.listWorkspaces(), undefined);
	assert.deepEqual(loggedOut, [{ refreshToken: initial.refreshToken }]);
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.logout],
	);
	assert.deepEqual(states.at(-1), { kind: "reconnect" });
	assert.deepEqual(await stored(), replacement);
});

await test("a refused spend adopts the newer revision of the same pairing without logout", async (t) => {
	const disk = clientStorage(initial);
	const next = { accessToken: "sample-access-third", refreshToken: "sample-refresh-third" };
	const { session, store, requests, refreshBodies } = harness((path) => {
		assert.notEqual(path, route.logout);
		return path === route.refresh ? refreshReply(next) : Response.json([autumn]);
	}, disk);
	const other = createClientSessionStore(disk, origin);
	const mark = store.spend.bind(store);
	t.mock.method(store, "spend", async (id: string, revision: number) => {
		if (revision === 0) {
			assert.equal(
				await other.write({ pairingId: id, revision: 1, refreshToken: rotated.refreshToken }, 0),
				true,
			);
		}
		return mark(id, revision);
	});
	await session.restore();
	assert.deepEqual(await session.listWorkspaces(), [autumn]);
	assert.deepEqual(refreshBodies, [{ refreshToken: rotated.refreshToken }]);
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.refresh, route.list],
	);
});

await test("a stale refresh already on the wire fails closed after the other panel advances twice", async (t) => {
	const disk = clientStorage(initial);
	const { reached, resumeSpend } = pauseFirstSpend(t, disk);
	const bOnWire = barrier();
	const deliverB = barrier();
	const staleOnWire = barrier();
	const deliverStale = barrier();
	const newest = { accessToken: "sample-access-third", refreshToken: "sample-refresh-third" };
	const used = new Set<string>();
	let currentSecret = initial.refreshToken;
	let revoked = false;
	let requireSecondRotation = false;
	async function server(path: string, request: Request) {
		if (revoked) {
			return new Response(null, { status: 401 });
		}
		if (path === route.refresh) {
			const body: unknown = await request.json();
			assert.ok(
				typeof body === "object" &&
					body !== null &&
					"refreshToken" in body &&
					typeof body.refreshToken === "string",
			);
			if (used.has(body.refreshToken)) {
				revoked = true;
				return new Response(null, { status: 401 });
			}
			assert.equal(body.refreshToken, currentSecret);
			used.add(body.refreshToken);
			const next = used.size === 1 ? rotated : newest;
			currentSecret = next.refreshToken;
			return refreshReply(next);
		}
		return request.headers.get("Authorization") === `Bearer ${newest.accessToken}` ||
			!requireSecondRotation
			? Response.json([autumn])
			: new Response(null, { status: 401 });
	}
	const a = harness(async (path, request) => {
		staleOnWire.release();
		await deliverStale.waiting;
		return server(path, request);
	}, disk);
	const b = harness(async (path, request) => {
		bOnWire.release();
		await deliverB.waiting;
		return server(path, request);
	}, disk);
	await a.session.restore();
	await b.session.restore();
	const stale = a.session.listWorkspaces();
	await reached.waiting;
	const bFirst = b.session.listWorkspaces();
	await bOnWire.waiting;
	resumeSpend.release();
	await staleOnWire.waiting;
	deliverB.release();
	assert.deepEqual(await bFirst, [autumn]);
	// Reject B's first access token so it advances a second time before A's request arrives.
	requireSecondRotation = true;
	assert.deepEqual(await b.session.listWorkspaces(), [autumn]);
	deliverStale.release();
	assert.equal(await stale, undefined);
	assert.equal(revoked, true);
	assert.deepEqual(a.states.at(-1), { kind: "reconnect" });
	assert.equal(await a.session.listWorkspaces(), undefined);
	assert.equal(await b.session.listWorkspaces(), undefined);
	assert.deepEqual(b.states.at(-1), { kind: "reconnect" });
	assert.deepEqual([...new Set([...a.requestOrigins, ...b.requestOrigins])], [origin]);
	assert.deepEqual(a.refreshBodies, [{ refreshToken: initial.refreshToken }]);
	assert.deepEqual(b.refreshBodies, [
		{ refreshToken: initial.refreshToken },
		{ refreshToken: rotated.refreshToken },
		{ refreshToken: newest.refreshToken },
	]);
});

await test("a grace reply leaves a concurrent rotation free to save the new secret", async (t) => {
	const disk = clientStorage();
	const { reached, resumeSpend } = pauseFirstSpend(t, disk);
	let replyToGrace: ((response: Response) => void) | undefined;
	let finishWrite: (() => void) | undefined;
	// oxlint-disable-next-line promise/avoid-new -- Interleave the HTTP grace reply and the pending storage write.
	const graceReply = new Promise<Response>((resolve) => {
		replyToGrace = resolve;
	});
	// oxlint-disable-next-line promise/avoid-new -- Hold panel B's revision write until panel A handles grace.
	const pendingWrite = new Promise<void>((resolve) => {
		finishWrite = resolve;
	});
	const set = disk.setAsync;
	const newKey = `${origin}:${pairingId}:1`;
	const writes = t.mock.method(disk, "setAsync", async (key: string, value: unknown) => {
		if (key === newKey) {
			await pendingWrite;
		}
		await set(key, value);
	});
	const a = harness(async (path, request) => {
		if (path === route.refresh) {
			return graceReply;
		}
		return request.headers.get("Authorization") === "Bearer sample-grace-access"
			? Response.json([autumn])
			: new Response(null, { status: 401 });
	}, disk);
	const b = harness(
		(path) => (path === route.refresh ? refreshReply(rotated) : Response.json([autumn])),
		disk,
	);
	await a.pair();
	await b.session.restore();
	const grace = a.session.listWorkspaces();
	await reached.waiting;
	const rotation = b.session.listWorkspaces();
	await setImmediate();
	assert.equal(writes.mock.calls.filter(({ arguments: [key] }) => key === newKey).length, 1);
	assert.equal(disk.data.has(newKey), false);
	resumeSpend.release();
	replyToGrace?.(refreshReply({ accessToken: "sample-grace-access" }));
	assert.deepEqual(await grace, [autumn]);
	assert.deepEqual(await a.stored(), { ...initial, spent: true });
	finishWrite?.();
	assert.deepEqual(await rotation, [autumn]);
	assert.deepEqual(await a.stored(), {
		pairingId,
		revision: 1,
		refreshToken: rotated.refreshToken,
	});
});

await test("a spent record requires reconnect without a refresh request", async () => {
	const { session, requests, states, stored } = harness(
		() => Response.json([autumn]),
		clientStorage({ ...initial, spent: true }),
	);
	await session.restore();
	assert.equal(await session.listWorkspaces(), undefined);
	assert.deepEqual(states.at(-1), { kind: "reconnect" });
	assert.deepEqual(requests, []);
	assert.equal(await stored(), undefined);
});

await test("one storage writer can advance a revision and a clear cannot expose an older secret", async () => {
	const disk = clientStorage(initial);
	const { store } = harness(() => Response.json([autumn]), disk);
	assert.deepEqual(await store.read(), initial);
	const newer = { pairingId, revision: 1, refreshToken: rotated.refreshToken };
	assert.deepEqual(await Promise.all([store.write(newer, 0), store.write(newer, 0)]), [
		true,
		false,
	]);
	disk.data.set(`${origin}:${pairingId}:0`, initial);
	await store.clear(pairingId, 1);
	assert.equal(await store.read(), undefined);
	assert.equal(await store.write(newer, 0), false);
});

function noticeRequired() {
	return Response.json(
		{
			type: "https://docs.hephaestus.build/contributor/api-error-handling#notice-required",
			title: "Notice required",
			status: 428,
			detail: "Complete the current transparency notice first",
			instance: route.list,
			requestId: "request-1",
		},
		{ status: 428, headers: { "Content-Type": "application/problem+json" } },
	);
}

await test("428 notice-required retains the connection and waits for an explicit retry", async () => {
	let approved = false;
	const { session, pair, requests, states, stored } = harness((_path, request) => {
		assert.equal(request.headers.get("Authorization"), `Bearer ${initialAccess}`);
		return approved ? Response.json([autumn]) : noticeRequired();
	});
	await pair();
	assert.equal(await session.listWorkspaces(), undefined);
	await setImmediate();
	assert.deepEqual(states.at(-1), { kind: "notice" });
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.list],
	);
	assert.deepEqual(await stored(), initial);
	assert.equal(await session.listWorkspaces(), undefined);
	assert.equal(states.filter(({ kind }) => kind === "notice").length, 1);
	approved = true;
	assert.deepEqual(await session.listWorkspaces(), [autumn]);
	assert.deepEqual(states.at(-1), { kind: "connected" });
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.list, route.list, route.list],
	);
});

await test("an unrelated 428 keeps the connection without opening the notice", async () => {
	const { session, pair, requests, states, stored } = harness(() =>
		Response.json(
			{ type: "about:blank", detail: "Complete the current transparency notice first" },
			{ status: 428, headers: { "Content-Type": "application/problem+json" } },
		),
	);
	await pair();
	await assert.rejects(session.listWorkspaces(), {
		message: "Hephaestus did not return the expected response.",
	});
	assert.deepEqual(states.at(-1), { kind: "connected" });
	assert.deepEqual(await stored(), initial);
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.list],
	);
});

await test("reopening after a notice loads only the refresh token and shares the first refresh", async () => {
	const before = harness(noticeRequired);
	await before.pair();
	assert.equal(await before.session.listWorkspaces(), undefined);
	assert.deepEqual(before.states.at(-1), { kind: "notice" });

	const after = harness(
		async (path, request) => {
			if (path === route.refresh) {
				assert.deepEqual(await request.json(), { refreshToken: initial.refreshToken });
				return refreshReply(rotated);
			}
			assert.equal(request.headers.get("Authorization"), `Bearer ${rotated.accessToken}`);
			return Response.json([autumn]);
		},
		clientStorage(await before.stored()),
	);
	await after.session.restore();
	assert.deepEqual(after.requests, []);
	assert.deepEqual(after.states, [{ kind: "checking" }]);
	assert.deepEqual(
		await Promise.all([after.session.listWorkspaces(), after.session.listWorkspaces()]),
		[[autumn], [autumn]],
	);
	assert.equal(after.loads(), 4);
	assert.deepEqual(after.states.at(-1), { kind: "connected" });
	assert.deepEqual(
		after.requests.map(({ path }) => path),
		[route.refresh, route.list, route.list],
	);
});

await test("an offline refresh requires reconnect instead of sending the same secret again", async () => {
	const { session, pair, requests, states, stored } = harness((path) => {
		if (path === route.refresh) {
			throw new TypeError("Network request failed");
		}
		return new Response(null, { status: 401 });
	});
	await pair();
	assert.equal(await session.listWorkspaces(), undefined);
	assert.equal(await session.listWorkspaces(), undefined);
	assert.deepEqual(states.at(-1), { kind: "reconnect" });
	assert.equal(await stored(), undefined);
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.list, route.refresh],
	);
});

await test("an offline refresh with a failed clear retries the clear before loading again", async (t) => {
	const disk = clientStorage(initial);
	const write = disk.setAsync;
	let failed = false;
	t.mock.method(disk, "setAsync", async (key: string, value: unknown) => {
		if (key === `${origin}:${pairingId}:0` && !includesSpentMark(value) && !failed) {
			failed = true;
			throw new Error("Figma storage could not clear the session.");
		}
		await write(key, value);
	});
	const { session, states, refreshBodies } = harness(() => {
		throw new TypeError("Network request failed");
	}, disk);
	await session.restore();
	await assert.rejects(session.listWorkspaces(), /could not clear/u);
	assert.deepEqual(states.at(-1), { kind: "reconnect" });
	assert.deepEqual(disk.data.get(`${origin}:${pairingId}:0`), { ...initial, spent: true });
	await session.restore();
	assert.deepEqual(disk.data.get(`${origin}:${pairingId}:0`), { pairingId, revision: 0 });
	assert.deepEqual(states.at(-1), { kind: "disconnected" });
	assert.equal(await session.listWorkspaces(), undefined);
	assert.deepEqual(refreshBodies, [{ refreshToken: initial.refreshToken }]);
});

await test("a failed write-ahead spent mark sends no refresh request", async (t) => {
	const disk = clientStorage(initial);
	const write = disk.setAsync;
	t.mock.method(disk, "setAsync", async (key: string, value: unknown) => {
		if (includesSpentMark(value)) {
			throw new Error("Figma storage could not mark the revision.");
		}
		await write(key, value);
	});
	const { session, requests, states, stored } = harness(() => Response.json([autumn]), disk);
	await session.restore();
	assert.equal(await session.listWorkspaces(), undefined);
	assert.equal(await session.listWorkspaces(), undefined);
	assert.deepEqual(states.at(-1), { kind: "reconnect" });
	assert.deepEqual(requests, []);
	assert.deepEqual(await stored(), initial);
});

await test("a fresh panel never resends a rotation whose reply and storage clear both failed", async (t) => {
	const disk = clientStorage(initial);
	const key = `${origin}:${pairingId}:0`;
	const write = disk.setAsync;
	t.mock.method(disk, "setAsync", async (name: string, value: unknown) => {
		if (name === key && !includesSpentMark(value)) {
			throw new Error("Figma storage clear failed.");
		}
		await write(name, value);
	});
	const used = new Set<string>();
	const server = async (path: string, request: Request) => {
		assert.equal(path, route.refresh);
		const body: unknown = await request.json();
		assert.deepEqual(body, { refreshToken: initial.refreshToken });
		assert.equal(used.has(initial.refreshToken), false);
		used.add(initial.refreshToken);
		assert.deepEqual(disk.data.get(key), { ...initial, spent: true });
		throw new TypeError("The rotation succeeded but its response was lost.");
	};
	const a = harness(server, disk);
	await a.session.restore();
	await assert.rejects(a.session.listWorkspaces(), /storage clear failed/u);
	const b = harness(server, disk);
	await b.session.restore();
	await assert.rejects(b.session.listWorkspaces(), /storage clear failed/u);
	assert.deepEqual(a.states.at(-1), { kind: "reconnect" });
	assert.deepEqual(b.states.at(-1), { kind: "reconnect" });
	assert.deepEqual(a.refreshBodies, [{ refreshToken: initial.refreshToken }]);
	assert.deepEqual(b.requests, []);
});

await test("a refused logout after abort sends the spent secret only for logout", async () => {
	const dispatched = barrier();
	const noReply = barrier();
	let inFlight: AbortSignal | undefined;
	const logoutBodies: unknown[] = [];
	const { session, states, stored, refreshBodies } = harness(async (path, request) => {
		if (path === route.refresh) {
			inFlight = request.signal;
			dispatched.release();
			await noReply.waiting;
			throw new Error("The refresh was aborted.");
		}
		assert.equal(path, route.logout);
		logoutBodies.push(await request.json());
		return new Response(null, { status: 503 });
	}, clientStorage(initial));
	await session.restore();
	const refresh = assert.rejects(session.listWorkspaces(), { name: "AbortError" });
	await dispatched.waiting;
	await assert.rejects(session.logout(), /did not sign out/u);
	noReply.release();
	await refresh;
	assert.equal(inFlight?.aborted, true);
	assert.deepEqual(states.at(-1), { kind: "reconnect" });
	assert.equal(await stored(), undefined);
	assert.equal(await session.listWorkspaces(), undefined);
	assert.deepEqual(refreshBodies, [{ refreshToken: initial.refreshToken }]);
	assert.deepEqual(logoutBodies, [{ refreshToken: initial.refreshToken }]);
});

for (const { status, retryAfter, delay } of [
	{ status: 429, retryAfter: "3", delay: 3000 },
	{ status: 503, retryAfter: undefined, delay: 5000 },
]) {
	const refusal = () =>
		new Response(null, {
			status,
			headers: retryAfter === undefined ? undefined : { "Retry-After": retryAfter },
		});

	await test(`refresh ${status} backs off and succeeds without reconnecting`, async () => {
		let attempts = 0;
		const { session, pair, now, requests, states, refreshBodies } = harness((path, request) => {
			if (path === route.refresh) {
				attempts += 1;
				return attempts === 1 ? refusal() : refreshReply(rotated);
			}
			return request.headers.get("Authorization") === `Bearer ${rotated.accessToken}`
				? Response.json([autumn])
				: new Response(null, { status: 401 });
		});
		await pair();
		const start = now();
		assert.deepEqual(await session.listWorkspaces(), [autumn]);
		assert.deepEqual(states, [{ kind: "connected" }, { kind: "checking" }, { kind: "connected" }]);
		assert.deepEqual(
			requests.map(({ path, time }) => [path, time - start]),
			[
				[route.list, 0],
				[route.refresh, 0],
				[route.refresh, delay],
				[route.list, delay],
			],
		);
		assert.deepEqual(
			refreshBodies,
			Array.from({ length: 2 }, () => ({ refreshToken: initial.refreshToken })),
		);
	});

	await test(`refresh ${status} until access expiry logs out once and then shows Reconnect`, async () => {
		const logoutBodies: unknown[] = [];
		const { session, pair, now, advance, requests, states, stored } = harness(
			async (path, request) => {
				if (path === route.refresh) {
					return refusal();
				}
				if (path === route.logout) {
					logoutBodies.push(await request.json());
					return new Response(null, { status: 204 });
				}
				return new Response(null, { status: 401 });
			},
		);
		await pair();
		const remaining = 7500;
		advance(900_000 - remaining);
		const start = now();
		assert.equal(await session.listWorkspaces(), undefined);
		assert.equal(await session.listWorkspaces(), undefined);
		assert.deepEqual(states.at(-1), { kind: "reconnect" });
		assert.deepEqual(logoutBodies, [{ refreshToken: initial.refreshToken }]);
		assert.equal(await stored(), undefined);
		assert.deepEqual(
			requests.filter(({ path }) => path === route.refresh).map(({ time }) => time - start),
			delay === 3000 ? [0, 3000, 6000] : [0, 5000],
		);
		assert.deepEqual(requests.at(-1), { path: route.logout, time: start + remaining, origin });
	});
}

await test("a lost release acknowledgment cannot clear another panel's spend or resend its secret", async (t) => {
	const disk = clientStorage();
	const releaseApplied = barrier();
	const loseAcknowledgment = barrier();
	const bOnWire = barrier();
	const finishB = barrier();
	const write = disk.setAsync;
	const key = `${origin}:${pairingId}:0`;
	let releaseExpected = false;
	let releaseWrites = 0;
	t.mock.method(disk, "setAsync", async (name: string, value: unknown) => {
		await write(name, value);
		if (releaseExpected && name === key && !includesSpentMark(value)) {
			releaseWrites += 1;
			if (releaseWrites === 1) {
				releaseApplied.release();
				await loseAcknowledgment.waiting;
				throw new Error("Figma did not acknowledge the release.");
			}
		}
	});
	let aRefreshes = 0;
	const a = harness((path, request) => {
		if (path === route.refresh) {
			aRefreshes += 1;
			return aRefreshes === 1 ? new Response(null, { status: 429 }) : refreshReply(rotated);
		}
		return request.headers.get("Authorization") === `Bearer ${rotated.accessToken}`
			? Response.json([autumn])
			: new Response(null, { status: 401 });
	}, disk);
	const b = harness(async (path) => {
		if (path === route.refresh) {
			bOnWire.release();
			await finishB.waiting;
			return refreshReply(rotated);
		}
		return Response.json([autumn]);
	}, disk);
	await a.pair();
	releaseExpected = true;
	const aCheck = a.session.listWorkspaces();
	await releaseApplied.waiting;
	await b.session.restore();
	const bCheck = b.session.listWorkspaces();
	await bOnWire.waiting;
	assert.deepEqual(disk.data.get(key), { ...initial, spent: true });
	loseAcknowledgment.release();
	try {
		const result = await aCheck;
		assert.deepEqual(a.refreshBodies, [{ refreshToken: initial.refreshToken }]);
		assert.deepEqual(b.refreshBodies, [{ refreshToken: initial.refreshToken }]);
		assert.equal(releaseWrites, 1);
		assert.deepEqual(disk.data.get(key), { ...initial, spent: true });
		assert.deepEqual(
			a.requests.map(({ path }) => path),
			[route.list, route.refresh],
		);
		assert.equal(result, undefined);
		assert.deepEqual(a.states.at(-1), { kind: "reconnect" });
	} finally {
		finishB.release();
		await bCheck;
	}
});

for (const restoring of [false, true]) {
	await test(`a one-day Retry-After is capped at 30 seconds on ${restoring ? "restore" : "refresh"}`, async () => {
		let attempts = 0;
		const { session, pair, now, requests } = harness(
			(path, request) => {
				if (path === route.refresh) {
					attempts += 1;
					return attempts === 1
						? new Response(null, { status: 503, headers: { "Retry-After": "86400" } })
						: refreshReply(rotated);
				}
				return request.headers.get("Authorization") === `Bearer ${rotated.accessToken}`
					? Response.json([autumn])
					: new Response(null, { status: 401 });
			},
			restoring ? clientStorage(initial) : clientStorage(),
		);
		if (restoring) {
			await session.restore();
		} else {
			await pair();
		}
		const start = now();
		assert.deepEqual(await session.listWorkspaces(), [autumn]);
		assert.deepEqual(
			requests.filter(({ path }) => path === route.refresh).map(({ time }) => time - start),
			[0, 30_000],
		);
	});
}

await test("a 401 shows Checking throughout a throttled refresh retry", async () => {
	const retryStarted = barrier();
	const finishRetry = barrier();
	let attempts = 0;
	const { session, pair, states } = harness(async (path, request) => {
		if (path === route.refresh) {
			attempts += 1;
			if (attempts === 1) {
				return new Response(null, { status: 429 });
			}
			retryStarted.release();
			await finishRetry.waiting;
			return refreshReply(rotated);
		}
		return request.headers.get("Authorization") === `Bearer ${rotated.accessToken}`
			? Response.json([autumn])
			: new Response(null, { status: 401 });
	});
	await pair();
	assert.deepEqual(states, [{ kind: "connected" }]);
	const check = session.listWorkspaces();
	await retryStarted.waiting;
	try {
		assert.deepEqual(states, [{ kind: "connected" }, { kind: "checking" }]);
	} finally {
		finishRetry.release();
	}
	assert.deepEqual(await check, [autumn]);
	assert.deepEqual(states, [{ kind: "connected" }, { kind: "checking" }, { kind: "connected" }]);
});

await test("retry after rate limiting adopts a newer revision instead of resending the old secret", async (t) => {
	const disk = clientStorage();
	const released = barrier();
	const continueAfterRelease = barrier();
	const write = disk.setAsync;
	let releaseExpected = false;
	t.mock.method(disk, "setAsync", async (key: string, value: unknown) => {
		await write(key, value);
		if (releaseExpected && key === `${origin}:${pairingId}:0` && !includesSpentMark(value)) {
			releaseExpected = false;
			released.release();
			await continueAfterRelease.waiting;
		}
	});
	const next = { accessToken: "sample-third-access", refreshToken: "sample-third-refresh" };
	let aRefreshes = 0;
	const a = harness((path, request) => {
		if (path === route.refresh) {
			aRefreshes += 1;
			return aRefreshes === 1 ? new Response(null, { status: 429 }) : refreshReply(next);
		}
		return request.headers.get("Authorization") === `Bearer ${next.accessToken}`
			? Response.json([autumn])
			: new Response(null, { status: 401 });
	}, disk);
	const b = harness(
		(path) => (path === route.refresh ? refreshReply(rotated) : Response.json([autumn])),
		disk,
	);
	await a.pair();
	releaseExpected = true;
	const check = a.session.listWorkspaces();
	await released.waiting;
	await b.session.restore();
	assert.deepEqual(await b.session.listWorkspaces(), [autumn]);
	continueAfterRelease.release();
	assert.deepEqual(await check, [autumn]);
	assert.deepEqual(a.refreshBodies, [
		{ refreshToken: initial.refreshToken },
		{ refreshToken: rotated.refreshToken },
	]);
	assert.deepEqual(a.states, [{ kind: "connected" }, { kind: "checking" }, { kind: "connected" }]);
	assert.equal(
		a.requests.some(({ path }) => path === route.logout),
		false,
	);
});

await test("release is conditional on the same pairing, revision, spent mark, and secret", async () => {
	const { store } = harness(() => Response.json([autumn]), clientStorage(initial));
	assert.equal(await store.release(initial), false);
	assert.equal(await store.spend(pairingId, initial.revision), true);
	assert.equal(await store.release({ ...initial, refreshToken: rotated.refreshToken }), false);
	assert.equal(await store.release({ ...initial, revision: 1 }), false);
	assert.equal(await store.release(replacement), false);
	assert.deepEqual(await store.read(), { ...initial, spent: true });
	assert.equal(await store.release(initial), true);
	assert.deepEqual(await store.read(), initial);
});

await test("a rate limit on restore keeps the saved connection when there is no access expiry", async () => {
	const { session, requests, states, stored } = harness(
		() => new Response(null, { status: 503 }),
		clientStorage(initial),
	);
	await session.restore();
	await assert.rejects(session.listWorkspaces(), /could not check/u);
	assert.deepEqual(states, [{ kind: "checking" }]);
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.refresh, route.refresh],
	);
	assert.deepEqual(await stored(), initial);
});

await test("an invalid successful refresh reply clears the attempted secret", async () => {
	const { session, requests, stored, states } = harness(
		() => Response.json(rotated),
		clientStorage(initial),
	);
	await session.restore();
	assert.equal(await session.listWorkspaces(), undefined);
	assert.deepEqual(states.at(-1), { kind: "reconnect" });
	assert.equal(await stored(), undefined);
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.refresh],
	);
});

await test("a stalled refresh aborts at its deadline and never resends", async (t) => {
	t.mock.timers.enable({ apis: ["setTimeout"] });
	let pendingSignal: AbortSignal | undefined;
	const { session, requests, stored, states } = harness(async (_path, request) => {
		pendingSignal = request.signal;
		// oxlint-disable-next-line promise/avoid-new -- Simulate a fetch that never settles, including on abort.
		return new Promise<Response>(() => {
			/* The transport sends no reply. */
		});
	}, clientStorage(initial));
	await session.restore();
	const pending = session.listWorkspaces();
	await setImmediate();
	assert.equal(pendingSignal?.aborted, false);
	t.mock.timers.tick(SESSION_REQUEST_TIMEOUT_MS);
	assert.equal(await pending, undefined);
	assert.equal(pendingSignal.aborted, true);
	assert.equal(await session.listWorkspaces(), undefined);
	assert.equal(await stored(), undefined);
	assert.deepEqual(states.at(-1), { kind: "reconnect" });
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.refresh],
	);
});

await test("main deletes a legacy record before acknowledging the load", async () => {
	const disk = clientStorage();
	disk.data.set(origin, { ...initial, accessToken: initialAccess });
	const { store } = harness(() => Response.json([autumn]), disk);
	assert.deepEqual(await handleStorageCommand(store, { type: "session-load" }), {
		type: "session-loaded",
		session: undefined,
	});
	assert.deepEqual([...disk.data], []);
});

await test("installing a new pairing removes the previous pairing's closed and removed-revision keys", async () => {
	const disk = clientStorage(initial);
	const { store } = harness(() => Response.json([autumn]), disk);
	await store.clear(initial.pairingId);
	await store.clear(initial.pairingId, initial.revision);
	assert.deepEqual(disk.data.get(`${origin}:${pairingId}:closed`), true);
	assert.ok(disk.data.has(`${origin}:${pairingId}:0`));
	assert.equal(await store.write(replacement), true);
	assert.equal(disk.data.has(`${origin}:${pairingId}:closed`), false);
	assert.equal(disk.data.has(`${origin}:${pairingId}:0`), false);
	assert.deepEqual(await store.read(), replacement);
});

await test("a call names the workspace, and the board by its key", async () => {
	const { session, pair, requests } = harness((path, request) => {
		if (request.method === "DELETE") {
			return new Response(null, { status: 204 });
		}
		return Response.json(path === route.list ? [autumn, winter] : []);
	});
	await pair();
	assert.deepEqual(await session.listWorkspaces(), [autumn, winter]);
	assert.deepEqual(await session.listWorkflows(winter.slug), { ok: true, value: [] });
	assert.deepEqual(await session.listReviews(winter.slug, boardKey), { ok: true, value: [] });
	const deletion = await session.deleteBoard(boardKey);
	assert.equal(deletion?.ok, true);
	assert.deepEqual(
		requests.map(({ path }) => path),
		[
			route.list,
			"/api/workspaces/winter-course/host/workflows",
			`/api/workspaces/winter-course/host/boards/${boardKey}/reviews`,
			`/api/host/captures/${boardKey}`,
		],
	);
});

for (const header of ["7", "Thu, 10 Dec 2026 12:00:07 GMT"]) {
	await test(`429 waits through Retry-After ${header}`, async () => {
		let calls = 0;
		const { session, pair, requests, now } = harness(() => {
			calls += 1;
			return calls === 1
				? new Response(null, { status: 429, headers: { "Retry-After": header } })
				: Response.json([autumn]);
		});
		await pair();
		const start = now();
		assert.deepEqual(await session.listWorkspaces(), [autumn]);
		assert.deepEqual(
			requests.map(({ time }) => time - start),
			[0, 7000],
		);
	});
}

await test("pairing uses S256, polls and stores the grant, then sign-out ends it", async () => {
	let challenge: string | undefined;
	let redeems = 0;
	const { session, requests, states, stored } = harness(async (path, request) => {
		const body: unknown = await request.json();
		assert.ok(typeof body === "object" && body !== null);
		if (path === route.pair) {
			assert.ok("codeChallenge" in body && typeof body.codeChallenge === "string");
			challenge = body.codeChallenge;
			assert.deepEqual(body, {
				clientKind: "FIGMA_PLUGIN",
				codeChallenge: challenge,
				codeChallengeMethod: "S256",
				deviceLabel: "Figma",
			});
			return Response.json(
				{ pairingId, userCode: "BCDFGHJK", expiresAt: "2026-12-10T12:05:00Z" },
				{ status: 201 },
			);
		}
		if (path === route.logout) {
			assert.deepEqual(body, { refreshToken: rotated.refreshToken });
			return new Response(null, { status: 204 });
		}
		assert.equal(path, `${route.pair}/${pairingId}/session`);
		assert.ok("codeVerifier" in body && typeof body.codeVerifier === "string");
		assert.equal(createHash("sha256").update(body.codeVerifier).digest("base64url"), challenge);
		redeems += 1;
		if (redeems === 1) {
			return Response.json({ status: "PENDING" }, { status: 202 });
		}
		if (redeems === 2) {
			return Response.json(
				{ type: "https://example.test/problems#concurrent-modification" },
				{ status: 409 },
			);
		}
		if (redeems === 3) {
			return new Response(null, { status: 429, headers: { "Retry-After": "2" } });
		}
		return refreshReply(rotated);
	});
	await session.connect();
	assert.deepEqual(states, [
		{ kind: "connecting" },
		{ kind: "approval", pairingId, userCode: "BCDFGHJK" },
		{ kind: "connecting" },
		{ kind: "connected" },
	]);
	assert.deepEqual(await stored(), { pairingId, revision: 0, refreshToken: rotated.refreshToken });
	const start = requests[0]?.time ?? 0;
	assert.deepEqual(
		requests.map(({ time }) => time - start),
		[0, 5000, 10_000, 15_000, 17_000],
	);
	await session.logout();
	assert.equal(states.at(-1)?.kind, "disconnected");
	assert.equal(await stored(), undefined);
	assert.equal(await session.listWorkspaces(), undefined);
	assert.equal(requests.at(-1)?.path, route.logout);
});

for (const { description, header } of [
	{ description: "zero seconds", header: "0" },
	{ description: "a past HTTP date", header: "Thu, 10 Dec 2026 11:59:59 GMT" },
]) {
	await test(`a redeem 429 with Retry-After of ${description} waits one second`, async () => {
		const redeemPath = `${route.pair}/${pairingId}/session`;
		let throttled = false;
		const { session, requests, now } = harness((path) => {
			if (path === redeemPath && !throttled) {
				throttled = true;
				return new Response(null, { status: 429, headers: { "Retry-After": header } });
			}
			return pairingResponse(initial, path) ?? new Response(null, { status: 500 });
		});
		const start = now();
		await session.connect();
		assert.deepEqual(
			requests.filter(({ path }) => path === redeemPath).map(({ time }) => time - start),
			[5000, 6000],
		);
	});
}

for (const { status, slug, name } of [
	{ status: 404, slug: "pairing-unavailable", name: "PairingExpiredError" },
	{ status: 404, slug: "unrelated", name: "Error" },
	{ status: 409, slug: "unrelated", name: "Error" },
]) {
	await test(`redeem ${status} ${slug} stops polling`, async () => {
		const { session, requests, stored } = harness((path) => {
			if (path === route.pair) {
				return Response.json({
					pairingId,
					userCode: "BCDFGHJK",
					expiresAt: "2026-12-10T12:05:00Z",
				});
			}
			return Response.json({ type: `https://example.test/problems#${slug}` }, { status });
		});
		await assert.rejects(session.connect(), { name });
		assert.deepEqual(
			requests.map(({ path }) => path),
			[route.pair, `${route.pair}/${pairingId}/session`],
		);
		assert.equal(await stored(), undefined);
	});
}

await test("only the dedicated storage load reply carries a refresh token into the panel", async () => {
	const { store } = harness(() => Response.json([]));
	assert.equal(
		parseSessionMessage({
			type: "session-store",
			id: 1,
			session: initial,
			expectedRevision: "zero",
		}),
		undefined,
	);
	const storeMessage = parseSessionMessage({
		type: "session-store",
		id: 1,
		session: { ...initial, accessToken: initialAccess },
	});
	assert.equal(storeMessage?.type, "session-store");
	assert.deepEqual(storeMessage, {
		type: "session-store",
		id: 1,
		session: initial,
		expectedRevision: undefined,
	});
	assert.deepEqual(await handleStorageCommand(store, storeMessage), {
		type: "session-stored",
		current: true,
	});

	const checked = await handleStorageCommand(store, { type: "session-check", pairingId });
	assert.deepEqual(checked, { type: "session-checked", current: true });
	assert.equal(parseStorageReply({ ...checked, id: 2, session: initial }), undefined);

	const loaded = await handleStorageCommand(store, { type: "session-load" });
	assert.deepEqual(parseStorageReply({ ...loaded, id: 3 }), {
		type: "session-loaded",
		id: 3,
		session: initial,
	});
	assert.equal(
		parseStorageReply({
			type: "session-loaded",
			id: 3,
			session: { pairingId, accessToken: initialAccess },
		}),
		undefined,
	);
	assert.deepEqual(await handleStorageCommand(store, { type: "session-clear", pairingId }), {
		type: "session-cleared",
	});
	assert.equal(await store.read(), undefined);
});

await test("an instance redirect is refused without sending credentials to its location", async () => {
	const { session, pair, requests } = harness(() =>
		Response.redirect("https://elsewhere.test/collect", 307),
	);
	await pair();
	await assert.rejects(session.listWorkspaces());
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.list],
	);
});

await test("Web Crypto supplies the verifier in a frame without subtle crypto", () => {
	const { verifier, challenge } = createCodePair({
		getRandomValues: globalThis.crypto.getRandomValues.bind(globalThis.crypto),
	});
	assert.match(verifier, /^[\w-]{43}$/u);
	assert.equal(challenge, createHash("sha256").update(verifier).digest("base64url"));
	assert.notEqual(createCodePair(globalThis.crypto).verifier, verifier);
	assert.throws(() => createCodePair(undefined), /Web Crypto/u);
	assert.equal(new URL(pairingLink(origin, pairingId)).search, `?request=${pairingId}`);
});

const hostPath = "/api/workspaces/autumn-course/host";
const versionId = "6f1f4f55-f0e5-45fc-b4f6-51c1c5fd6c11";
const reviewId = "a2f4a5f0-8a36-4a3e-9d58-3c0a7d4b7a2e";
const submitted = {
	created: true,
	capturedAt: "2026-12-10T12:00:00Z",
	expiresAt: "2027-03-01T00:00:00Z",
	versionId,
};
const draft = {
	requestKey: versionId,
	kind: "figma.board",
	normalizer: "n/1",
	document: "e30=",
	sourceKey: boardKey,
	extent: "WHOLE_PAGE",
} as const;
const asked = { versionId, workflows: ["one-flow"] };
const problemBody = (slug: string, status: number, detail = "The server's words.") => ({
	type: `https://docs.hephaestus.build/contributor/api-error-handling#${slug}`,
	title: "Problem",
	status,
	detail,
});
const problem = (slug: string, status: number, headers: Record<string, string> = {}) =>
	Response.json(problemBody(slug, status), {
		status,
		headers: { "Content-Type": "application/problem+json", ...headers },
	});

await test("a list with a wrong entry is refused, not shown in part", async () => {
	const workflow = { key: "one-flow", name: "Show one flow" };
	const answers = [[workflow], [workflow, { key: 2, name: "Name each step" }], {}];
	const { session, pair } = harness(() => Response.json(answers.shift()));
	await pair();
	assert.deepEqual(await session.listWorkflows(autumn.slug), { ok: true, value: [workflow] });
	await assert.rejects(session.listWorkflows(autumn.slug), /expected response/u);
	await assert.rejects(session.listWorkflows(autumn.slug), /expected response/u);
});

await test("a submission sends the draft with its request key and returns the stored version", async () => {
	const bodies: unknown[] = [];
	const { session, pair, requests } = harness(async (_path, request) => {
		bodies.push(await request.json());
		assert.equal(request.headers.get("Authorization"), `Bearer ${initialAccess}`);
		return Response.json(submitted, { status: 201 });
	});
	await pair();
	assert.deepEqual(await session.submitBoard(autumn.slug, draft), {
		ok: true,
		value: submitted,
	});
	assert.deepEqual(bodies, [draft]);
	assert.deepEqual(
		requests.map(({ path }) => path),
		[`${hostPath}/submissions`],
	);
});

await test("a refused call returns its kind, the server's detail and when to ask again", async () => {
	const answers = [
		() => problem("request-key-reused", 409),
		() => problem("too-many-requests", 429, { "Retry-After": "30" }),
		// A problem without a `type` has the type `about:blank` (RFC 9457), and its detail still reaches the caller.
		() =>
			Response.json(
				{ title: "Unprocessable Content", status: 422, detail: "The setup was withdrawn." },
				{ status: 422 },
			),
		() => Response.json({ message: "not a problem" }, { status: 502 }),
	];
	const { session, pair, now } = harness(
		() => answers.shift()?.() ?? new Response(null, { status: 500 }),
	);
	await pair();
	const start = now();
	assert.deepEqual(await session.submitBoard(autumn.slug, draft), {
		ok: false,
		problem: { status: 409, slug: "request-key-reused", detail: "The server's words." },
	});
	const limited = await session.requestReview(autumn.slug, asked);
	assert.deepEqual(limited, {
		ok: false,
		problem: {
			status: 429,
			slug: "too-many-requests",
			detail: "The server's words.",
			retryAfterMs: 30_000,
		},
	});
	assert.equal(now(), start, "the caller gets the 429 at once");
	assert.deepEqual(await session.requestReview(autumn.slug, asked), {
		ok: false,
		problem: { status: 422, detail: "The setup was withdrawn." },
	});
	assert.deepEqual(await session.readReview(autumn.slug, boardKey, reviewId), {
		ok: false,
		problem: { status: 502 },
	});
});

await test("board history checks reference availability, identity and the shallow place", async () => {
	const summary = {
		reviewId,
		createdAt: "2026-12-01T10:00:00Z",
		statusText: "Ready",
		closed: true,
	};
	const visible = {
		availability: "AVAILABLE",
		id: "17",
		kind: "figma.board",
		origin: { provider: "FIGMA", sourceKey: "submission:FIGMA", name: "Figma" },
		noun: { one: "board", many: "boards" },
	};
	const unavailable = { availability: "UNAVAILABLE" };
	const valid = [visible, unavailable, { ...visible, availability: "REMOVED", place: unavailable }];
	const invalid = [
		undefined,
		{ ...unavailable, title: "Hidden" },
		{ ...visible, origin: { ...visible.origin, sourceKey: undefined } },
		{ ...visible, availability: "REMOVED", url: "https://example.com" },
		{ ...visible, place: { ...visible, place: unavailable } },
		{ ...visible, state: { code: "NEW", name: "New", observedAt: "invalid" } },
		{ ...visible, traits: ["DRAFT"] },
	];
	const answers = [...valid, ...invalid].map((reference) => [{ ...summary, reference }]);
	const { session, pair } = harness(() => Response.json(answers.shift()));
	await pair();
	for (const reference of valid) {
		assert.deepEqual(await session.listReviews(autumn.slug, boardKey), {
			ok: true,
			value: [{ ...summary, reference }],
		});
	}
	while (answers.length > 0) {
		await assert.rejects(session.listReviews(autumn.slug, boardKey), /expected response/u);
	}
});

await test("a review request and a review read check what the server answers", async () => {
	const finding = {
		findingVersionId: "p-1",
		severity: "FUTURE_SEVERITY",
		severityText: "Important",
		statement: "Nobody returns the cup.",
		checkIds: ["o-1"],
		citations: [],
	};
	const check = {
		checkId: "o-1",
		question: "Does somebody return the cup?",
		recordedAt: "2026-12-01T10:00:00Z",
		outcome: "FUTURE_OUTCOME",
		answerText: "Nobody",
		citations: [],
	};
	const summary = {
		reviewId,
		reference: { availability: "UNAVAILABLE" },
		createdAt: "2026-12-01T10:00:00Z",
		statusText: "Ready",
		closed: true,
		feedback: {
			feedbackId: "f-1",
			text: "Return the cup.",
			writtenAt: "2026-12-01T10:01:00Z",
			findingVersionIds: ["p-1"],
		},
	};
	const review = { review: summary, checks: [check], findings: [finding] };
	const answers = [
		{ reviewId },
		{},
		review,
		{ ...review, checks: [{ ...check, outcome: 1 }] },
		{ ...review, checks: [{ ...check, answerText: undefined }] },
		{ ...review, findings: [{ ...finding, severity: false }] },
		{ ...review, findings: undefined },
		{ ...review, review: { ...summary, closed: undefined } },
		{
			...review,
			review: { ...summary, feedback: { ...summary.feedback, findingVersionIds: [1] } },
		},
		{ ...review, checksText: 7 },
		{ ...review, notReadText: 1 },
	];
	const { session, pair, requests } = harness(() => Response.json(answers.shift()));
	await pair();
	assert.deepEqual(await session.requestReview(autumn.slug, asked), {
		ok: true,
		value: { reviewId },
	});
	await assert.rejects(session.requestReview(autumn.slug, asked), /expected response/u);
	assert.deepEqual(await session.readReview(autumn.slug, boardKey, reviewId), {
		ok: true,
		value: review,
	});
	while (answers.length > 0) {
		await assert.rejects(session.readReview(autumn.slug, boardKey, reviewId), /expected response/u);
	}
	assert.deepEqual(
		requests.map(({ path }) => path),
		[
			`${hostPath}/reviews`,
			`${hostPath}/reviews`,
			...Array.from({ length: 9 }, () => `${hostPath}/boards/${boardKey}/reviews/${reviewId}`),
		],
	);
});

await test("a call that is canceled while the token refreshes is never sent", async () => {
	const cancel = new AbortController();
	const { session, pair, requests } = harness((path) => {
		if (path === route.refresh) {
			cancel.abort();
			return refreshReply(rotated);
		}
		return new Response(null, { status: 401 });
	});
	await pair();
	assert.deepEqual(await session.submitBoard(autumn.slug, draft, cancel.signal), {
		ok: false,
		problem: { status: 0, slug: "not-sent" },
	});
	assert.deepEqual(
		requests.map(({ path }) => path),
		[`${hostPath}/submissions`, route.refresh],
	);
});

await test("a submission that gets no answer ends after its deadline", async (t) => {
	const { session, pair } = harness(
		async () =>
			// oxlint-disable-next-line promise/avoid-new -- A server that never answers.
			new Promise<Response>(() => {
				/* The answer never comes. */
			}),
	);
	await pair();
	t.mock.timers.enable({ apis: ["setTimeout"] });
	const pending = assert.rejects(
		session.submitBoard(autumn.slug, draft),
		/Session request stopped/u,
	);
	await setImmediate();
	t.mock.timers.tick(SUBMIT_TIMEOUT_MS);
	await pending;
});

function flowOn(session: ReturnType<typeof harness>["session"]) {
	let keys = 0;
	const flow = createReviewFlow({
		session,
		render() {
			/* These tests read the view. */
		},
		claimBoard: async () => boardKey,
		markBoard() {
			/* These tests open no copy. */
		},
		reviewed() {
			/* These tests do not read the file's relaunch button. */
		},
		reloadWorkspaces() {
			/* These tests set the workspaces. */
		},
		now: Date.now,
		wait: async () =>
			// oxlint-disable-next-line promise/avoid-new -- The poll never wakes in these tests.
			new Promise<void>(() => {
				/* The poll never wakes. */
			}),
		newKey: () => `key-${(keys += 1)}`,
	});
	return {
		flow,
		show: (text: string) => {
			flow.setPreview({
				document: {
					normalizer: "figma-selection/1",
					elements: [{ id: "1:2", kind: "sticky", parent: null, text }],
					limitations: [],
				},
				extent: "WHOLE_PAGE",
				tooLarge: false,
			});
		},
		connect: async (workspace: HostWorkspace) => {
			flow.setWorkspaces([workspace]);
			await setImmediate();
		},
	};
}

await test("a submission keeps its request key when its reply and then the session are lost", async () => {
	const keys: unknown[] = [];
	let down = false;
	const { session, pair } = harness(async (path, request) => {
		if (path.endsWith("/submissions")) {
			const body: unknown = await request.json();
			keys.push(isRecord(body) && body.requestKey);
			down = keys.length === 1;
		}
		if (down) {
			throw new Error("The network is down.");
		}
		return path.endsWith("/submissions")
			? Response.json(submitted, { status: 201 })
			: Response.json(
					path.endsWith("/workflows") ? [{ key: "one-flow", name: "Show one flow" }] : [],
				);
	});
	const { flow, show, connect } = flowOn(session);
	await pair();
	await connect(autumn);
	show("The goal");
	await flow.submit();
	assert.match(flow.view().message, /could not reach Hephaestus/u);
	flow.setWorkspaces(undefined);
	down = false;
	await connect(autumn);
	await flow.submit();
	assert.deepEqual(keys, ["key-1", "key-1"]);
});

await test("a limited submission is refused at once and is never sent later to the old workspace", async () => {
	const { session, pair, requests, now } = harness((path) =>
		path.endsWith("/submissions")
			? problem("too-many-requests", 429, { "Retry-After": "600" })
			: Response.json(
					path.endsWith("/workflows") ? [{ key: "one-flow", name: "Show one flow" }] : [],
				),
	);
	const { flow, show, connect } = flowOn(session);
	await pair();
	const started = now();
	await connect(autumn);
	show("The goal and a private note");
	await flow.submit();
	assert.match(flow.view().message, /Try again in 10 minutes\./u);
	assert.equal(flow.view().canSubmit, true);
	show("The goal");
	await connect(winter);
	assert.equal(requests.filter(({ path }) => path.endsWith("/submissions")).length, 1);
	assert.equal(now(), started);
});
