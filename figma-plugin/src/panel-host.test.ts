import assert from "node:assert/strict";
import { test } from "node:test";
import { setImmediate } from "node:timers/promises";

type Handler = (...args: unknown[]) => void;

/** Figma's event registry: like Figma, it keeps a handler once per `on`, so a second `on` with it runs it twice. */
function events() {
	const handlers: { type: string; handler: Handler }[] = [];
	return {
		on: (type: string, handler: Handler) => {
			handlers.push({ type, handler });
		},
		off: (type: string, handler: Handler) => {
			const index = handlers.findIndex((entry) => entry.type === type && entry.handler === handler);
			if (index !== -1) {
				handlers.splice(index, 1);
			}
		},
		emit: (type: string, ...args: unknown[]) => {
			for (const entry of handlers.filter((item) => item.type === type)) {
				entry.handler(...args);
			}
		},
		count: (type: string) => handlers.filter((entry) => entry.type === type).length,
	};
}

const figmaEvents = events();
const uiEvents = events();
const posted: unknown[] = [];
const opened: string[] = [];
let shown = 0;
/** The nodes that `getNodeByIdAsync` finds, by ID. */
const nodes = new Map<string, unknown>();

Object.assign(globalThis, {
	__html__: "<html></html>",
	HEPHAESTUS_PLUGIN_ORIGIN: "https://hephaestus.example",
	figma: {
		editorType: "figjam",
		command: "",
		fileKey: "file",
		currentPage: { id: "0:1", selection: [] },
		clientStorage: { getAsync: async () => undefined, setAsync: async () => undefined },
		showUI: () => {
			shown += 1;
		},
		getNodeByIdAsync: async (id: string) => nodes.get(id) ?? null,
		notify: () => undefined,
		openExternal: (url: string) => opened.push(url),
		on: figmaEvents.on,
		off: figmaEvents.off,
		ui: {
			on: uiEvents.on,
			off: uiEvents.off,
			postMessage: (message: unknown) => posted.push(message),
			resize: () => undefined,
		},
	},
});

const { openPanel } = await import("./panel-host.ts");

/** Whether the promise has settled, without waiting on one that never does. */
async function settled(promise: Promise<void>) {
	let done = false;
	async function watch() {
		await promise;
		done = true;
	}
	void watch();
	await setImmediate();
	return done;
}

function selectionMessages() {
	return posted.filter(
		(message) =>
			typeof message === "object" &&
			message !== null &&
			"type" in message &&
			message.type === "selection",
	).length;
}

await test("a second open keeps the open panel: one window, one set of handlers, and no open ends early", async () => {
	const first = openPanel({ relaunch: true });
	const second = openPanel({ relaunch: true });
	assert.equal(shown, 1);
	assert.equal(await settled(first), false);

	posted.length = 0;
	figmaEvents.emit("selectionchange");
	assert.equal(selectionMessages(), 1);
	uiEvents.emit("message", { type: "open-notice" });
	assert.deepEqual(opened, ["https://hephaestus.example/consent"]);

	assert.equal(await settled(second), false);
	figmaEvents.emit("close");
	assert.deepEqual([await settled(first), await settled(second)], [true, true]);
	assert.deepEqual(
		[figmaEvents.count("selectionchange"), figmaEvents.count("close"), uiEvents.count("message")],
		[0, 0, 0],
	);
});

function section(id: string, setRelaunchData: (data: Record<string, string>) => void) {
	return { id, type: "SECTION", setRelaunchData };
}

/** The `marked` messages that the main thread posted, by whether the item got its button. */
function marks() {
	return posted.flatMap((message) =>
		typeof message === "object" &&
		message !== null &&
		"type" in message &&
		message.type === "marked" &&
		"added" in message
			? [message.added]
			: [],
	);
}

await test("after a review, the panel hears whether the reviewed item got its button", async () => {
	const written: Record<string, string>[] = [];
	nodes.set(
		"1:1",
		section("1:1", (data) => {
			written.push(data);
		}),
	);
	nodes.set(
		"2:2",
		section("2:2", () => assert.fail("Figma refuses")),
	);
	const panel = openPanel({ relaunch: true });
	const link = { workspaceSlug: "studio", teamId: "7", itemId: 3 };

	posted.length = 0;
	// One at a time: each answer waits for Figma's node lookup, so answers to messages sent together can cross.
	for (const node of ["1:1", "2:2", "9:9"]) {
		uiEvents.emit("message", { type: "reviewed", node, ...link });
		await setImmediate();
	}
	assert.deepEqual(marks(), [true, false, false]);
	assert.deepEqual(written, [{ review: "Opens Hephaestus on the selected work" }]);

	figmaEvents.emit("close");
	await panel;
});
