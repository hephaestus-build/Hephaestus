import assert from "node:assert/strict";
import { test, type TestContext } from "node:test";
import { setImmediate } from "node:timers/promises";

import { parseSessionMessage, type StorageCommand, type StorageResult } from "./session-storage.ts";
import { generatedClientLoader } from "./test-client-loader.ts";

Object.defineProperty(globalThis, "HEPHAESTUS_PLUGIN_ORIGIN", { value: "https://example.test" });
const loader = generatedClientLoader();
const { mountSession, STORAGE_TIMEOUT_MS } = await import("./session-panel.ts");
const { SESSION_REQUEST_TIMEOUT_MS } = await import("./host-session.ts");
loader.deregister();

const saved = {
	pairingId: "10e2a861-3c36-46e6-957f-5b2745342543",
	revision: 0,
	refreshToken: "sample-refresh",
};
const refreshed = {
	accessToken: "sample-access-next",
	accessTokenExpiresAt: new Date(Date.now() + 900_000).toISOString(),
	refreshToken: "sample-refresh-next",
	sessionExpiresAt: "2027-01-09T12:00:00Z",
};

class Control extends EventTarget {
	hidden = true;
	disabled = false;
	textContent = "";
	href = "";

	click() {
		if (!this.hidden && !this.disabled) {
			this.dispatchEvent(new Event("click", { cancelable: true }));
		}
	}
}

function acknowledge(command: StorageCommand): StorageResult {
	switch (command.type) {
		case "session-load": {
			return { type: "session-loaded", session: saved };
		}
		case "session-check": {
			return { type: "session-checked", current: true };
		}
		case "session-store": {
			return { type: "session-stored", current: true };
		}
		case "session-spend": {
			return { type: "session-spent", current: true };
		}
		case "session-release": {
			return { type: "session-released", current: true };
		}
		case "session-clear": {
			return { type: "session-cleared" };
		}
	}
}

function mount(
	t: TestContext,
	respond: (pathname: string) => Response | Promise<Response>,
	reply: (command: StorageCommand) => StorageResult | undefined = acknowledge,
) {
	const commands: StorageCommand[] = [];
	const openedPairings: string[] = [];
	const paths: string[] = [];
	const host = {
		postMessage(envelope: { pluginMessage: unknown }) {
			const message = parseSessionMessage(envelope.pluginMessage);
			if (message?.type === "open-pairing") {
				openedPairings.push(message.pairingId);
			}
			if (message && "id" in message) {
				commands.push(message);
				const result = reply(message);
				if (result) {
					const event = Object.assign(new Event("message"), {
						source: host,
						data: { pluginMessage: { ...result, id: message.id } },
					});
					panel.dispatchEvent(event);
				}
			}
		},
	};
	const panel = Object.assign(new EventTarget(), { parent: host, top: host });
	const document = Object.assign(new EventTarget(), { visibilityState: "visible" });
	Object.defineProperty(globalThis, "window", { configurable: true, value: panel });
	Object.defineProperty(globalThis, "document", { configurable: true, value: document });
	t.after(() => {
		Reflect.deleteProperty(globalThis, "window");
		Reflect.deleteProperty(globalThis, "document");
	});
	t.mock.method(globalThis, "fetch", async (input: unknown) => {
		assert.ok(input instanceof Request);
		const path = new URL(input.url).pathname;
		paths.push(path);
		return respond(path);
	});
	const controls = {
		status: new Control(),
		action: new Control(),
		link: new Control(),
		signOut: new Control(),
	};
	let names: readonly string[] | undefined;
	const { session } = mountSession({
		...controls,
		showWorkspaces: (workspaces) => {
			names = workspaces?.map(({ name }) => name);
		},
	});
	return {
		...controls,
		session,
		panel,
		document,
		paths,
		commands,
		openedPairings,
		names: () => names,
	};
}

const workspaceList = "/api/host/workspaces";
const autumn = { slug: "autumn", name: "Autumn", boardReviews: true, managesPractices: false };
const refreshPath = "/api/host/session/refresh";
const logoutPath = "/api/host/session/logout";

