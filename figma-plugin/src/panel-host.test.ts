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
	const first = openPanel();
	const second = openPanel();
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
