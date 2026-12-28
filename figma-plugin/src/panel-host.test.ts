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
/** The shared plugin data of the file's pages. */
const shared = new Map<string, string>();
const pageData = (id: string) => ({
	id,
	getSharedPluginData: (namespace: string, key: string) =>
		shared.get(`${id}/${namespace}/${key}`) ?? "",
	setSharedPluginData: (namespace: string, key: string, value: string) => {
		shared.set(`${id}/${namespace}/${key}`, value);
	},
});
const page: ReturnType<typeof pageData> & { selection: unknown[] } = {
	...pageData("0:1"),
	selection: [],
};
const boardKey = "0f6c2a4e-8b1d-4c3f-9e7a-5d2b1c0a9f88";

Object.assign(globalThis, {
	__html__: "<html></html>",
	HEPHAESTUS_PLUGIN_ORIGIN: "https://hephaestus.example",
	figma: {
		editorType: "figjam",
		command: "",
		currentPage: page,
		root: { name: "Riverside Loop" },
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
	stored = new Map<string, string>(),
) {
	return {
		id,
		type: "SECTION",
		name: id,
		parent: null,
		children: [],
		setRelaunchData,
		getSharedPluginData: (namespace: string, key: string) =>
			stored.get(`${namespace}/${key}`) ?? "",
		setSharedPluginData: (namespace: string, key: string, value: string) => {
			if (value === "") {
				stored.delete(`${namespace}/${key}`);
			} else {
				stored.set(`${namespace}/${key}`, value);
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

await test("after a review, the node gets the button, and the panel hears whether it has it", async () => {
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

	posted.length = 0;
	// One at a time: each answer waits for Figma's node lookup, so answers to messages sent together can cross.
	for (const node of ["1:1", "2:2", "9:9"]) {
		uiEvents.emit("message", { type: "reviewed", node });
		await setImmediate();
	}
	assert.deepEqual(marks(), [true, false, false]);
	assert.deepEqual(written, [{ review: "Opens Hephaestus on the selected work" }]);

	figmaEvents.emit("close");
	await panel;
});

/** The board key of the last selection that the panel heard of. */
function boardOf() {
	const selections = posted.filter(
		(message: unknown) =>
			typeof message === "object" &&
			message !== null &&
			"type" in message &&
			message.type === "selection",
	);
	const last = selections.at(-1);
	return typeof last === "object" && last !== null && "board" in last ? last.board : undefined;
}

await test("the panel hears the key of the open board, also after a change of the page", async () => {
	posted.length = 0;
	const panel = openPanel({ relaunch: true });
	assert.equal(boardOf(), undefined);
	uiEvents.emit("message", { type: "board", key: boardKey });
	assert.deepEqual(posted.at(-1), { type: "board", key: boardKey });
	uiEvents.emit("message", { type: "board", key: "6a1d3b5c-2e4f-4a8b-9c0d-1e2f3a4b5c6d" });
	assert.deepEqual(posted.at(-1), { type: "board", key: boardKey });
	figmaEvents.emit("selectionchange");
	assert.deepEqual(boardOf(), { key: boardKey });
	Object.assign(figma, { currentPage: { ...pageData("0:2"), selection: [] } });
	figmaEvents.emit("currentpagechange");
	assert.equal(boardOf(), undefined);
	Object.assign(figma, { currentPage: page });
	figmaEvents.emit("currentpagechange");
	assert.deepEqual(boardOf(), { key: boardKey });
	figmaEvents.emit("close");
	await panel;
	assert.equal(figmaEvents.count("currentpagechange"), 0);
});

await test("the remove control takes the button off the node", async () => {
	const written: Record<string, string>[] = [];
	const panel = openPanel({ relaunch: true });
	page.selection = [section("2:2", () => assert.fail("Figma refuses"))];
	posted.length = 0;
	uiEvents.emit("message", { type: "remove-relaunch" });
	assert.deepEqual(posted, [{ type: "relaunch-refused", by: "figma" }]);
	page.selection = [
		section("1:1", (data) => {
			written.push(data);
		}),
	];
	uiEvents.emit("message", { type: "remove-relaunch" });
	assert.deepEqual(written, [{}]);
	page.selection = [];
	figmaEvents.emit("close");
	await panel;
});

await test("in a Figma Design file the panel hears at once that the plugin reads only FigJam, whatever is selected", async () => {
	Object.assign(figma, { editorType: "figma" });
	shared.clear();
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

await test("a copied file tells the panel only the name of the original, until a person answers", async () => {
	const panel = openPanel({ relaunch: true });
	uiEvents.emit("message", { type: "board", key: boardKey });
	posted.length = 0;
	Object.assign(figma, { root: { name: "Riverside Loop (Copy)" } });
	figmaEvents.emit("selectionchange");
	const copy = { copyOf: "Riverside Loop" };
	assert.deepEqual(boardOf(), copy);
	uiEvents.emit("message", { type: "board", key: "6a1d3b5c-2e4f-4a8b-9c0d-1e2f3a4b5c6d" });
	assert.deepEqual(posted.at(-2), { type: "board" });
	assert.equal(selectionMessages(), 2);
	assert.deepEqual(boardOf(), copy);
	assert.equal(JSON.stringify(posted).includes(boardKey), false);
	uiEvents.emit("message", { type: "keep-board", seen: "Riverside Loop" });
	assert.deepEqual(boardOf(), { key: boardKey });
	const key = "6a1d3b5c-2e4f-4a8b-9c0d-1e2f3a4b5c6d";
	uiEvents.emit("message", { type: "start-board", key, seen: boardKey });
	assert.deepEqual(boardOf(), { key });
	figmaEvents.emit("close");
	await panel;
	Object.assign(figma, { root: { name: "Riverside Loop" } });
});