await test("the panel lists the workspaces and clears the list on sign-out", async (t) => {
	const { action, paths, names } = mount(t, (path) => {
		if (path === refreshPath) {
			return Response.json(refreshed);
		}
		if (path === logoutPath) {
			return new Response(null, { status: 204 });
		}
		assert.equal(path, workspaceList);
		return Response.json([
			{ slug: "autumn", name: "Autumn", boardReviews: true, managesPractices: false },
			{ slug: "winter", name: "Winter", boardReviews: true, managesPractices: false },
		]);
	});
	assert.equal(names(), undefined);
	await setImmediate();
	assert.deepEqual(names(), ["Autumn", "Winter"]);
	action.click();
	assert.equal(names(), undefined);
	await setImmediate();
	assert.deepEqual(paths, [refreshPath, workspaceList, logoutPath]);
});

await test("a refresh in the middle of a session keeps the list", async (t) => {
	let refreshes = 0;
	let reads = 0;
	let stored = saved;
	// The record advances with each refresh, as Figma's storage does.
	const advancing = (command: StorageCommand): StorageResult => {
		if (command.type === "session-store") {
			stored = command.session;
			return { type: "session-stored", current: true };
		}
		return command.type === "session-load"
			? { type: "session-loaded", session: stored }
			: acknowledge(command);
	};
	const { session, names, status } = mount(
		t,
		(path) => {
			if (path === refreshPath) {
				refreshes += 1;
				return Response.json({
					...refreshed,
					accessToken: `access-${refreshes}`,
					refreshToken: `refresh-${refreshes}`,
				});
			}
			if (path === workspaceList) {
				return Response.json([autumn]);
			}
			reads += 1;
			return reads === 1 ? new Response(null, { status: 401 }) : Response.json([]);
		},
		advancing,
	);
	await setImmediate();
	assert.deepEqual(names(), ["Autumn"]);
	const answer = await session.listPractices("autumn");
	assert.equal(answer?.ok, true);
	assert.equal(refreshes, 2);
	assert.deepEqual(names(), ["Autumn"]);
	assert.equal(status.textContent, "Connected to Hephaestus");
});

function notice() {
	return Response.json(
		{
			type: "https://docs.hephaestus.build/contributor/api-error-handling#notice-required",
			title: "Notice required",
			status: 428,
			detail: "Complete the current transparency notice first",
			instance: workspaceList,
			requestId: "request-1",
		},
		{ status: 428, headers: { "Content-Type": "application/problem+json" } },
	);
}

await test("the notice retries only on Try again and disables it until the check finishes", async (t) => {
	let checks = 0;
	let finish: ((response: Response) => void) | undefined;
	// oxlint-disable-next-line promise/avoid-new -- Hold the response to observe the disabled button.
	const pending = new Promise<Response>((resolve) => {
		finish = resolve;
	});
	const { action, status, panel, document, paths } = mount(t, async (path) => {
		if (path === refreshPath) {
			return Response.json(refreshed);
		}
		checks += 1;
		return checks === 1 ? notice() : pending;
	});
	await setImmediate();
	assert.match(status.textContent, /Open Hephaestus in your browser/u);
	assert.equal(action.textContent, "Try again");
	panel.dispatchEvent(new Event("focus"));
	document.dispatchEvent(new Event("visibilitychange"));
	await setImmediate();
	assert.deepEqual(paths, [refreshPath, workspaceList]);
	action.click();
	assert.equal(action.disabled, true);
	action.click();
	await setImmediate();
	assert.deepEqual(paths, [refreshPath, workspaceList, workspaceList]);
	finish?.(Response.json([]));
	await setImmediate();
	assert.equal(action.disabled, false);
	assert.equal(status.textContent, "Connected to Hephaestus");
});

await test("the notice screen can sign out without retrying the check", async (t) => {
	const { signOut, status, action, paths, commands } = mount(t, (path) => {
		switch (path) {
			case refreshPath: {
				return Response.json(refreshed);
			}
			case logoutPath: {
				return new Response(null, { status: 204 });
			}
			default: {
				return notice();
			}
		}
	});
	await setImmediate();
	assert.equal(signOut.hidden, false);
	signOut.click();
	await setImmediate();
	assert.equal(status.textContent, "");
	assert.equal(action.textContent, "Connect to Hephaestus");
	assert.deepEqual(paths, [refreshPath, workspaceList, logoutPath]);
	assert.equal(commands.at(-1)?.type, "session-clear");
});

