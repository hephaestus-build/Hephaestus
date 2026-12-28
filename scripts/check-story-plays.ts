/**
 * Opens every story of a built Storybook in a plain frame, as the Storybook interface and Chromatic
 * do, and fails when a story's play or render throws there. The story tests run the same plays in
 * Vitest, which renders inside React's `act`; this check keeps the two from drifting apart (#5911).
 *
 *   node scripts/check-story-plays.ts <storybook-static> [--concurrency 6] [--only <id-substring>]
 *
 * The check reads each story's size first: the `viewport` global, or the `defaultViewport` parameter,
 * else 1440 × 900, the width Chromatic captures. Each worker keeps one document per size and switches
 * stories inside it, as the Storybook interface does. At each switch the frame compares the page with
 * the page before its first story. A story that left something behind costs the next one a new
 * document, and the report names both.
 *
 * Code that a page loads on first use runs only once in a document. So some stories open a second time,
 * in a new document, and both attempts must pass: one story for each file that the page loaded after
 * a story began to render, each story of a shared component that opens an overlay, and the narrowest such
 * story of each other file (`coldStories`).
 *
 * Each story that fails opens once more after the others, alone, in a new browser context. The report
 * shows both attempts. The second one never clears the first.
 *
 * The accessibility scan stays off here, because the story tests own its result.
 *
 * Run it in the pinned browser image: `node scripts/ci-browser.ts node scripts/check-story-plays.ts …`.
 */
import { once } from "node:events";
import { createReadStream, existsSync, globSync, statSync } from "node:fs";
import { createServer, type Server } from "node:http";
import path from "node:path";
import { setTimeout as sleep } from "node:timers/promises";

import {
	type Browser,
	type BrowserContext,
	chromium,
	type ConsoleMessage,
	type Page,
	type Request,
	type Response,
} from "playwright";

import { asArray, asRecord, asString, isRecord, readJsonFileSync } from "./lib/json.ts";

export interface Size {
	width: number;
	height: number;
}

export const DEFAULT_SIZE: Size = { width: 1440, height: 900 };

export type Outcome =
	| "passed"
	| "play-failed"
	| "render-failed"
	| "missing"
	| "timeout"
	| "unknown-size";

export interface Result {
	id: string;
	size: Size;
	outcome: Outcome;
	detail: string;
	/** The last stories that ran before it in the same document, when it did not open on its own. */
	after?: readonly string[];
}

/** What the page reports about the story it rendered, to choose its viewport. */
export interface ViewportRequest {
	key: string | undefined;
	options: unknown;
}

const pixels = (value: unknown): number | undefined => {
	if (typeof value !== "string") {
		return undefined;
	}
	const size = /^(?<size>\d+)px$/u.exec(value)?.groups?.size;
	return size === undefined ? undefined : Number(size);
};

/** The size a story names through the viewport addon, or `undefined` when it names none. */
export function viewportSize({ key, options }: ViewportRequest): Size | undefined {
	if (key === undefined || key === "" || !isRecord(options)) {
		return undefined;
	}
	const option = options[key];
	const styles = isRecord(option) ? option.styles : undefined;
	if (!isRecord(styles)) {
		throw new Error(`The story names viewport "${key}", which the preview does not define`);
	}
	const width = pixels(styles.width);
	const height = pixels(styles.height);
	if (width === undefined || height === undefined) {
		throw new Error(`Viewport "${key}" must give its width and height in px`);
	}
	return { width, height };
}

/**
 * A browser's whole message for a module that the page could not fetch, as an error's message or as
 * the console logs it: Chromium's and Firefox's end in the module's URL, WebKit's is one sentence.
 * Anchored at both ends, so a render error that only contains such a message does not match.
 */
const MODULE_FETCH =
	/^(?:TypeError: )?(?:(?:Failed to fetch|error loading) dynamically imported module: https?:\/\/\S+|Importing a module script failed\.)$/u;

/** The console's line for a request that failed, which a failed module fetch also logs. */
const resourceFailed = (text: string) => text.startsWith("Failed to load resource: ");

/**
 * Why Storybook reported a story missing. Its event carries no error, but it logs the error it caught
 * first. Any error other than a failed fetch is the reason, so a fetch error cannot hide an exception.
 */
export function missingReason(consoleErrors: readonly string[]): string {
	const errors = consoleErrors.filter((text) => text.trim() !== "");
	const other = errors.find((text) => !MODULE_FETCH.test(text) && !resourceFailed(text));
	return other ?? errors.find((text) => MODULE_FETCH.test(text)) ?? "";
}

export interface Failure extends Result {
	/** Whether it failed again when it opened on its own. */
	repeat: "consistent" | "intermittent";
	/** The second attempt, when the story opened again. */
	again: Result | undefined;
}

/** Every story that failed. The second attempt tells how it fails, and never clears it. */
export function failures(firstPass: readonly Result[], rerun: readonly Result[]): Failure[] {
	const again = new Map(rerun.map((result) => [result.id, result]));
	return firstPass
		.filter((result) => result.outcome !== "passed")
		.map((result): Failure => {
			const second = again.get(result.id);
			return {
				...result,
				repeat: second?.outcome === "passed" ? "intermittent" : "consistent",
				again: second,
			};
		});
}

