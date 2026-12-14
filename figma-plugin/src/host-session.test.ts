import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { registerHooks } from "node:module";
import { test } from "node:test";
import { setImmediate } from "node:timers/promises";

import type { HostTeam } from "./api/types.gen.ts";
import type { SessionState } from "./host-session.ts";
import { createCodePair, pairingLink } from "./pairing.ts";
import {
	createClientSessionStore,
	handleStorageCommand,
	parseSessionMessage,
	parseStorageReply,
	type SavedSession,
} from "./session-storage.ts";

// Vite resolves the generated client's .js imports to their TypeScript sources in the panel build.
const loader = registerHooks({
	resolve(specifier, context, next) {
		const fromApi = context.parentURL?.startsWith(new URL("api/", import.meta.url).href) === true;
		return next(
			fromApi && specifier.endsWith(".js") ? `${specifier.slice(0, -3)}.ts` : specifier,
			context,
		);
	},
});
const { createHostSession } = await import("./host-session.ts");
loader.deregister();

const origin = "https://example.test";
const route = {
	list: "/api/host/teams",
	refresh: "/api/host/session/refresh",
	logout: "/api/host/session/logout",
	pair: "/api/host/pairings",
};
const pairingId = "10e2a861-3c36-46e6-957f-5b2745342543";
const initial: SavedSession = {
	pairingId,
	revision: 0,
	refreshToken: "sample-refresh",
};
const initialAccess = "sample-access";
const rotated = { accessToken: "sample-access-next", refreshToken: "sample-refresh-next" };
const team: HostTeam = {
	teamId: "team-1",
	teamName: "Studio",
	workspaceSlug: "autumn-course",
	workspaceName: "Design",
};
const otherTeam: HostTeam = {
	teamId: "team-2",
	teamName: "Workshop",
	workspaceSlug: "winter-course",
	workspaceName: "Design",
};

function harness(
	respond: (path: string, request: Request) => Response | Promise<Response>,
	saved?: SavedSession,
) {
	let time = Date.parse("2026-12-10T12:00:00Z");
	let stored = saved;
	let loads = 0;
	let pairing = false;
	const store = createClientSessionStore(
		{
			async getAsync() {
				await Promise.resolve();
				return stored;
			},
			async setAsync(_key, value: SavedSession) {
				await Promise.resolve();
				stored = value;
			},
			async deleteAsync() {
				await Promise.resolve();
				stored = undefined;
			},
		},
		origin,
	);
	const requests: { path: string; time: number }[] = [];
	const states: SessionState[] = [];
	const session = createHostSession({
		origin,
		fetch: async (request) => {
			assert.ok(request instanceof Request);
			assert.equal(request.credentials, "omit");
			assert.equal(request.redirect, "error");
			const url = new URL(request.url);
			assert.equal(url.origin, origin);
			assert.equal(url.search, "");
			const path = url.pathname;
			requests.push({ path, time });
			if (pairing) {
				return path === route.pair
					? Response.json({ pairingId, userCode: "BCDFGHJK", expiresAt: "2026-12-10T12:05:00Z" })
					: Response.json({ accessToken: initialAccess, refreshToken: initial.refreshToken });
			}
			return respond(path, request);
		},
		store: {
			...store,
			async read() {
				loads += 1;
				return store.read();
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
		states,
		store,
		stored: () => stored,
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
		assert.equal(await session.listTeams(), undefined);
		assert.deepEqual(states.at(-1), { kind: "reconnect" });
		assert.equal(stored(), undefined);
		assert.equal(await session.listTeams(), undefined);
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
			return Response.json(rotated);
		}
		return request.headers.get("Authorization") === `Bearer ${rotated.accessToken}`
			? Response.json([team])
			: new Response(null, { status: 401 });
	});
	await pair();
	assert.deepEqual(await session.listTeams(), [team]);
	assert.deepEqual(stored(), { pairingId, revision: 1, refreshToken: rotated.refreshToken });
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
			return Response.json(rotated);
		}
		return request.headers.get("Authorization") === `Bearer ${rotated.accessToken}`
			? Response.json([team])
			: new Response(null, { status: 401 });
	});
	await pair();
	const calls = Promise.all([session.listTeams(), session.listTeams()]);
	await setImmediate();
	assert.equal(requests.filter(({ path }) => path === route.list).length, 2);
	assert.equal(requests.filter(({ path }) => path === route.refresh).length, 1);
	finish?.();
	assert.deepEqual(await calls, [[team], [team]]);
	assert.equal(requests.filter(({ path }) => path === route.list).length, 4);
	assert.equal(requests.filter(({ path }) => path === route.refresh).length, 1);
});

