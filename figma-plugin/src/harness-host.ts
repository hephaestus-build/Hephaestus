/**
 * Runs a built bundle (`build/<target>/code.js`, or the widget's) in `node:vm` against a fake `figma` global, so a test
 * drives the code that Figma runs, not its sources. The nodes are `figma-fake.ts` fakes, which throw where Figma throws.
 * The host plays Figma and the panel: it changes the selection, sends the panel's messages, and keeps what the bundle
 * posts, shows and writes. A member that the host does not give is read as `undefined` and listed in `missing`, so a
 * test sees each API the bundle needs that the host lacks.
 *
 * The host keeps what Figma's docs say about a run, no more and no less:
 * - A widget's click handler that returns no promise ends the widget when it returns. One that returns a promise ends
 *   it when the promise settles or the code calls `figma.closePlugin()`.
 *   (https://developers.figma.com/docs/widgets/handling-user-events/#click-listeners)
 * - `figma.closePlugin(message)` closes the panel, cancels `setTimeout` and `setInterval` timers, shows its message as a
 *   toast, and "disables callbacks and Figma APIs": after it, no handler runs, and a read of `figma`, a write to it, or
 *   a call of a `figma` function kept from before throws. The node fakes stay readable, which is looser than Figma.
 *   The host ends a widget's run the same way. (https://developers.figma.com/docs/plugins/api/properties/figma-closeplugin/)
 * - `close` fires when the code calls `figma.closePlugin()` or the person closes the panel.
 *   (https://developers.figma.com/docs/plugins/api/properties/figma-on/#close)
 * - `figma.on` runs its callbacks asynchronously. `selectionchange` fires for a selection that the code sets too, and
 *   one event can stand for several changes. (https://developers.figma.com/docs/plugins/api/properties/figma-on/)
 * - A set selection drops repeated nodes and each node whose ancestor is selected too, and refuses the page and the
 *   document. (https://developers.figma.com/docs/plugins/api/properties/PageNode-selection/ and figma-on/#selectionchange)
 * - `figma.once` calls its callback only the first time (`PluginAPI.once` in `@figma/plugin-typings`).
 * - After `figma.ui.close()`, no message goes to the panel or comes from it.
 *   (https://developers.figma.com/docs/plugins/api/figma-ui/)
 * - A second `figma.showUI` closes the panel that is open before it shows the new one.
 *   (https://developers.figma.com/docs/plugins/api/properties/figma-showui/#remarks)
 * - `figma.widget.register` "should only be called once" (https://developers.figma.com/docs/widgets/api/properties/
 *   widget-register/#remarks). The host is stricter as a test aid: a second call throws.
 */

import { clearInterval, clearTimeout, setInterval, setTimeout } from "node:timers";
import vm from "node:vm";

import { figmaNode, type FakeNode, type NodeSpec } from "./figma-fake.ts";

type Listener = (...args: unknown[]) => unknown;

interface Handler {
	readonly listener: Listener;
	readonly once: boolean;
}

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
	/** Each call that changes only the view, such as a resize or a scroll, and each message that no panel took. */
	readonly calls: string[];
	/** Each `figma` member that the bundle read and the host does not give. */
	readonly missing: Set<string>;
	readonly registered: (() => unknown)[];
	/** Whether a panel shows: the code called `figma.showUI`, and neither the panel nor the run has ended. */
	panelOpen: () => boolean;
	/**
	 * Starts a new run, as a click on a widget does, and calls `handler` in it: render the card there and return what its
	 * click handler returns. Resolves when Figma ends the widget: at once for a
	 * handler that returns no promise, else when its promise settles or the plugin closes.
	 */
	click: (handler: () => unknown) => Promise<void>;
	/** The person closes the panel: `close` fires, and the run ends. */
	closePanel: () => Promise<void>;
	/** The node of this id on the page, or undefined. */
	node: (id: string) => FakeNode | undefined;
	/** The current selection, as `figma.currentPage.selection` gives it. */
	selection: () => readonly unknown[];
	/** A person selects: the selection changes, and `selectionchange` fires asynchronously. */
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

/** The plugin data on a file's document root, by plugin ID and then by key. One value stands for one file. */
export type RootPluginData = Map<string, Map<string, string>>;