/** Check the generated index so inherited tags and per-story exclusions both count. */
export function storyIds(index: unknown, sourceFiles: string[]): string[] {
	const missing = new Set(sourceFiles);
	const entries = asRecord(asRecord(index, "index.json").entries, "index.json entries");
	const docs = new Set<string>();
	const visible = new Map<string, string>();
	const stories: string[] = [];
	for (const [key, value] of Object.entries(entries)) {
		const entry = asRecord(value, key);
		const id = asString(entry.id, `${key} id`);
		const tags = asArray(entry.tags, `${key} tags`);
		const title = asString(entry.title, `${key} title`);
		if (entry.type === "story") {
			stories.push(id);
			missing.delete(asString(entry.importPath, `${key} importPath`).replace(/^\.\//u, ""));
			for (const tag of ["dev", "autodocs", "test"]) {
				if (!tags.includes(tag)) {
					throw new Error(`Story ${id} is missing the "${tag}" tag.`);
				}
			}
			visible.set(title, id);
		} else if (entry.type === "docs" && tags.includes("dev") && tags.includes("autodocs")) {
			docs.add(title);
		}
	}
	if (missing.size > 0) {
		throw new Error(`No story in the index for ${[...missing].join(", ")}.`);
	}
	for (const [title, id] of visible) {
		if (!docs.has(title)) {
			throw new Error(`No Autodocs page for ${title} (${id}).`);
		}
	}
	return stories;
}

const CONTENT_TYPES: Readonly<Record<string, string>> = {
	".css": "text/css",
	".html": "text/html",
	".ico": "image/x-icon",
	".js": "text/javascript",
	".json": "application/json",
	".mjs": "text/javascript",
	".png": "image/png",
	".svg": "image/svg+xml",
	".woff": "font/woff",
	".woff2": "font/woff2",
};

async function serve(root: string): Promise<{ server: Server; origin: string }> {
	const server = createServer((request, response) => {
		const { pathname } = new URL(request.url ?? "/", "http://127.0.0.1");
		let file = path.join(root, decodeURIComponent(pathname));
		if (file !== root && !file.startsWith(root + path.sep)) {
			response.writeHead(403).end();
			return;
		}
		if (existsSync(file) && statSync(file).isDirectory()) {
			file = path.join(file, "index.html");
		}
		if (!existsSync(file)) {
			response.writeHead(404).end();
			return;
		}
		// MSW registers its worker from the root of the Storybook.
		response.writeHead(200, {
			"content-type": CONTENT_TYPES[path.extname(file)] ?? "application/octet-stream",
			"service-worker-allowed": "/",
			// A built asset has its hash in its name, so a second document reads it from the browser's cache.
			...(file.startsWith(path.join(root, "assets") + path.sep)
				? { "cache-control": "public, max-age=31536000, immutable" }
				: {}),
		});
		createReadStream(file).pipe(response);
	});
	server.listen(0, "127.0.0.1");
	await once(server, "listening");
	const address = server.address();
	if (!isRecord(address) || typeof address.port !== "number") {
		throw new Error("The static server has no port");
	}
	return { server, origin: `http://127.0.0.1:${address.port}` };
}

/** What the frame saw of one Storybook channel event, reduced to what the check needs. */
export interface LifecycleEvent {
	type: string;
	/** The story an event names: the argument of `storyRendered`, the `storyId` of a phase change. */
	storyId?: string | undefined;
	/** The `newPhase` of `storyRenderPhaseChanged`. */
	phase?: string | undefined;
	/** The message of an error event. */
	message?: string | undefined;
}

type FailureOutcome = Exclude<Outcome, "passed" | "timeout" | "unknown-size">;

/**
 * The events that fail a story, most telling first. They carry no story ID: a frame renders one
 * story, the one in its URL. `storyMissing` also reports a story that exists but did not load, such
 * as one whose module request failed; `configError` reports a preview or index that did not load.
 */
const FAILURE_EVENTS: readonly (readonly [event: string, outcome: FailureOutcome])[] = [
	["configError", "render-failed"],
	["storyThrewException", "render-failed"],
	["storyErrored", "render-failed"],
	["playFunctionThrewException", "play-failed"],
	// A rejected promise or a thrown timer callback during the play. Storybook still announces the
	// story as rendered afterwards, so this event must outrank `storyRendered`.
	["unhandledErrorsWhilePlaying", "play-failed"],
	["storyMissing", "missing"],
];
/** Storybook announces a rendered story after its play function finished, but before `afterEach`. */
const RENDERED_EVENT = "storyRendered";
/**
 * Storybook announces a finished story after `afterEach`, which can still throw. Its payload is
 * `{ storyId, status, reporters }` (`storybook/dist/preview/_chunks/runtime-D0rb_m3B.js`, around
 * line 2772). Only `storyId` matters here: `status` is also `error` for a failed accessibility
 * report, which the story tests own.
 */
const FINISHED_EVENT = "storyFinished";
const PHASE_EVENT = "storyRenderPhaseChanged";
export const WATCHED_EVENTS: readonly string[] = [
	...FAILURE_EVENTS.map(([event]) => event),
	RENDERED_EVENT,
	FINISHED_EVENT,
	PHASE_EVENT,
];

/** How long a story may take to finish its play, and how long each other call to the frame may take. */
export interface Budgets {
	timeoutMs: number;
	pollMs: number;
	/** For each call to a frame after its story decided, and for closing a context. */
	callMs: number;
}

const BUDGETS: Budgets = { timeoutMs: 30_000, pollMs: 10, callMs: 5000 };

/** How long the frame may take to load the module of every story, to read its size. */
const CATALOG_MS = 120_000;

export interface Resolution {
	outcome: Outcome;
	detail: string;
}

/** The most telling failure event, with the outcome it means. */
function failureOf(
	events: readonly LifecycleEvent[],
): { event: LifecycleEvent; outcome: FailureOutcome } | undefined {
	for (const [type, outcome] of FAILURE_EVENTS) {
		const event = events.find((each) => each.type === type);
		if (event !== undefined) {
			return { event, outcome };
		}
	}
	return undefined;
}

/**
 * What the events decide about story `id`, or `undefined` while they decide nothing yet. Any failure
 * event outranks a pass. A story passes once Storybook has announced both its render and its finish,
 * for the requested story only. The detail is the event's name and its message, unredacted: print
 * it through `describeFailure`.
 */
export function resolveOutcome(
	events: readonly LifecycleEvent[],
	id: string,
): Resolution | undefined {
	const failure = failureOf(events);
	if (failure !== undefined) {
		const { type, message } = failure.event;
		return {
			outcome: failure.outcome,
			detail: message === undefined ? type : `${type}: ${message}`,
		};
	}
	const announced = (type: string) =>
		events.some((event) => event.type === type && event.storyId === id);
	return announced(RENDERED_EVENT) && announced(FINISHED_EVENT)
		? { outcome: "passed", detail: "" }
		: undefined;
}

/** The last phase Storybook reported for story `id`, to show where a story that never finished stopped. */
export function lastPhase(events: readonly LifecycleEvent[], id: string): string | undefined {
	return events.findLast((event) => event.type === PHASE_EVENT && event.storyId === id)?.phase;
}

const TIMED_OUT = Symbol("timed out");

/** The result of `pending`, or `TIMED_OUT` when it does not settle within `ms`. */
async function within<T>(pending: Promise<T>, ms: number): Promise<T | typeof TIMED_OUT> {
	const timer = new AbortController();
	try {
		return await Promise.race([
			pending,
			sleep(Math.max(ms, 0), TIMED_OUT, { signal: timer.signal }),
		]);
	} finally {
		timer.abort();
	}
}

/**
 * Polls the frame's events until they decide the story, or `timeoutMs` pass. A read of the frame
 * that does not settle in time ends the wait, and its later answer counts for nothing, because
 * Playwright's `evaluate` has no timeout of its own. `responsive` is `false` only then: do not send
 * the frame more requests. A read that settled in time counts, even when a busy event loop resumes
 * this wait after the deadline.
 */
export async function awaitOutcome(
	read: () => Promise<readonly LifecycleEvent[]>,
	id: string,
	timeoutMs: number,
	pollMs = 50,
): Promise<Resolution & { events: readonly LifecycleEvent[]; responsive: boolean }> {
	const deadline = Date.now() + timeoutMs;
	let events: readonly LifecycleEvent[] = [];
	for (;;) {
		const remaining = deadline - Date.now();
		if (remaining <= 0) {
			return { outcome: "timeout", detail: "", events, responsive: true };
		}
		const snapshot = await within(read(), remaining);
		if (snapshot === TIMED_OUT) {
			return { outcome: "timeout", detail: "the frame did not answer", events, responsive: false };
		}
		events = snapshot;
		const resolution = resolveOutcome(events, id);
		if (resolution !== undefined) {
			return { ...resolution, events, responsive: true };
		}
		await sleep(Math.min(pollMs, Math.max(deadline - Date.now(), 0)));
	}
}

/** A request without its query or fragment, which can carry a token, with how it ended. */
export function describeRequest(method: string, url: string, ending: number | string): string {
	return `${method} ${withoutQuery(url)} → ${ending}`;
}

/** `url` without its query or fragment, or `[url]` for a text that does not parse as one. */
function withoutQuery(url: string): string {
	if (!URL.canParse(url)) {
		return "[url]";
	}
	const { origin, pathname } = new URL(url);
	return `${origin}${pathname}`;
}

/**
 * The one-line detail of a failed story: the first line of what Storybook said, with each URL in it
 * cut to its path, then where the story stopped. The rest of a message can carry a response body.
 */
export function describeFailure(
	message: string,
	phase: string | undefined,
	request: string | undefined,
): string {
	const summary = (message.split("\n")[0] ?? "")
		.replaceAll(/\b[a-z][a-z0-9+.-]*:\/\/\S+/giu, withoutQuery)
		.trim()
		.slice(0, 400);
	return [
		summary,
		`last phase: ${phase ?? "none"}`,
		request === undefined ? "" : `first failed request: ${request}`,
	]
		.filter((part) => part !== "")
		.join("; ");
}

declare global {
	interface Window {
		__storyPlays?: {
			events: LifecycleEvent[];
			overlay: boolean;
			leftovers: string[];
			/** When the story began to render, on the page's clock. */
			renderedAt: number | undefined;
		};
	}
}

/**
 * Records the events of Storybook's channel in the frame. Runs in the page, so it closes over
 * nothing. The channel appears while the preview loads, and Storybook may announce events before
 * this script finds it. `channel.last(event)` keeps the arguments of the latest such event, so the
 * script subscribes and, in the same turn of the event loop, reads what it missed.
 */
export function listenToStorybook(names: readonly string[]) {
	const plays: NonNullable<Window["__storyPlays"]> = {
		events: [],
		overlay: false,
		leftovers: [],
		renderedAt: undefined,
	};
	window.__storyPlays = plays;
	// The page runs this function on its own, without the module around it.
	// oxlint-disable-next-line unicorn/consistent-function-scoping
	const read = (value: unknown, key: string): unknown =>
		typeof value === "object" && value !== null ? Reflect.get(value, key) : undefined;
	// oxlint-disable-next-line unicorn/consistent-function-scoping
	const text = (value: unknown) => (typeof value === "string" ? value : undefined);
	const record = (type: string, args: unknown) => {
		const first: unknown = Array.isArray(args) ? args[0] : undefined;
		// `unhandledErrorsWhilePlaying` sends a list of errors, the other events send one.
		const head: unknown = Array.isArray(first) ? first[0] : first;
		if (text(read(head, "newPhase")) === "rendering") {
			plays.renderedAt ??= performance.now();
		}
		plays.events.push({
			type,
			storyId: text(head) ?? text(read(head, "storyId")),
			phase: text(read(head, "newPhase")),
			message: text(read(head, "message")) ?? text(read(head, "title")),
		});
	};
	const hook = () => {
		const channel: unknown = Reflect.get(window, "__STORYBOOK_ADDONS_CHANNEL__");
		const on = read(channel, "on");
		const last = read(channel, "last");
		if (typeof on !== "function" || typeof last !== "function") {
			setTimeout(hook, 10);
			return;
		}
		for (const name of names) {
			Reflect.apply(on, channel, [
				name,
				(...args: unknown[]) => {
					record(name, args);
				},
			]);
			const missed: unknown = Reflect.apply(last, channel, [name]);
			if (missed !== undefined) {
				record(name, missed);
			}
		}
	};
	hook();
}

/**
 * Watches what the stories of a document do to it. Runs in the page, before Storybook. Storybook
 * announces `storyPrepared` after it has removed the last story and before it renders the next one.
 * So the first one shows the page that every story should find, and a later one shows what the last
 * story left. The next story also starts without storage, focus or a selection.
 */
export function watchDocument() {
	/** The overlays a person opens. The toast region is a popover too, but every page has it open. */
	const OVERLAY =
		"dialog, [role=dialog], [role=alertdialog], [role=menu], [role=listbox], [role=tooltip]";
	document.addEventListener(
		"beforetoggle",
		(event) => {
			const { target } = event;
			if (
				window.__storyPlays !== undefined &&
				event.newState === "open" &&
				target instanceof Element &&
				(target.matches(OVERLAY) || target.querySelector(OVERLAY) !== null)
			) {
				window.__storyPlays.overlay = true;
			}
		},
		{ capture: true },
	);
	// Storybook's own classes and the theme, which every story sets again before it renders.
	// The page runs this function on its own, without the module around it.
	// oxlint-disable-next-line unicorn/consistent-function-scoping
	const isManaged = (name: string) => name.startsWith("sb-") || name === "light" || name === "dark";
	// Storybook's accessibility addon sets `filter: none` on the body with the first story and leaves it there.
	const partsOf = (element: Element, name: string, value: string) =>
		name === "class"
			? value.split(/\s+/u).filter((each) => !isManaged(each))
			: value
					.split(";")
					.filter((each) => element !== document.body || each.trim() !== "filter: none");
	const attributes = (element: Element) =>
		[...element.attributes].flatMap(({ name, value }) => {
			if (name !== "class" && name !== "style") {
				return [`<${element.localName}> ${name}="${value}"`];
			}
			const kept = partsOf(element, name, value)
				.map((each) => each.trim())
				.filter((each) => each !== "")
				.join(name === "class" ? " " : "; ");
			return kept === "" ? [] : [`<${element.localName}> ${name}="${kept}"`];
		});
	// A node that a tool adds once to a page and keeps: Storybook's highlight layer while it holds only its menu
	// and its style, and the span in which Recharts measures text. A second one, or one of another shape, is a
	// leftover.
	const KEPT_BY_TOOLS = [
		"div#storybook-highlights-root:has(> #storybook-highlights-menu):not(:has(> :not(#storybook-highlights-menu, style)))",
		'span#recharts_measurement_span[aria-hidden="true"]',
	];
	const isKeptByATool = (child: Element) =>
		KEPT_BY_TOOLS.some(
			(kept) => child.matches(kept) && document.body.querySelector(`:scope > ${kept}`) === child,
		);
	const read = () => [
		`address ${location.pathname}${location.hash}`,
		...attributes(document.documentElement),
		...attributes(document.body),
		// The preview removes UI SDK's live regions itself, before each story (`beforeEachStory`).
		...[...document.body.children]
			.filter((child) => !child.matches("script, style, [data-ui-sdk-announcer]"))
			.filter((child) => !isKeptByATool(child))
			.map(
				(child) => `<${child.localName}${child.id === "" ? "" : ` id="${child.id}"`}> in <body>`,
			),
		// `mount` and `checkDirection` of UI SDK's test helpers add a style for jsdom and keep it. In a browser its
		// `display: block !important` puts an open drawer at the wrong edge.
		...[...document.head.querySelectorAll("style[data-ui-sdk-testing]")].map(
			() => "<style data-ui-sdk-testing> in <head>",
		),
	];
	let clean: readonly string[] | undefined;
	const onPrepared = () => {
		const now = read();
		if (clean === undefined) {
			clean = now;
		} else if (window.__storyPlays !== undefined) {
			const before = [...clean];
			const added = now.filter((each) => {
				const index = before.indexOf(each);
				if (index !== -1) {
					before.splice(index, 1);
				}
				return index === -1;
			});
			window.__storyPlays.leftovers = [...added, ...before.map((each) => `no ${each}`)];
		}
		localStorage.clear();
		sessionStorage.clear();
		getSelection()?.removeAllRanges();
		if (document.activeElement instanceof HTMLElement) {
			document.activeElement.blur();
		}
	};
	const hook = () => {
		const channel: unknown = Reflect.get(window, "__STORYBOOK_ADDONS_CHANNEL__");
		const on: unknown =
			typeof channel === "object" && channel !== null ? Reflect.get(channel, "on") : undefined;
		if (typeof on !== "function") {
			setTimeout(hook, 0);
			return;
		}
		Reflect.apply(on, channel, ["storyPrepared", onPrepared]);
	};
	// The default buffer holds 250 entries, fewer than a page that switches stories can load.
	performance.setResourceTimingBufferSize(10_000);
	hook();
}

/** Asks Storybook for another story in the same document, as its interface does. Runs in the page. */
export function selectStory(id: string) {
	const channel: unknown = Reflect.get(window, "__STORYBOOK_ADDONS_CHANNEL__");
	const emit: unknown =
		typeof channel === "object" && channel !== null ? Reflect.get(channel, "emit") : undefined;
	if (window.__storyPlays === undefined || typeof emit !== "function") {
		throw new Error("The frame has no Storybook channel");
	}
	performance.clearResourceTimings();
	Object.assign(window.__storyPlays, {
		events: [],
		overlay: false,
		leftovers: [],
		renderedAt: undefined,
	});
	Reflect.apply(emit, channel, ["setCurrentStory", { storyId: id, viewMode: "story" }]);
}

/** What a story says about itself before it renders. */
export interface Description {
	viewport: ViewportRequest;
	/** The story's file, from `webapp/`, such as `./src/components/ui/dialog.stories.tsx`. */
	file: string;
	/** Why the story said nothing: its module did not load. */
	error?: string;
}

/**
 * Reads each story's file and the viewport it asks for, without rendering it. Runs in the page. A
 * story whose module does not load has no known size, so it says why instead.
 */
export async function describeStories(ids: readonly string[]): Promise<Description[]> {
	// The page runs this function on its own, without the module around it.
	// oxlint-disable-next-line unicorn/consistent-function-scoping
	const read = (value: unknown, key: string): unknown =>
		typeof value === "object" && value !== null ? Reflect.get(value, key) : undefined;
	const preview: unknown = Reflect.get(window, "__STORYBOOK_PREVIEW__");
	const load = read(preview, "loadStory");
	if (typeof load !== "function") {
		throw new TypeError("The frame has no Storybook preview");
	}
	await read(preview, "storeInitializationPromise");
	return Promise.all(
		ids.map(async (storyId) => {
			let story: unknown;
			try {
				story = await Reflect.apply(load, preview, [{ storyId }]);
			} catch (error) {
				return {
					viewport: { key: undefined, options: undefined },
					file: "",
					error: error instanceof Error ? error.message : String(error),
				};
			}
			const global = read(read(story, "storyGlobals"), "viewport");
			const parameter = read(read(story, "parameters"), "viewport");
			const key = [
				typeof global === "string" ? global : read(global, "value"),
				read(parameter, "defaultViewport"),
			].find((value) => typeof value === "string" && value !== "");
			const file = read(read(story, "parameters"), "fileName");
			return {
				viewport:
					typeof key === "string"
						? { key, options: { [key]: read(read(parameter, "options"), key) } }
						: { key: undefined, options: undefined },
				file: typeof file === "string" ? file : "",
			};
		}),
	);
}

/** Reads the viewport the rendered story asks for. Runs in the page. */
export function requestedViewport(): ViewportRequest {
	// The page runs this function on its own, without the module around it.
	// oxlint-disable-next-line unicorn/consistent-function-scoping
	const read = (value: unknown, key: string): unknown =>
		typeof value === "object" && value !== null ? Reflect.get(value, key) : undefined;
	const story = read(read(Reflect.get(window, "__STORYBOOK_PREVIEW__"), "currentRender"), "story");
	const global =
		read(read(story, "storyGlobals"), "viewport") ?? read(read(story, "globals"), "viewport");
	const parameter = read(read(story, "parameters"), "viewport");
	const fromGlobal = typeof global === "string" ? global : read(global, "value");
	const fromParameter = read(parameter, "defaultViewport");
	const key = [fromGlobal, fromParameter].find(
		(value) => typeof value === "string" && value !== "",
	);
	return { key: typeof key === "string" ? key : undefined, options: read(parameter, "options") };
}

export interface Trace {
	/** Whether the story opened an overlay, such as a dialog, a menu or a tooltip. */
	overlay: boolean;
	/** The scripts that the page loaded after the story began to render. */
	late: readonly string[];
	/** What the story before it left on the page. */
	leftovers: readonly string[];
}

/** What the check asks of one page. `pageOf` adapts a Playwright page; the tests stand in for it. */
export interface FramePage {
	/** Loads a story in a new document. */
	open: (url: string) => Promise<void>;
	/** Switches to a story inside the open document. */
	select: (id: string) => Promise<void>;
	events: () => Promise<readonly LifecycleEvent[]>;
	/** What each story says about itself, in the order of `ids`. */
	describe: (ids: readonly string[]) => Promise<readonly Description[]>;
	/** What the story did to its document. Also clears the storage of the page. */
	leave: () => Promise<Trace>;
	/** Reports the first failed request of the page, as text, until the returned function stops it. */
	watchRequests: (onFailure: (request: string) => void) => () => void;
	/** Reports each error the page logs, until the returned function stops it. */
	watchConsole: (onError: (text: string) => void) => () => void;
}

/** A browser context with one page per viewport size. */
export interface FrameContext {
	page: (size: Size) => Promise<FramePage>;
	close: () => Promise<void>;
}

export type OpenContext = () => Promise<FrameContext>;

function pageOf(page: Page): FramePage {
	return {
		open: async (url) => {
			await page.goto(url, { waitUntil: "load" });
		},
		events: async () => (await page.evaluate(() => window.__storyPlays?.events)) ?? [],
		select: async (id) => page.evaluate(selectStory, id),
		describe: async (ids) => page.evaluate(describeStories, ids),
		leave: async () =>
			page.evaluate(() => {
				localStorage.clear();
				sessionStorage.clear();
				const { overlay = false, leftovers = [], renderedAt } = window.__storyPlays ?? {};
				const late = performance
					.getEntriesByType("resource")
					.filter(({ startTime }) => renderedAt !== undefined && startTime >= renderedAt)
					.map(({ name }) => new URL(name).pathname)
					.filter((name) => name.endsWith(".js"));
				return { overlay, late, leftovers };
			}),
		watchRequests: (onFailure) => {
			const onResponse = (response: Response) => {
				if (response.status() >= 400) {
					const sent = response.request();
					onFailure(describeRequest(sent.method(), sent.url(), response.status()));
				}
			};
			const onRequestFailed = (failed: Request) => {
				const reason = failed.failure()?.errorText ?? "failed";
				// A request that the browser cancelled is not a failure of the server.
				if (!reason.includes("ERR_ABORTED")) {
					onFailure(describeRequest(failed.method(), failed.url(), reason));
				}
			};
			page.on("response", onResponse);
			page.on("requestfailed", onRequestFailed);
			return () => {
				page.off("response", onResponse);
				page.off("requestfailed", onRequestFailed);
			};
		},
		watchConsole: (onError) => {
			const onMessage = (message: ConsoleMessage) => {
				if (message.type() === "error") {
					onError(message.text());
				}
			};
			page.on("console", onMessage);
			return () => {
				page.off("console", onMessage);
			};
		},
	};
}

/** Opens a browser context per worker. Its pages share the HTTP cache, so a new document is cheap. */
export function playwrightContexts(browser: Browser): OpenContext {
	return async () => {
		// Reduced motion, as the story tests run (the `storybook` project in `webapp/vite.config.ts`).
		const context: BrowserContext = await browser.newContext({
			deviceScaleFactor: 1,
			locale: "en-US",
			reducedMotion: "reduce",
		});
		await context.addInitScript(listenToStorybook, WATCHED_EVENTS);
		await context.addInitScript(watchDocument);
		const pages = new Map<string, FramePage>();
		return {
			page: async (size) => {
				const key = `${size.width}x${size.height}`;
				const existing = pages.get(key);
				if (existing !== undefined) {
					return existing;
				}
				const page = await context.newPage();
				await page.setViewportSize(size);
				const framePage = pageOf(page);
				pages.set(key, framePage);
				return framePage;
			},
			close: async () => context.close(),
		};
	};
}

/**
 * A worker's frames: one context with a page per size, opened when a story first needs one. A page
 * holds an open document until something in it went wrong. A context whose frame stopped answering is
 * retired, because a new page in it would share its storage.
 */
class Frames {
	readonly #open: OpenContext;
	readonly #closeMs: number;
	/** The stories of each page's open document, when it can take another one. */
	readonly #ready = new Map<FramePage, readonly string[]>();
	#context: FrameContext | undefined;
	/** How many documents the worker loaded. */
	documents = 0;

	constructor(open: OpenContext, closeMs: number) {
		this.#open = open;
		this.#closeMs = closeMs;
	}

	async page(size: Size): Promise<FramePage> {
		this.#context ??= await this.#open();
		return this.#context.page(size);
	}

	/** The last stories of the page's document, or `undefined` when it can take no other story. */
	earlier(page: FramePage): readonly string[] | undefined {
		return this.#ready.get(page);
	}

	/** Lets the page's document take another story after `stories`, or no other one. */
	keep(page: FramePage, stories: readonly string[] | undefined) {
		if (stories === undefined) {
			this.#ready.delete(page);
		} else {
			this.#ready.set(page, stories.slice(-REPORTED_BEFORE));
		}
	}

	/** Closes the context, without waiting longer than the budget for a context that hangs. */
	async close(): Promise<void> {
		const context = this.#context;
		this.#context = undefined;
		this.#ready.clear();
		if (context !== undefined) {
			// Nothing in a retired context matters, so a failure to close it is no failure of the check.
			await within(
				context.close().catch(() => undefined),
				this.#closeMs,
			);
		}
	}
}

export interface Settled extends Resolution {
	events: readonly LifecycleEvent[];
	trace: Trace;
	/** `false` when the frame stopped answering: close its context before using another page. */
	responsive: boolean;
}

/** How many earlier stories of the document the report names for a story that failed in place. */
const REPORTED_BEFORE = 3;

const NO_TRACE: Trace = { overlay: false, late: [], leftovers: [] };

/**
 * Waits for the story to decide, then reads what it did to its document. No call waits longer than
 * its budget: Playwright's `evaluate` has no timeout of its own.
 */
export async function settleStory(
	page: FramePage,
	id: string,
	{ timeoutMs, pollMs, callMs }: Budgets,
): Promise<Settled> {
	const waited = await awaitOutcome(async () => page.events(), id, timeoutMs, pollMs);
	if (!waited.responsive) {
		return { ...waited, trace: NO_TRACE };
	}
	const trace = await within(page.leave(), callMs);
	if (trace === TIMED_OUT) {
		// A story that decided and then hung its frame is not a pass the next story can build on.
		const stalled = waited.outcome === "passed";
		return {
			...waited,
			outcome: stalled ? "timeout" : waited.outcome,
			detail: stalled ? "the frame did not answer" : waited.detail,
			trace: NO_TRACE,
			responsive: false,
		};
	}
	return { ...waited, trace };
}

/**
 * Starts the story and settles it. A document that does not load, or that the story navigates away,
 * fails only this story. A failure that its frame already recorded outranks the error, so that a slow
 * document cannot hide a play that threw. The page may hold a half-loaded document or a crash, so the
 * caller retires its context.
 */
async function runStory(
	page: FramePage,
	start: () => Promise<void>,
	id: string,
	budgets: Budgets,
): Promise<Settled> {
	try {
		await start();
		return await settleStory(page, id, budgets);
	} catch (error) {
		const recorded = await within(
			page.events().catch(() => []),
			budgets.callMs,
		);
		const events = recorded === TIMED_OUT ? [] : recorded;
		const resolution = resolveOutcome(events, id);
		const loadError: Resolution = {
			outcome:
				error instanceof Error && error.name === "TimeoutError" ? "timeout" : "render-failed",
			detail: error instanceof Error ? error.message : String(error),
		};
		return {
			...(resolution === undefined || resolution.outcome === "passed" ? loadError : resolution),
			events,
			trace: NO_TRACE,
			responsive: false,
		};
	}
}

/** The document of one story. The accessibility scan stays off: the story tests own its result. */
const storyUrl = (origin: string, id: string) =>
	`${origin}/iframe.html?id=${encodeURIComponent(id)}&viewMode=story&globals=a11y.manual:!true`;

export interface Story {
	id: string;
	size: Size;
	file: string;
}

/** A story that opened in place, with what it did to its page. */
export interface Visited {
	story: Story;
	trace: Trace;
}

/**
 * The stories that also open on a cold page, with the reason. What a cold page can show is code or
 * state that loads late, so there is one story for each script that some page loaded late. A shared
 * component's own stories test how its overlay arrives, so each of them that opens one is cold too. In a
 * product area, the narrowest story of each file that opens an overlay stands for the file, so that
 * the cold pages stay few.
 */
export function coldStories(visited: readonly Visited[]): Map<Story, string> {
	const cold = new Map<Story, string>();
	const covered = new Set<string>();
	const narrowest = new Map<string, Story>();
	for (const { story, trace } of visited.toSorted((a, b) => a.story.id.localeCompare(b.story.id))) {
		const late = trace.late.filter((script) => !covered.has(script));
		for (const script of late) {
			covered.add(script);
		}
		if (late.length > 0) {
			cold.set(story, `loads ${late.map((script) => path.posix.basename(script)).join(", ")}`);
		} else if (trace.overlay && story.file.startsWith("./src/components/")) {
			cold.set(story, SHARED_OVERLAY);
		}
		if (trace.overlay && !story.file.startsWith("./src/components/")) {
			const known = narrowest.get(story.file);
			if (known === undefined || story.size.width < known.size.width) {
				narrowest.set(story.file, story);
			}
		}
	}
	for (const story of narrowest.values()) {
		if (!cold.has(story)) {
			cold.set(story, AREA_OVERLAY);
		}
	}
	return cold;
}

const SHARED_OVERLAY = "opens an overlay of a shared component";
const AREA_OVERLAY = "is the narrowest story of its file that opens an overlay";

/** Switches the story. The story before it can freeze the frame after its own result, so the switch has a budget. */
async function selectWithin(page: FramePage, id: string, callMs: number): Promise<void> {
	if ((await within(page.select(id), callMs)) === TIMED_OUT) {
		throw Object.assign(new Error("the frame did not answer the switch to this story"), {
			name: "TimeoutError",
		});
	}
}

/** Opens a story in a new document, or in the page's open one when `inPlace` allows it. */
async function openStory(
	frames: Frames,
	origin: string,
	{ id, size }: Pick<Story, "id" | "size">,
	inPlace: boolean,
	budgets: Budgets,
): Promise<{ result: Result; trace: Trace; previous: string | undefined }> {
	const page = await frames.page(size);
	const earlier = inPlace ? frames.earlier(page) : undefined;
	if (earlier === undefined) {
		frames.documents += 1;
	}
	// The first request that failed, to tell a story whose files did not load from one that threw.
	let failedRequest: string | undefined;
	const stopWatching = page.watchRequests((request) => {
		failedRequest ??= request;
	});
	const consoleErrors: string[] = [];
	const stopListening = page.watchConsole((text) => {
		consoleErrors.push(text);
	});
	try {
		const settled = await runStory(
			page,
			async () =>
				earlier === undefined
					? page.open(storyUrl(origin, id))
					: selectWithin(page, id, budgets.callMs),
			id,
			budgets,
		);
		const { outcome, events, trace, responsive } = settled;
		const reason = outcome === "missing" ? missingReason(consoleErrors) : "";
		const detail = reason === "" ? settled.detail : `${settled.detail}: ${reason}`;
		if (!responsive) {
			await frames.close();
		}
		const clean = responsive && outcome === "passed" && trace.leftovers.length === 0;
		frames.keep(page, clean ? [...(earlier ?? []), id] : undefined);
		return {
			result: {
				id,
				size,
				outcome,
				detail:
					outcome === "passed" ? "" : describeFailure(detail, lastPhase(events, id), failedRequest),
				...(outcome === "passed" || earlier === undefined ? {} : { after: earlier }),
			},
			trace,
			previous: earlier?.at(-1),
		};
	} finally {
		stopWatching();
		stopListening();
	}
}

/** Reads the size and the file of every story in one document, so that each story opens once, at its own size. */
async function readStories(
	openContext: OpenContext,
	origin: string,
	ids: readonly string[],
	budgets: Budgets,
): Promise<{ stories: Story[]; unknown: Result[] }> {
	const [first] = ids;
	if (first === undefined) {
		return { stories: [], unknown: [] };
	}
	const frames = new Frames(openContext, budgets.callMs);
	try {
		const page = await frames.page(DEFAULT_SIZE);
		await page.open(storyUrl(origin, first));
		const descriptions = await within(page.describe(ids), CATALOG_MS);
		if (descriptions === TIMED_OUT || descriptions.length !== ids.length) {
			throw new Error("Storybook did not describe the stories");
		}
		const stories: Story[] = [];
		const unknown: Result[] = [];
		for (const [index, id] of ids.entries()) {
			try {
				const { viewport, file, error } = descriptions[index] ?? {
					viewport: { key: undefined, options: undefined },
					file: "",
					error: "Storybook did not describe the story",
				};
				if (error !== undefined) {
					// At the default size it could pass where its own size fails.
					const detail = describeFailure(`its module did not load: ${error}`, undefined, undefined);
					unknown.push({ id, size: DEFAULT_SIZE, outcome: "unknown-size", detail });
					continue;
				}
				stories.push({ id, size: viewportSize(viewport) ?? DEFAULT_SIZE, file });
			} catch (error) {
				// The story tests render such a story at another width than it claims, so it fails here.
				const detail = error instanceof Error ? error.message : String(error);
				unknown.push({ id, size: DEFAULT_SIZE, outcome: "unknown-size", detail });
			}
		}
		return { stories, unknown };
	} finally {
		await frames.close();
	}
}

export interface Pass {
	results: Result[];
	/** The stories that opened again on a cold page, with the reason. */
	cold: ReadonlyMap<Story, string>;
	coldSeconds: number;
	documents: number;
	/** What the stories left on the page, and the stories that found it there. */
	leftovers: Leftover[];
}

interface Leftover {
	/** The story that left the marks. */
	after: string;
	/** The story that found them. */
	before: string;
	marks: readonly string[];
}

const MOST_REASONS = 10;

/** The most frequent marks first, so that a mark which a tool adds to every story stands at the top. */
export function describeLeftovers(leftovers: readonly Leftover[]): string {
	const found = new Map<string, string[]>();
	for (const { after, before, marks } of leftovers) {
		for (const mark of marks) {
			found.set(mark, [...(found.get(mark) ?? []), `${after} (found by ${before})`]);
		}
	}
	const reasons = [...found].toSorted(([, a], [, b]) => b.length - a.length);
	const lines = reasons
		.slice(0, MOST_REASONS)
		.map(
			([mark, stories]) =>
				`  ${stories.length} times: ${mark}, first left by ${stories.slice(0, 3).join(", ")}`,
		);
	if (reasons.length > MOST_REASONS) {
		lines.push(`  and ${reasons.length - MOST_REASONS} other marks`);
	}
	return `Opened ${leftovers.length} new documents because a story left something behind:\n${lines.join("\n")}`;
}

const sizeKey = ({ width, height }: Size) => `${width}x${height}`;

export async function checkAll(
	openContext: OpenContext,
	origin: string,
	ids: readonly string[],
	concurrency: number,
	budgets: Budgets = BUDGETS,
): Promise<Pass> {
	const { stories, unknown } = await readStories(openContext, origin, ids, budgets);
	const results = new Map(unknown.map((result) => [result.id, result]));
	const visited: Visited[] = [];
	const leftovers: Leftover[] = [];
	let documents = 1;
	const drain = async (queue: Story[], visit: (frames: Frames, story: Story) => Promise<void>) => {
		const worker = async () => {
			const frames = new Frames(openContext, budgets.callMs);
			try {
				for (let story = queue.shift(); story !== undefined; story = queue.shift()) {
					await visit(frames, story);
				}
			} finally {
				documents += frames.documents;
				await frames.close();
			}
		};
		await Promise.all(Array.from({ length: Math.min(concurrency, queue.length) }, worker));
	};
	// Stories of one size follow each other, so a worker rarely keeps more than one document open.
	const bySize = stories.toSorted((a, b) => sizeKey(a.size).localeCompare(sizeKey(b.size)));
	await drain(bySize, async (frames, story) => {
		const opened = await openStory(frames, origin, story, true, budgets);
		let { result, trace } = opened;
		if (trace.leftovers.length > 0) {
			leftovers.push({ after: opened.previous ?? "", before: story.id, marks: trace.leftovers });
			// The page was not clean when this story started, so its result counts for nothing.
			({ result, trace } = await openStory(frames, origin, story, false, budgets));
		}
		results.set(story.id, result);
		if (result.outcome === "passed") {
			visited.push({ story, trace });
		}
	});
	const cold = coldStories(visited);
	const coldStart = performance.now();
	await drain([...cold.keys()], async (frames, story) => {
		const { result } = await openStory(frames, origin, story, false, budgets);
		results.set(story.id, result);
	});
	return {
		results: [...results.values()].toSorted((a, b) => a.id.localeCompare(b.id)),
		cold,
		coldSeconds: Math.round((performance.now() - coldStart) / 1000),
		documents,
		leftovers,
	};
}

/** Opens each story once more, one at a time, each in a new browser context. */
export async function checkAgain(
	openContext: OpenContext,
	origin: string,
	stories: readonly Pick<Story, "id" | "size">[],
	budgets: Budgets = BUDGETS,
): Promise<Result[]> {
	const results: Result[] = [];
	for (const story of stories) {
		const frames = new Frames(openContext, budgets.callMs);
		try {
			const { result } = await openStory(frames, origin, story, false, budgets);
			results.push(result);
		} finally {
			await frames.close();
		}
	}
	return results;
}

const attempt = ({ outcome, detail }: Result) => `${outcome}${detail === "" ? "" : ` — ${detail}`}`;

export const describeResult = (result: Failure) =>
	`  ${result.id} (${result.size.width} × ${result.size.height}): ${result.repeat}; first: ${attempt(result)}; again: ${result.again === undefined ? "not opened" : attempt(result.again)}${result.after === undefined ? "" : `; ran after: ${result.after.join(", ")}`}`;

/** Affected stories use the same rules as the full catalog. */
export async function checkStoryFailures(
	openContext: OpenContext,
	origin: string,
	ids: readonly string[],
	concurrency: number,
	report: (pass: Pass) => void = () => undefined,
): Promise<Failure[]> {
	const pass = await checkAll(openContext, origin, ids, concurrency);
	report(pass);
	const failed = pass.results.filter(({ outcome }) => outcome !== "passed");
	const known = failed.filter(({ outcome }) => outcome !== "unknown-size");
	return failures(pass.results, await checkAgain(openContext, origin, known));
}

async function main(args: readonly string[]): Promise<number> {
	const [staticDir] = args;
	if (staticDir === undefined) {
		throw new Error(
			"usage: node scripts/check-story-plays.ts <storybook-static> [--concurrency 6] [--only <id-substring>]",
		);
	}
	const option = (name: string) => {
		const index = args.indexOf(name);
		return index === -1 ? undefined : args[index + 1];
	};
	// More pages than the four cores of a hosted runner, because a page often waits for a timer or a file.
	const concurrency = Number(option("--concurrency") ?? "6");
	const only = option("--only") ?? "";
	const root = path.resolve(staticDir);
	const files = globSync("src/**/*.stories.{ts,tsx}", {
		cwd: path.resolve(import.meta.dirname, "../webapp"),
	}).map((file) => file.replaceAll("\\", "/"));
	const ids = storyIds(readJsonFileSync(path.join(root, "index.json")), files).filter((id) =>
		id.includes(only),
	);
	if (ids.length === 0) {
		throw new Error(`No story to open: the index, --only "${only}" selects none.`);
	}
	const { server, origin } = await serve(root);
	const browser = await chromium.launch();
	try {
		const started = Date.now();
		const coldReasons = new Set<string>();
		const failed = await checkStoryFailures(
			playwrightContexts(browser),
			origin,
			ids,
			concurrency,
			({ results, cold, coldSeconds, documents, leftovers }) => {
				console.log(
					`Expected ${ids.length} stories from the index, ran ${results.length}, in ${documents} documents.`,
				);
				if (results.length !== ids.length) {
					throw new Error("The check did not run every story of the index.");
				}
				const reasons = [...cold].map(([{ id }, reason]) => `  ${id}: ${reason}`);
				console.log(
					`Opened ${cold.size} of them again on a cold page, in ${coldSeconds} s:\n${reasons.join("\n")}`,
				);
				for (const reason of cold.values()) {
					coldReasons.add(reason);
				}
				if (leftovers.length > 0) {
					console.log(describeLeftovers(leftovers));
				}
			},
		);
		console.log(`${failed.length} failed, in ${Math.round((Date.now() - started) / 1000)} s.`);
		if (failed.length > 0) {
			console.error(
				`These stories fail in a plain Storybook frame:\n${failed.map(describeResult).join("\n")}`,
			);
			return 1;
		}
		// Only stories that passed can open a cold page, so this says nothing about a run with failures.
		if (only === "" && !coldReasons.has(SHARED_OVERLAY)) {
			console.error("No shared component opened an overlay, so the check no longer sees overlays.");
			return 1;
		}
		return 0;
	} finally {
		await browser.close();
		server.close();
	}
}

if (import.meta.main) {
	process.exitCode = await main(process.argv.slice(2));
}