await test("the next refresh uses the rotated secret once, without reloading credentials", async () => {
	const secrets: unknown[] = [];
	let generation = 0;
	let accepted = "";
	const { session, pair, stored, loads } = harness(async (path, request) => {
		if (path === route.refresh) {
			secrets.push(await request.json());
			generation += 1;
			accepted = `sample-access-${generation}`;
			return Response.json({ accessToken: accepted, refreshToken: `sample-refresh-${generation}` });
		}
		return request.headers.get("Authorization") === `Bearer ${accepted}`
			? Response.json([team])
			: new Response(null, { status: 401 });
	});
	await pair();
	assert.deepEqual(await session.listTeams(), [team]);
	accepted = "";
	assert.deepEqual(await session.listTeams(), [team]);
	assert.deepEqual(secrets, [
		{ refreshToken: initial.refreshToken },
		{ refreshToken: "sample-refresh-1" },
	]);
	assert.equal(stored()?.refreshToken, "sample-refresh-2");
	assert.equal(loads(), 0);
});

const replacement: SavedSession = {
	pairingId: "20e2a861-3c36-46e6-957f-5b2745342543",
	revision: 0,
	refreshToken: "sample-other-refresh",
};

await test("an account change discards the old panel's session before it can call Hephaestus", async () => {
	const { session, pair, store, requests, states, stored } = harness(() => Response.json([team]));
	await pair();
	await store.write(replacement);
	assert.equal(await session.listTeams(), undefined);
	assert.equal(states.at(-1)?.kind, "reconnect");
	assert.deepEqual(stored(), replacement);
	await store.write(initial);
	assert.equal(await session.listTeams(), undefined);
	assert.deepEqual(requests, []);
});

await test("a revoked session cannot clear the connection of a different account", async () => {
	const { session, pair, store, states, requests, stored } = harness(async (path) => {
		if (path === route.refresh) {
			await store.write(replacement);
		}
		return new Response(null, { status: 401 });
	});
	await pair();
	assert.equal(await session.listTeams(), undefined);
	assert.equal(states.at(-1)?.kind, "reconnect");
	assert.deepEqual(stored(), replacement);
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.list, route.refresh],
	);
});

await test("a second 401 stops the retry", async () => {
	const { session, pair, requests } = harness((path) =>
		path === route.refresh ? Response.json(rotated) : new Response(null, { status: 401 }),
	);
	await pair();
	await assert.rejects(session.listTeams());
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.list, route.refresh, route.list],
	);
});

await test("the grace reply uses the access token and keeps the stored refresh token", async () => {
	const { session, pair, requests, stored } = harness((path, request) => {
		if (path === route.refresh) {
			return Response.json({
				accessToken: rotated.accessToken,
				accessTokenExpiresAt: "2026-12-10T12:15:00Z",
				sessionExpiresAt: "2027-01-09T12:00:00Z",
			});
		}
		return request.headers.get("Authorization") === `Bearer ${rotated.accessToken}`
			? Response.json([team])
			: new Response(null, { status: 401 });
	});
	await pair();
	assert.deepEqual(await session.listTeams(), [team]);
	assert.equal(stored()?.refreshToken, initial.refreshToken);
	assert.equal(Object.hasOwn(stored() ?? {}, "accessToken"), false);
	assert.equal(stored()?.accessOnly, true);
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.list, route.refresh, route.list],
	);
});

await test("a grace access token cannot overwrite a newer secret or reuse the replaced secret", async () => {
	let expired = false;
	const newest = { pairingId, revision: 1, refreshToken: rotated.refreshToken };
	const { session, pair, store, requests, states, stored } = harness(async (path, request) => {
		if (path === route.refresh) {
			await store.write(newest, 0);
			return Response.json({ accessToken: "sample-grace-access" });
		}
		return !expired && request.headers.get("Authorization") === "Bearer sample-grace-access"
			? Response.json([team])
			: new Response(null, { status: 401 });
	});
	await pair();
	assert.deepEqual(await session.listTeams(), [team]);
	assert.deepEqual(stored(), newest);
	expired = true;
	assert.equal(await session.listTeams(), undefined);
	assert.equal(states.at(-1)?.kind, "reconnect");
	assert.deepEqual(stored(), newest);
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.list, route.refresh, route.list, route.list],
	);
});

function noticeRequired() {
	return Response.json(
		{
			type: "about:blank",
			title: "Precondition Required",
			status: 428,
			detail: "Complete the current transparency notice first",
			instance: route.list,
		},
		{ status: 428, headers: { "Content-Type": "application/problem+json" } },
	);
}

