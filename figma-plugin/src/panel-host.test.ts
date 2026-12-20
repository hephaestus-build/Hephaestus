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
const page: { id: string; selection: unknown[] } = { id: "0:1", selection: [] };
const sourceKey = "0f6c2a4e-8b1d-4c3f-9e7a-5d2b1c0a9f88";

Object.assign(globalThis, {
	__html__: "<html></html>",
	HEPHAESTUS_PLUGIN_ORIGIN: "https://hephaestus.example",
	figma: {
		editorType: "figjam",
		command: "",
		currentPage: page,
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

/** A section that keeps its shared plugin data as Figma does: an empty value removes the key. */
function section(
	id: string,
	setRelaunchData: (data: Record<string, string>) => void,
	shared = new Map<string, string>(),
) {
	return {
		id,
		type: "SECTION",
		name: id,
		parent: null,
		children: [],
		setRelaunchData,
		getSharedPluginData: (namespace: string, key: string) =>
			shared.get(`${namespace}/${key}`) ?? "",
		setSharedPluginData: (namespace: string, key: string, value: string) => {
			if (value === "") {
				shared.delete(`${namespace}/${key}`);
			} else {
				shared.set(`${namespace}/${key}`, value);
			}
		},
	};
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

await test("after a review, the node gets the button and the source key, and the panel hears whether it has the button", async () => {
	const written: Record<string, string>[] = [];
	const shared = new Map<string, string>();
	nodes.set(
		"1:1",
		section(
			"1:1",
			(data) => {
				written.push(data);
			},
			shared,
		),
	);
	nodes.set(
		"2:2",
		section("2:2", () => assert.fail("Figma refuses")),
	);
	const panel = openPanel({ relaunch: true });

	posted.length = 0;
	// One at a time: each answer waits for Figma's node lookup, so answers to messages sent together can cross.
	for (const node of ["1:1", "2:2", "9:9"]) {
		uiEvents.emit("message", { type: "reviewed", node, source: sourceKey });
		await setImmediate();
	}
	assert.deepEqual(marks(), [true, false, false]);
	assert.deepEqual(written, [{ review: "Opens Hephaestus on the selected work" }]);
	assert.deepEqual([...shared], [["hephaestus/source", sourceKey]]);

	figmaEvents.emit("close");
	await panel;
});

/** The source keys that the main thread sent the panel to look up. */
function lookups() {
	return posted.flatMap((message) =>
		typeof message === "object" &&
		message !== null &&
		"type" in message &&
		message.type === "relaunched" &&
		"source" in message
			? [message.source]
			: [],
	);
}

async function openFrom(command: string, selection: unknown[], relaunch = true) {
	Object.assign(figma, { command });
	page.selection = selection;
	posted.length = 0;
	const panel = openPanel({ relaunch });
	const asked = lookups();
	figmaEvents.emit("close");
	await panel;
	return asked;
}

await test("the button asks for the feedback of the one selected node's source key, and of nothing else", async () => {
	const shared = new Map([["hephaestus/source", sourceKey]]);
	const reviewed = section("1:1", () => undefined, shared);
	const plain = section("3:3", () => undefined);
	const foreign = section("4:4", () => undefined, new Map([["hephaestus/source", "not a key"]]));
	assert.deepEqual(await openFrom("review", [reviewed]), [sourceKey]);
	assert.deepEqual(await openFrom("review", [plain]), []);
	assert.deepEqual(await openFrom("review", [foreign]), []);
	assert.deepEqual(await openFrom("review", [reviewed, plain]), []);
	assert.deepEqual(await openFrom("review", []), []);
	assert.deepEqual(await openFrom("", [reviewed]), []);
	Object.assign(figma, { command: "" });
	page.selection = [];
});

await test("the remove control takes the button and the source key off the node, and a refused removal keeps both", async () => {
	const shared = new Map([["hephaestus/source", sourceKey]]);
	const written: Record<string, string>[] = [];
	const refused = section("2:2", () => assert.fail("Figma refuses"), shared);
	const panel = openPanel({ relaunch: true });
	page.selection = [refused];
	uiEvents.emit("message", { type: "remove-relaunch" });
	assert.deepEqual([...shared], [["hephaestus/source", sourceKey]]);
	page.selection = [
		section(
			"1:1",
			(data) => {
				written.push(data);
			},
			shared,
		),
	];
	uiEvents.emit("message", { type: "remove-relaunch" });
	assert.deepEqual(written, [{}]);
	assert.deepEqual([...shared], []);
	page.selection = [];
	figmaEvents.emit("close");
	await panel;
});

await test("in a Figma Design file the panel hears at once that the plugin reads only FigJam, whatever is selected", async () => {
	Object.assign(figma, { editorType: "figma" });
	try {
		for (const selection of [[], [{ type: "TEXT", id: "1:2", characters: "A name" }]]) {
			page.selection = selection;
			posted.length = 0;
			void openPanel({ relaunch: true });
			assert.deepEqual(posted, [
				{ type: "selection", summary: { kind: "NOT_FIGJAM" }, relaunch: false },
			]);
			figmaEvents.emit("close");
			await setImmediate();
		}
	} finally {
		Object.assign(figma, { editorType: "figjam" });
		page.selection = [];
	}
});
