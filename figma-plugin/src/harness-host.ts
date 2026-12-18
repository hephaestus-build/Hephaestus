/**
 * Runs a built bundle (`build/<target>/code.js`, or the widget's) in `node:vm` against a fake `figma` global, so a test
 * drives the code that Figma runs, not its sources. The nodes are `figma-fake.ts` fakes, which throw where Figma throws.
 * The host plays Figma and the panel: it changes the selection, sends the panel's messages, and keeps what the bundle
 * posts, shows and writes. A member that the host does not give is read as `undefined` and listed in `missing`, so a
 * test sees each API the bundle needs that the host lacks.
 */

import vm from "node:vm";

import { figmaNode, type FakeNode, type NodeSpec } from "./figma-fake.ts";

type Listener = (...args: unknown[]) => unknown;

export interface ShowUiCall {
	readonly html: unknown;
	readonly options: unknown;
}

/** One card that the widget bundle registered, and what its render returned. */
export interface WidgetElement {
	readonly type: unknown;
	readonly props: Readonly<Record<string, unknown>> | null;
	readonly children: readonly unknown[];
}

export interface Host {
	/** The page that holds the board. */
	readonly page: FakeNode;
	/** Each message that the bundle posted to the panel, in order. */
	readonly posted: unknown[];
	readonly showUi: ShowUiCall[];
	readonly notices: string[];
	readonly external: string[];
	/** Each call that changes only the view, such as a resize or a scroll, in order. */
	readonly calls: string[];
	/** Each `figma` member that the bundle read and the host does not give. */
	readonly missing: Set<string>;
	readonly registered: (() => unknown)[];
	/** The node of this id on the page, or undefined. */
	node: (id: string) => FakeNode | undefined;
	/** The current selection, as `figma.currentPage.selection` gives it. */
	selection: () => readonly unknown[];
	/** Sets the selection and fires `selectionchange`, as Figma does when a person selects. */
	select: (nodes: readonly unknown[]) => void;
	/** Sends a message from the panel to the bundle, and waits until the bundle's handlers settle. */
	send: (message: unknown) => Promise<void>;
	/** Fires a Figma event, such as `close`, and waits for its handlers. */
	fire: (event: string, ...args: unknown[]) => Promise<void>;
	/** The number of handlers for a Figma event or for the panel's messages (`message`). */
	handlers: (event: string) => number;
	/** Runs a bundle in this host. A throw at its top level is the bundle's error. */
	run: (code: string) => void;
}

export interface HostOptions {
	/** The nodes on the page. */
	readonly board: readonly NodeSpec[];
	readonly editorType?: "figjam" | "figma";
	/** `figma.command`: the relaunch command that started the plugin, or "" from the plugins menu. */
	readonly command?: string;
}

/** Settles the microtasks and timers that the bundle queued. */
async function settle(): Promise<void> {
	for (let round = 0; round < 5; round += 1) {
		// oxlint-disable-next-line promise/avoid-new -- Waits one macrotask, so the bundle's awaits can run.
		await new Promise((resolve) => {
			setImmediate(resolve);
		});
	}
}

/** An object whose missing members are recorded under `name` and read as undefined. */
function recorded<T extends object>(name: string, target: T, missing: Set<string>): T {
	return new Proxy(target, {
		get(object, key, receiver) {
			if (typeof key === "symbol" || key in object) {
				return Reflect.get(object, key, receiver);
			}
			missing.add(`${name}.${key}`);
			return Reflect.get(object, key, receiver);
		},
	});
}

function remove(list: Listener[], listener: Listener) {
	const at = list.indexOf(listener);
	if (at !== -1) {
		list.splice(at, 1);
	}
}

function index(node: FakeNode, byId: Map<string, FakeNode>) {
	byId.set(node.id, node);
	for (const child of node.children ?? []) {
		index(child, byId);
	}
}