await test("428 retains the connection and waits for an explicit retry", async () => {
	let approved = false;
	const { session, pair, requests, states, stored } = harness((_path, request) => {
		assert.equal(request.headers.get("Authorization"), `Bearer ${initialAccess}`);
		return approved ? Response.json([team]) : noticeRequired();
	});
	await pair();
	assert.equal(await session.listTeams(), undefined);
	await setImmediate();
	assert.deepEqual(states.at(-1), { kind: "notice" });
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.list],
	);
	assert.deepEqual(stored(), initial);
	assert.equal(await session.listTeams(), undefined);
	assert.equal(states.filter(({ kind }) => kind === "notice").length, 1);
	approved = true;
	assert.deepEqual(await session.listTeams(), [team]);
	assert.deepEqual(states.at(-1), { kind: "connected" });
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.list, route.list, route.list],
	);
});

await test("a different 428 leaves the connection as it was", async () => {
	const { session, pair, requests, states, stored } = harness(() =>
		Response.json({ type: "about:blank", detail: "Another precondition failed" }, { status: 428 }),
	);
	await pair();
	await assert.rejects(session.listTeams());
	assert.deepEqual(states, [{ kind: "connected" }]);
	assert.deepEqual(stored(), initial);
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.list],
	);
});

await test("reopening after a notice loads only the refresh token and shares the first refresh", async () => {
	const before = harness(noticeRequired);
	await before.pair();
	assert.equal(await before.session.listTeams(), undefined);
	assert.deepEqual(before.states.at(-1), { kind: "notice" });

	const after = harness(async (path, request) => {
		if (path === route.refresh) {
			assert.deepEqual(await request.json(), { refreshToken: initial.refreshToken });
			return Response.json(rotated);
		}
		assert.equal(request.headers.get("Authorization"), `Bearer ${rotated.accessToken}`);
		return Response.json([team]);
	}, before.stored());
	await after.session.restore();
	assert.deepEqual(after.requests, []);
	assert.deepEqual(await Promise.all([after.session.listTeams(), after.session.listTeams()]), [
		[team],
		[team],
	]);
	assert.equal(after.loads(), 1);
	assert.deepEqual(after.states.at(-1), { kind: "connected" });
	assert.deepEqual(
		after.requests.map(({ path }) => path),
		[route.refresh, route.list, route.list],
	);
});

await test("a lost refresh reply requires reconnect instead of sending the same secret again", async () => {
	const { session, pair, requests, states, stored } = harness((path) => {
		if (path === route.refresh) {
			throw new TypeError("Network request failed");
		}
		return new Response(null, { status: 401 });
	});
	await pair();
	assert.equal(await session.listTeams(), undefined);
	assert.equal(await session.listTeams(), undefined);
	assert.deepEqual(states.at(-1), { kind: "reconnect" });
	assert.equal(stored(), undefined);
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.list, route.refresh],
	);
});

await test("each team call uses the workspace slug returned by the list", async () => {
	const paths = [
		"/api/workspaces/autumn-course/host/teams/team-1",
		"/api/workspaces/winter-course/host/teams/team-2",
	];
	const { session, pair, requests } = harness((path) => {
		if (path === route.list) {
			return Response.json([team, otherTeam]);
		}
		return Response.json(path === paths[0] ? team : otherTeam);
	});
	await pair();
	const teams = await session.listTeams();
	assert.ok(teams);
	const details = await Promise.all(teams.map(async (listed) => session.getTeam(listed)));
	assert.deepEqual(
		requests.map(({ path }) => path),
		[route.list, ...paths],
	);
	assert.deepEqual(details, [team, otherTeam]);
});

for (const header of ["7", "Thu, 10 Dec 2026 12:00:07 GMT"]) {
	await test(`429 waits through Retry-After ${header}`, async () => {
		let calls = 0;
		const { session, pair, requests, now } = harness(() => {
			calls += 1;
			return calls === 1
				? new Response(null, { status: 429, headers: { "Retry-After": header } })
				: Response.json([team]);
		});
		await pair();
		const start = now();
		assert.deepEqual(await session.listTeams(), [team]);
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
			return Response.json(
				{ type: "https://example.test/problems#pairing-pending" },
				{ status: 409 },
			);
		}
		if (redeems === 2) {
			return new Response(null, { status: 429, headers: { "Retry-After": "9" } });
		}
		return Response.json(rotated);
	});
	await session.connect();
	assert.deepEqual(states, [
		{ kind: "connecting" },
		{ kind: "approval", pairingId, userCode: "BCDFGHJK" },
		{ kind: "connecting" },
		{ kind: "connected" },
	]);
	assert.deepEqual(stored(), { pairingId, revision: 0, refreshToken: rotated.refreshToken });
	const start = requests[0]?.time ?? 0;
	assert.deepEqual(
		requests.map(({ time }) => time - start),
		[0, 5000, 10_000, 19_000],
	);
	await session.logout();
	assert.equal(states.at(-1)?.kind, "disconnected");
	assert.equal(stored(), undefined);
	assert.equal(await session.listTeams(), undefined);
	assert.equal(requests.at(-1)?.path, route.logout);
});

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
	await assert.rejects(session.listTeams());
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