export interface HostOptions {
	/** The nodes on the page. */
	readonly board: readonly NodeSpec[];
	readonly editorType?: "figjam" | "figma";
	/** `figma.command`: the relaunch command that started the plugin, or "" from the plugins menu. */
	readonly command?: string;
	/** `figma.fileKey`: Figma gives it only to private plugins, so a plugin without `enablePrivatePluginApi` reads undefined. */
	readonly fileKey?: string;
	/** The root's plugin data. Give two hosts the same value to run them on one file. */
	readonly rootPluginData?: RootPluginData;
	/** The device's `figma.clientStorage`. Give two hosts the same value to run them on one device. */
	readonly clientStorage?: Map<string, unknown>;
	/** The ID of the plugin that runs. Plugin data is private to it, so a plugin with another ID reads none of it. */
	readonly pluginId?: string;
}

/** Runs a few turns of the event loop, so the bundle's awaits can run. */
async function settleTurns(): Promise<void> {
	for (let round = 0; round < 5; round += 1) {
		// oxlint-disable-next-line promise/avoid-new -- Waits one macrotask, so the bundle's awaits can run.
		await new Promise((resolve) => {
			setImmediate(resolve);
		});
	}
}

/**
 * An object whose missing members are recorded under `name` and read as undefined. Every read throws once `closed`
 * says that the plugin has closed.
 */
function recorded<T extends object>(
	name: string,
	target: T,
	missing: Set<string>,
	closed: () => boolean,
): T {
	return new Proxy(target, {
		get(object, key, receiver) {
			if (typeof key === "symbol") {
				return Reflect.get(object, key, receiver);
			}
			if (closed()) {
				throw new Error(`Cannot read ${name}.${key}: the plugin has closed`);
			}
			if (!(key in object)) {
				missing.add(`${name}.${key}`);
			}
			const value: unknown = Reflect.get(object, key, receiver);
			if (typeof value !== "function") {
				return value;
			}
			// A function that the bundle keeps refuses its call after the plugin closes, as a read does.
			return function guarded(this: unknown, ...args: unknown[]): unknown {
				if (closed()) {
					throw new Error(`Cannot call ${name}.${key}: the plugin has closed`);
				}
				return Reflect.apply(value, this, args);
			};
		},
		set(object, key, value, receiver) {
			if (typeof key !== "symbol" && closed()) {
				throw new Error(`Cannot write ${name}.${key}: the plugin has closed`);
			}
			return Reflect.set(object, key, value, receiver);
		},
	});
}

function isThenable(value: unknown): value is PromiseLike<unknown> {
	return (
		typeof value === "object" &&
		value !== null &&
		"then" in value &&
		typeof value.then === "function"
	);
}

function index(node: FakeNode, byId: Map<string, FakeNode>) {
	byId.set(node.id, node);
	for (const child of node.children ?? []) {
		index(child, byId);
	}
}

function isNode(value: unknown): value is { readonly type: unknown } {
	return typeof value === "object" && value !== null && "type" in value;
}

/** Whether a node's parent, or a parent of that, is among the nodes. */
function ancestorAmong(node: unknown, nodes: ReadonlySet<unknown>): boolean {
	let current: unknown =
		typeof node === "object" && node !== null && "parent" in node ? node.parent : null;
	while (typeof current === "object" && current !== null) {
		if (nodes.has(current)) {
			return true;
		}
		current = "parent" in current ? current.parent : null;
	}
	return false;
}