await test("a revoked session shows the signed-out screen with Reconnect", async (t) => {
	const { action, status, paths } = mount(t, () => new Response(null, { status: 401 }));
	await setImmediate();
	assert.deepEqual(paths, [refreshPath]);
	assert.equal(status.textContent, "You were signed out. Reconnect to continue.");
	assert.equal(action.textContent, "Reconnect");
	assert.equal(action.disabled, false);
});

await test("a refused call after refresh shows the signed-out screen", async (t) => {
	const { action, status, paths } = mount(t, (path) =>
		path === refreshPath ? Response.json(refreshed) : new Response(null, { status: 401 }),
	);
	await setImmediate();
	assert.deepEqual(paths, [refreshPath, workspaceList]);
	assert.equal(status.textContent, "You were signed out. Reconnect to continue.");
	assert.equal(action.textContent, "Reconnect");
});

await test("pairing shows the code and opens its request, then offers Reconnect if displaced", async (t) => {
	t.mock.timers.enable({ apis: ["setTimeout"] });
	const pairingPath = "/api/host/pairings";
	let loads = 0;
	const { action, status, link, paths, openedPairings } = mount(
		t,
		(path) => {
			if (path === pairingPath) {
				return Response.json({
					pairingId: saved.pairingId,
					userCode: "BCDFGHJK",
					expiresAt: new Date(Date.now() + 300_000).toISOString(),
				});
			}
			if (path === `${pairingPath}/${saved.pairingId}/session`) {
				return Response.json(refreshed);
			}
			assert.equal(path, logoutPath);
			return new Response(null, { status: 204 });
		},
		(command) => {
			if (command.type === "session-load") {
				loads += 1;
				return {
					type: "session-loaded",
					session:
						loads < 3 ? undefined : { ...saved, pairingId: "20e2a861-3c36-46e6-957f-5b2745342543" },
				};
			}
			return command.type === "session-store"
				? { type: "session-stored", current: false }
				: acknowledge(command);
		},
	);
	await setImmediate();
	action.click();
	await setImmediate();
	assert.equal(status.textContent, "Choose BCDF-GHJK in Hephaestus.");
	assert.equal(link.hidden, false);
	assert.equal(link.href, `https://example.test/pair?request=${saved.pairingId}`);
	assert.deepEqual(openedPairings, [saved.pairingId]);
	t.mock.timers.tick(5000);
	await setImmediate();
	assert.equal(action.textContent, "Reconnect");
	assert.equal(
		status.textContent,
		"Your connection changed while you were connecting. Select Reconnect to try again.",
	);
	assert.deepEqual(paths, [pairingPath, `${pairingPath}/${saved.pairingId}/session`, logoutPath]);
});

await test("a dropped load ack times out and Try again restores the panel", async (t) => {
	t.mock.timers.enable({ apis: ["setTimeout"] });
	let loads = 0;
	const { action, status, paths } = mount(
		t,
		(path) => (path === refreshPath ? Response.json(refreshed) : Response.json([])),
		(command) => {
			if (command.type === "session-load") {
				loads += 1;
				if (loads === 1) {
					return;
				}
			}
			return acknowledge(command);
		},
	);
	assert.equal(status.textContent, "Checking connection…");
	assert.equal(action.disabled, true);
	await setImmediate();
	t.mock.timers.tick(STORAGE_TIMEOUT_MS);
	await setImmediate();
	assert.equal(status.textContent, "We could not read your connection from Figma.");
	assert.equal(action.textContent, "Try again");
	assert.equal(action.disabled, false);
	assert.deepEqual(paths, []);
	action.click();
	await setImmediate();
	assert.equal(status.textContent, "Connected to Hephaestus");
	assert.deepEqual(paths, [refreshPath, workspaceList]);
});

await test("a missing spent acknowledgment shows Reconnect without sending refresh", async (t) => {
	t.mock.timers.enable({ apis: ["setTimeout"] });
	const { action, status, paths, commands } = mount(
		t,
		() => Response.json(refreshed),
		(command) => (command.type === "session-spend" ? undefined : acknowledge(command)),
	);
	await setImmediate();
	assert.equal(commands.at(-1)?.type, "session-spend");
	assert.deepEqual(paths, []);
	t.mock.timers.tick(STORAGE_TIMEOUT_MS);
	await setImmediate();
	assert.equal(action.textContent, "Reconnect");
	assert.equal(status.textContent, "You were signed out. Reconnect to continue.");
	assert.deepEqual(paths, []);
});

