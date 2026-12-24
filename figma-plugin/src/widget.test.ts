import assert from "node:assert/strict";
import { test } from "node:test";
import { setImmediate } from "node:timers/promises";

type Handler = (...args: unknown[]) => void;

/** Figma's event registry, without the `selectionchange` that Figma may or may not fire for a selection set in code. */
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
	};
}

interface Rendered {
	readonly type: unknown;
	readonly props: Record<string, unknown> | null;
	readonly children: unknown[];
}

const figmaEvents = events();
const uiEvents = events();
const posted: unknown[] = [];
const relaunchWrites: unknown[] = [];
let shown = 0;
let component: (() => unknown) | undefined;

const section = {
	id: "1:1",
	type: "SECTION",
	parent: null,
	children: [],
	setRelaunchData: (data: unknown) => relaunchWrites.push(data),
	/** The section carries the plugin's button, which the widget's panel must not offer to remove. */
	getRelaunchData: () => ({ review: "Opens Hephaestus on the selected work" }),
};
const card = { id: "9:1", type: "WIDGET", parent: section };
const page = { id: "0:1", selection: [] as unknown[] };

Object.assign(globalThis, {
	__html__: "<html></html>",
	HEPHAESTUS_PLUGIN_ORIGIN: "https://hephaestus.example",
	HEPHAESTUS_MARK: "data:image/png;base64,",
	figma: {
		editorType: "figjam",
		command: "",
		root: { getPluginData: () => "", setPluginData: () => undefined },
		currentPage: page,
		clientStorage: { getAsync: async () => undefined, setAsync: async () => undefined },
		showUI: () => {
			shown += 1;
		},
		getNodeByIdAsync: async (id: string) => [section, card].find((node) => node.id === id) ?? null,
		notify: () => undefined,
		on: figmaEvents.on,
		off: figmaEvents.off,
		ui: {
			on: uiEvents.on,
			off: uiEvents.off,
			postMessage: (message: unknown) => posted.push(message),
			resize: () => undefined,
		},
		widget: {
			register: (registered: () => unknown) => {
				component = registered;
			},
			h: (
				type: unknown,
				props: Record<string, unknown> | null,
				...children: unknown[]
			): Rendered => ({
				type,
				props,
				children,
			}),
			AutoLayout: "AutoLayout",
			Image: "Image",
			Text: "Text",
			useWidgetId: () => card.id,
		},
	},
});

await import("./widget.ts");

function isRecord(value: unknown): value is Record<string, unknown> {
	return typeof value === "object" && value !== null;
}

function isClick(value: unknown): value is () => unknown {
	return typeof value === "function";
}

/** The card's click handler, from the element that the registered component renders. */
function cardClick(): () => unknown {
	const rendered = component?.();
	const onClick =
		isRecord(rendered) && isRecord(rendered.props) ? rendered.props.onClick : undefined;
	assert.ok(isClick(onClick), "the card has a click handler");
	return onClick;
}

/** The summary of the last selection that the panel heard. */
function lastSelection() {
	const selections = posted.filter(
		(message): message is { type: "selection"; summary: { kind: string; selected?: number } } =>
			typeof message === "object" &&
			message !== null &&
			"type" in message &&
			message.type === "selection",
	);
	return selections.at(-1)?.summary;
}

await test("a click opens the panel before it waits for anything, then the panel hears the card's section", async () => {
	const clicked = cardClick()();
	assert.equal(
		shown,
		1,
		"the panel opens in the click itself, before the card's node is looked up",
	);
	assert.equal(lastSelection()?.kind, "EMPTY");

	await setImmediate();
	assert.deepEqual(page.selection, [section]);
	assert.deepEqual(lastSelection(), {
		kind: "READY",
		selected: 1,
		elements: 1,
		notCaptured: 0,
		hidden: 0,
	});
	figmaEvents.emit("close");
	await clicked;
});

await test("the card's panel offers no review button control, and a review there writes and reports no button", async () => {
	posted.length = 0;
	const clicked = cardClick()();
	await setImmediate();
	uiEvents.emit("message", {
		type: "reviewed",
		node: section.id,
		source: "0f6c2a4e-8b1d-4c3f-9e7a-5d2b1c0a9f88",
	});
	await setImmediate();
	assert.deepEqual(relaunchWrites, []);
	const selections = posted.filter(isRecord).filter((message) => message.type === "selection");
	assert.ok(selections.length > 0);
	assert.ok(
		selections.every((message) => message.relaunch === false),
		"no remove control",
	);
	assert.equal(
		posted.filter(isRecord).some((message) => message.type === "marked"),
		false,
	);
	figmaEvents.emit("close");
	await clicked;
});