/** A host with the board on its one page. */
export function figmaHost({ board, editorType = "figjam", command = "" }: HostOptions): Host {
	const page = figmaNode({ id: "0:1", type: "PAGE", name: "Page 1", children: [...board] });
	const byId = new Map<string, FakeNode>();
	index(page, byId);
	const events = new Map<string, Listener[]>();
	const listeners = (event: string) => {
		const list = events.get(event) ?? [];
		events.set(event, list);
		return list;
	};
	const fire = async (event: string, ...args: unknown[]) => {
		await Promise.all(listeners(event).map(async (listener) => listener(...args)));
		await settle();
	};
	const missing = new Set<string>();
	const posted: unknown[] = [];
	const showUi: ShowUiCall[] = [];
	const notices: string[] = [];
	const external: string[] = [];
	const registered: (() => unknown)[] = [];
	const calls: string[] = [];
	const storage = new Map<string, unknown>();
	let selection: readonly unknown[] = [];
	let onmessage: Listener | undefined;

	const ui = {
		postMessage: (message: unknown) => {
			posted.push(structuredClone(message));
		},
		on: (event: string, listener: Listener) => {
			listeners(`ui:${event}`).push(listener);
		},
		off: (event: string, listener: Listener) => {
			remove(listeners(`ui:${event}`), listener);
		},
		get onmessage() {
			return onmessage;
		},
		set onmessage(listener: Listener | undefined) {
			onmessage = listener;
		},
		resize: (width: number, height: number) => {
			calls.push(`ui.resize ${width} × ${height}`);
		},
		close: () => {
			void fire("close");
		},
	};
	const currentPage = {
		id: page.id,
		type: "PAGE",
		name: page.name,
		get children() {
			return page.children;
		},
		get selection() {
			return selection;
		},
		set selection(nodes: readonly unknown[]) {
			selection = Object.freeze([...nodes]);
		},
	};
	const widget = {
		h(this: unknown, type: unknown, props: Record<string, unknown> | null, ...children: unknown[]) {
			if (this !== widgetApi) {
				throw new Error(`in h: Expected widget, got ${String(this)}`);
			}
			return { type, props, children } satisfies WidgetElement;
		},
		AutoLayout: "AutoLayout",
		SVG: "SVG",
		Text: "Text",
		useWidgetId: () => "9:1",
		register: (component: () => unknown) => {
			registered.push(component);
		},
	};
	const widgetApi = recorded("figma.widget", widget, missing);
	const figma = recorded(
		"figma",
		{
			editorType,
			command,
			mixed: Symbol("figma.mixed"),
			currentPage: recorded("figma.currentPage", currentPage, missing),
			root: recorded("figma.root", { id: "0:0", type: "DOCUMENT", children: [page] }, missing),
			ui: recorded("figma.ui", ui, missing),
			widget: widgetApi,
			viewport: {
				scrollAndZoomIntoView: () => {
					calls.push("viewport.scrollAndZoomIntoView");
				},
			},
			clientStorage: {
				getAsync: async (key: string) => storage.get(key),
				setAsync: async (key: string, value: unknown) => {
					storage.set(key, structuredClone(value));
				},
				deleteAsync: async (key: string) => {
					storage.delete(key);
				},
				keysAsync: async () => [...storage.keys()],
			},
			showUI: (html: unknown, options: unknown) => {
				showUi.push({ html, options });
			},
			on: (event: string, listener: Listener) => {
				listeners(event).push(listener);
			},
			once: (event: string, listener: Listener) => {
				listeners(event).push(listener);
			},
			off: (event: string, listener: Listener) => {
				remove(listeners(event), listener);
			},
			notify: (message: string) => {
				notices.push(message);
				return {
					cancel: () => {
						calls.push("notify.cancel");
					},
				};
			},
			openExternal: (url: string) => {
				external.push(url);
			},
			closePlugin: () => {
				void fire("close");
			},
			getNodeByIdAsync: async (id: string) => byId.get(id) ?? null,
		},
		missing,
	);
	return {
		page,
		posted,
		showUi,
		notices,
		external,
		calls,
		missing,
		registered,
		node: (id) => byId.get(id),
		selection: () => selection,
		select: (nodes) => {
			currentPage.selection = nodes;
			void fire("selectionchange");
		},
		send: async (message) => {
			const handlers = [
				...listeners("ui:message"),
				...(onmessage === undefined ? [] : [onmessage]),
			];
			await Promise.all(handlers.map(async (handler) => handler(structuredClone(message))));
			await settle();
		},
		fire,
		handlers: (event) =>
			event === "message"
				? listeners("ui:message").length + (onmessage === undefined ? 0 : 1)
				: listeners(event).length,
		run: (code) => {
			vm.runInNewContext(code, {
				figma,
				__html__: "<html></html>",
				console,
				setTimeout,
				clearTimeout,
			});
		},
	};
}