/** A host with the board on its one page. */
export function figmaHost({
	board,
	editorType = "figjam",
	command = "",
	fileKey,
	clientStorage = new Map(),
	rootPluginData = new Map(),
	pluginId = "plugin",
}: HostOptions): Host {
	const page = figmaNode({ id: "0:1", type: "PAGE", name: "Page 1", children: [...board] });
	const byId = new Map<string, FakeNode>();
	index(page, byId);
	const missing = new Set<string>();
	const posted: unknown[] = [];
	const showUi: ShowUiCall[] = [];
	const notices: string[] = [];
	const external: string[] = [];
	const registered: (() => unknown)[] = [];
	const calls: string[] = [];
	const storage = clientStorage;
	const events = new Map<string, Handler[]>();
	const timeouts = new Set<NodeJS.Timeout>();
	const intervals = new Set<NodeJS.Timeout>();
	const endings: (() => void)[] = [];
	let selection: readonly unknown[] = [];
	let onmessage: Listener | undefined;
	let shown = false;
	let ended = false;
	let selectionPending = false;
	let clicks = 0;

	const handlersOf = (event: string) => {
		const list = events.get(event) ?? [];
		events.set(event, list);
		return list;
	};
	const add = (event: string, listener: Listener, once: boolean) => {
		handlersOf(event).push({ listener, once });
	};
	const removeListener = (event: string, listener: Listener) => {
		const list = handlersOf(event);
		const at = list.findIndex((handler) => handler.listener === listener);
		if (at !== -1) {
			list.splice(at, 1);
		}
	};
	/** Calls the handlers of an event, and drops each `once` handler before its call. */
	const dispatch = (event: string, args: readonly unknown[]): Promise<unknown>[] => {
		if (ended) {
			return [];
		}
		const current = [...handlersOf(event)];
		events.set(
			event,
			current.filter((handler) => !handler.once),
		);
		return current.map(async ({ listener }) => listener(...args));
	};
	/** Settles the bundle's awaits, and then each `setTimeout` of the bundle that is still pending, whatever its delay. */
	const settle = async () => {
		await settleTurns();
		for (let wait = 0; timeouts.size > 0 && wait < 500; wait += 1) {
			// oxlint-disable-next-line promise/avoid-new -- Waits a few milliseconds of real time for a pending timer.
			await new Promise((resolve) => {
				setTimeout(resolve, 4);
			});
			await settleTurns();
		}
	};
	const fire = async (event: string, ...args: unknown[]) => {
		await Promise.all(dispatch(event, args));
		await settle();
	};
	/** Ends the run: no handler, timer or panel outlives it, and `figma` refuses every read. */
	const end = () => {
		shown = false;
		ended = true;
		events.clear();
		onmessage = undefined;
		for (const timer of timeouts) {
			clearTimeout(timer);
		}
		for (const timer of intervals) {
			clearInterval(timer);
		}
		timeouts.clear();
		intervals.clear();
		for (const ending of endings.splice(0)) {
			ending();
		}
	};
	const close = async () => {
		if (ended) {
			return;
		}
		const closing = Promise.all(dispatch("close", []));
		end();
		await closing;
		await settle();
	};
	const isEnded = () => ended;
	const ownRootData = () => {
		const data = rootPluginData.get(pluginId) ?? new Map<string, string>();
		rootPluginData.set(pluginId, data);
		return data;
	};

	const ui = {
		postMessage: (message: unknown) => {
			if (shown) {
				posted.push(structuredClone(message));
			} else {
				calls.push("ui.postMessage without a panel");
			}
		},
		on: (event: string, listener: Listener) => {
			add(`ui:${event}`, listener, false);
		},
		once: (event: string, listener: Listener) => {
			add(`ui:${event}`, listener, true);
		},
		off: (event: string, listener: Listener) => {
			removeListener(`ui:${event}`, listener);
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
			shown = false;
		},
	};
	const currentPage = {
		id: page.id,
		type: "PAGE",
		name: page.name,
		get children() {
			return page.children;
		},
		getSharedPluginData: page.getSharedPluginData.bind(page),
		setSharedPluginData: page.setSharedPluginData.bind(page),
		get selection() {
			return selection;
		},
		/** `PageNode.selection`, as the module comment gives it. */
		set selection(nodes: readonly unknown[]) {
			for (const selected of nodes) {
				if (isNode(selected) && (selected.type === "PAGE" || selected.type === "DOCUMENT")) {
					throw new Error(`Cannot select the ${selected.type.toLowerCase()} node`);
				}
			}
			const chosen = new Set(nodes);
			selection = Object.freeze([...chosen].filter((node) => !ancestorAmong(node, chosen)));
			if (!selectionPending) {
				selectionPending = true;
				setImmediate(() => {
					selectionPending = false;
					void Promise.all(dispatch("selectionchange", []));
				});
			}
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
		Image: "Image",
		Text: "Text",
		useWidgetId: () => "9:1",
		register: (component: () => unknown) => {
			if (registered.length > 0) {
				throw new Error(
					"in register: a test aid refuses a second register, which Figma's docs advise against",
				);
			}
			registered.push(component);
		},
	};
	const widgetApi = recorded("figma.widget", widget, missing, isEnded);
	const figma = recorded(
		"figma",
		{
			editorType,
			command,
			fileKey,
			mixed: Symbol("figma.mixed"),
			currentPage: recorded("figma.currentPage", currentPage, missing, isEnded),
			root: recorded(
				"figma.root",
				{
					id: "0:0",
					type: "DOCUMENT",
					name: "Riverside Loop",
					children: [page],
					/** `PluginDataMixin`: private to the plugin ID, "" for a key without data, and "" removes a key. */
					getPluginData: (key: string) => ownRootData().get(key) ?? "",
					setPluginData: (key: string, value: string) => {
						if (value === "") {
							ownRootData().delete(key);
						} else {
							ownRootData().set(key, value);
						}
					},
					getPluginDataKeys: () => [...ownRootData().keys()],
				},
				missing,
				isEnded,
			),
			ui: recorded("figma.ui", ui, missing, isEnded),
			widget: widgetApi,
			viewport: recorded(
				"figma.viewport",
				{
					/** A fixed view of the canvas: the host draws nothing, so no zoom or scroll changes it. */
					bounds: Object.freeze({ x: 0, y: 0, width: 1440, height: 900 }),
					zoom: 1,
					scrollAndZoomIntoView: () => {
						calls.push("viewport.scrollAndZoomIntoView");
					},
				},
				missing,
				isEnded,
			),
			clientStorage: recorded(
				"figma.clientStorage",
				{
					getAsync: async (key: string) => storage.get(key),
					setAsync: async (key: string, value: unknown) => {
						storage.set(key, structuredClone(value));
					},
					deleteAsync: async (key: string) => {
						storage.delete(key);
					},
					keysAsync: async () => [...storage.keys()],
				},
				missing,
				isEnded,
			),
			showUI: (html: unknown, options: unknown) => {
				if (shown) {
					calls.push("ui.replaced");
				}
				showUi.push({ html, options });
				shown = true;
			},
			on: (event: string, listener: Listener) => {
				add(event, listener, false);
			},
			once: (event: string, listener: Listener) => {
				add(event, listener, true);
			},
			off: (event: string, listener: Listener) => {
				removeListener(event, listener);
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
			closePlugin: (message?: string) => {
				if (message !== undefined) {
					notices.push(message);
				}
				void close();
			},
			getNodeByIdAsync: async (id: string) => byId.get(id) ?? null,
		},
		missing,
		isEnded,
	);
	/** `setTimeout` and `setInterval` for the bundle: the host cancels each that is still pending when the run ends. */
	const timerApi = {
		setTimeout: (callback: () => void, delay?: number) => {
			const timer = setTimeout(() => {
				timeouts.delete(timer);
				// oxlint-disable-next-line promise/prefer-await-to-callbacks -- The bundle's own timer callback.
				callback();
			}, delay);
			timeouts.add(timer);
			return timer;
		},
		clearTimeout: (timer: NodeJS.Timeout) => {
			timeouts.delete(timer);
			clearTimeout(timer);
		},
		setInterval: (callback: () => void, delay?: number) => {
			const timer = setInterval(callback, delay);
			intervals.add(timer);
			return timer;
		},
		clearInterval: (timer: NodeJS.Timeout) => {
			intervals.delete(timer);
			clearInterval(timer);
		},
	};
	return {
		page,
		posted,
		showUi,
		notices,
		external,
		calls,
		missing,
		registered,
		panelOpen: () => shown && !ended,
		click: async (handler) => {
			clicks += 1;
			const click = clicks;
			// Only the latest click ends the run when its promise settles. Figma's docs do not say what an earlier click's
			// promise does once a later click runs, so the host does not end the run for it.
			const endOwn = () => {
				if (click === clicks) {
					end();
				}
			};
			ended = false;
			// oxlint-disable-next-line promise/avoid-new -- Resolves when the code closes the plugin or the panel closes.
			const closed = new Promise<void>((resolve) => {
				endings.push(resolve);
			});
			const result: unknown = handler();
			if (isThenable(result)) {
				await Promise.race([
					Promise.resolve(result)
						.catch(() => undefined)
						.then(endOwn),
					closed,
				]);
			} else {
				endOwn();
			}
			await settle();
		},
		closePanel: close,
		node: (id) => byId.get(id),
		selection: () => selection,
		select: (nodes) => {
			currentPage.selection = nodes;
		},
		send: async (message) => {
			if (!shown) {
				calls.push("panel message without a panel");
				return;
			}
			const handlers = [
				...dispatch("ui:message", [structuredClone(message)]),
				...(onmessage === undefined || ended ? [] : [onmessage(structuredClone(message))]),
			];
			await Promise.all(handlers);
			await settle();
		},
		fire,
		handlers: (event) =>
			event === "message"
				? handlersOf("ui:message").length + (onmessage === undefined ? 0 : 1)
				: handlersOf(event).length,
		run: (code) => {
			vm.runInNewContext(code, {
				figma,
				__html__: "<html></html>",
				console,
				...timerApi,
			});
		},
	};
}