await test("Sign out settles when a refresh storage ack never arrives", async (t) => {
	t.mock.timers.enable({ apis: ["setTimeout"] });
	const { signOut, status, action, paths, commands } = mount(
		t,
		(path) =>
			path === refreshPath ? Response.json(refreshed) : new Response(null, { status: 204 }),
		(command) => (command.type === "session-store" ? undefined : acknowledge(command)),
	);
	await setImmediate();
	assert.equal(status.textContent, "Checking connection…");
	assert.equal(signOut.hidden, false);
	assert.equal(commands.at(-1)?.type, "session-store");
	signOut.click();
	assert.equal(status.textContent, "Signing out…");
	t.mock.timers.tick(STORAGE_TIMEOUT_MS);
	await setImmediate();
	assert.deepEqual(paths, [refreshPath, logoutPath]);
	assert.equal(action.textContent, "Connect to Hephaestus");
});

await test("a stalled logout leaves Signing out and clears the local connection", async (t) => {
	t.mock.timers.enable({ apis: ["setTimeout"] });
	const { action, status, paths, commands } = mount(t, async (path) => {
		if (path === refreshPath) {
			return Response.json(refreshed);
		}
		if (path === workspaceList) {
			return Response.json([]);
		}
		// oxlint-disable-next-line promise/avoid-new -- A stalled network request never supplies a response.
		return new Promise<Response>(() => {
			/* Wait for the session deadline. */
		});
	});
	await setImmediate();
	assert.equal(action.textContent, "Sign out");
	action.click();
	assert.equal(status.textContent, "Signing out…");
	await setImmediate();
	t.mock.timers.tick(SESSION_REQUEST_TIMEOUT_MS);
	await setImmediate();
	assert.equal(status.textContent, "");
	assert.equal(action.textContent, "Connect to Hephaestus");
	assert.deepEqual(paths, [refreshPath, workspaceList, logoutPath]);
	assert.equal(commands.at(-1)?.type, "session-clear");
});

await test("a refused sign-out shows the workspaces again", async (t) => {
	const { action, status, names } = mount(t, (path) => {
		if (path === refreshPath) {
			return Response.json(refreshed);
		}
		return path === workspaceList ? Response.json([autumn]) : new Response(null, { status: 503 });
	});
	await setImmediate();
	action.click();
	assert.equal(names(), undefined);
	await setImmediate();
	assert.deepEqual(names(), ["Autumn"]);
	assert.equal(status.textContent, "We could not sign out. Try again.");
	assert.equal(action.textContent, "Sign out");
});

await test("a list that arrives after the connection ended never shows", async (t) => {
	let stored: typeof saved | undefined = saved;
	let finish: ((response: Response) => void) | undefined;
	const { action, paths, session, names } = mount(
		t,
		async (path) => {
			if (path === refreshPath) {
				return Response.json(refreshed);
			}
			if (path === workspaceList && finish === undefined) {
				// oxlint-disable-next-line promise/avoid-new -- Hold the first list until the connection ended.
				return new Promise<Response>((resolve) => {
					finish = resolve;
				});
			}
			return path === workspaceList
				? Response.json([{ ...autumn, name: "Workshop" }])
				: new Response(null, { status: 500 });
		},
		(command) => {
			if (command.type === "session-store") {
				stored = command.session;
			}
			return command.type === "session-load"
				? { type: "session-loaded", session: stored }
				: acknowledge(command);
		},
	);
	await setImmediate();
	assert.deepEqual(paths, [refreshPath, workspaceList]);
	// Another panel paired another account, which this panel finds at its next call.
	stored = { ...saved, pairingId: "20e2a861-3c36-46e6-957f-5b2745342543" };
	assert.equal(await session.listPractices("autumn"), undefined);
	assert.equal(action.textContent, "Reconnect");
	action.click();
	await setImmediate();
	assert.deepEqual(names(), ["Workshop"]);
	finish?.(Response.json([autumn]));
	await setImmediate();
	assert.deepEqual(names(), ["Workshop"]);
});
