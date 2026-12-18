/**
 * Opens every story of a built Storybook in a plain frame, as the Storybook interface and Chromatic
 * do, and fails when a story's play or render throws there. The story tests run the same plays in
 * Vitest, which renders inside React's `act`; this check keeps the two from drifting apart (#5911).
 *
 *   node scripts/check-story-plays.ts <storybook-static> [--concurrency 4] [--shard <i>/<n>] [--only <id-substring>]
 *
 * Each story loads in a new document, with reduced motion as in the story tests, at its own viewport
 * (the `viewport` global, or the `defaultViewport` parameter), else at 1440 × 900, the width
 * Chromatic captures. Each story that fails opens once more after the others, alone, in a new
 * browser context. A play or render that throws fails the check even if it then passes: an
 * intermittent play is a defect this check exists to catch. A load failure fails the check only when
 * it fails again: a timeout, a module the page could not fetch, or a frame Storybook reports missing
 * with no other error in the console. These can come from a loaded host. The report shows both
 * attempts.
 *
 * Run it in the pinned browser image: `node scripts/ci-browser.ts node scripts/check-story-plays.ts …`.
 */
import { once } from "node:events";
import { createReadStream, existsSync, statSync } from "node:fs";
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

import { asRecord, asString, isRecord, readJsonFileSync } from "./lib/json.ts";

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
	| "unknown-viewport";

export interface Result {
	id: string;
	size: Size;
	outcome: Outcome;
	detail: string;
	/** Whether the story failed to load, which a second attempt may clear. */
	loadFailure: boolean;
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
 * Whether a story failed to load, from the whole message and not from the shortened report. Storybook
 * also reports a story missing when its module throws while it loads, so a missing frame counts only
 * when the console showed no other error.
 */
export const isLoadFailure = (outcome: Outcome, message: string) =>
	outcome === "timeout" ||
	((outcome === "missing" || outcome === "render-failed") && MODULE_FETCH.test(message)) ||
	(outcome === "missing" && message === "");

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
	/** Whether the failure fails the check. */
	blocking: boolean;
}

/**
 * Every story that failed. A load failure that passes when it opens again does not fail the check;
 * every other failure does.
 */
export function failures(firstPass: readonly Result[], rerun: readonly Result[]): Failure[] {
	const again = new Map(rerun.map((result) => [result.id, result]));
	return firstPass
		.filter((result) => result.outcome !== "passed")
		.map((result): Failure => {
			const second = again.get(result.id);
			const passedAgain = second?.outcome === "passed";
			return {
				...result,
				repeat: passedAgain ? "intermittent" : "consistent",
				again: second,
				blocking: !(passedAgain && result.loadFailure),
			};
		});
}

/** The stories of shard `i/n` (1-based), so that n jobs check the catalog between them. */
export function shardOf(ids: readonly string[], shard: string): string[] {
	const match = /^(?<index>\d+)\/(?<count>\d+)$/u.exec(shard)?.groups;
	const index = Number(match?.index);
	const count = Number(match?.count);
	if (!Number.isInteger(index) || !Number.isInteger(count) || index < 1 || index > count) {
		throw new Error(`--shard takes <i>/<n> with 1 ≤ i ≤ n, not "${shard}"`);
	}
	return ids.filter((_, position) => position % count === index - 1);
}

/** The story IDs of a built Storybook's `index.json`. */
export function storyIds(index: unknown): string[] {
	const entries = asRecord(asRecord(index, "index.json").entries, "index.json entries");
	return Object.entries(entries)
		.filter(([, entry]) => asRecord(entry, "index entry").type === "story")
		.map(([id, entry]) => asString(asRecord(entry, "index entry").id, `index entry ${id} id`));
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

type FailureOutcome = Exclude<Outcome, "passed" | "timeout" | "unknown-viewport">;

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

const BUDGETS: Budgets = { timeoutMs: 30_000, pollMs: 50, callMs: 5000 };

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
 * that does not settle in time ends the wait, and one that settles after the deadline counts for
 * nothing, because Playwright's `evaluate` has no timeout of its own. `responsive` is `false` only
 * when a read was still pending at the end: do not send the frame more requests. A read that
 * settled, even if this loop resumes after the deadline, shows that the frame still answers.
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
		if (Date.now() > deadline) {
			return { outcome: "timeout", detail: "", events, responsive: true };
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
		__storyPlays?: { events: LifecycleEvent[] };
	}
}

/**
 * Records the events of Storybook's channel in the frame. Runs in the page, so it closes over
 * nothing. The channel appears while the preview loads, and Storybook may announce events before
 * this script finds it. `channel.last(event)` keeps the arguments of the latest such event, so the
 * script subscribes and, in the same turn of the event loop, reads what it missed.
 */
export function listenToStorybook(names: readonly string[]) {
	const events: LifecycleEvent[] = [];
	window.__storyPlays = { events };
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
		events.push({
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

/** What the check asks of one page. `pageOf` adapts a Playwright page; the tests stand in for it. */
export interface FramePage {
	/** Loads the story's document. */
	open: (url: string) => Promise<void>;
	events: () => Promise<readonly LifecycleEvent[]>;
	viewport: () => Promise<ViewportRequest>;
	clearStorage: () => Promise<void>;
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
		viewport: async () => page.evaluate(requestedViewport),
		clearStorage: async () => {
			await page.evaluate(() => {
				localStorage.clear();
				sessionStorage.clear();
			});
		},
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

/**
 * Opens a browser context per worker. Every story loads a new document, so no script state carries
 * over; the context keeps only the HTTP cache, which saves loading the preview's bundle again for
 * each story. Storage is cleared after each story.
 */
export function playwrightContexts(browser: Browser): OpenContext {
	return async () => {
		// Reduced motion, as the story tests run (the `storybook` project in `webapp/vite.config.ts`).
		const context: BrowserContext = await browser.newContext({
			deviceScaleFactor: 1,
			locale: "en-US",
			reducedMotion: "reduce",
		});
		await context.addInitScript(listenToStorybook, WATCHED_EVENTS);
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
 * A worker's frames: one context with its pages, opened when a story first needs one. A context
 * whose frame stopped answering is retired, because a new page in it would share its storage.
 */
class Frames {
	readonly #open: OpenContext;
	readonly #closeMs: number;
	#context: FrameContext | undefined;

	constructor(open: OpenContext, closeMs: number) {
		this.#open = open;
		this.#closeMs = closeMs;
	}

	async page(size: Size): Promise<FramePage> {
		this.#context ??= await this.#open();
		return this.#context.page(size);
	}

	/** Closes the context, without waiting longer than the budget for a context that hangs. */
	async close(): Promise<void> {
		const context = this.#context;
		this.#context = undefined;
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
	request: ViewportRequest;
	/** `false` when the frame stopped answering: close its context before using another page. */
	responsive: boolean;
}

/**
 * Waits for the story to decide, then reads the viewport it asks for and clears the frame's
 * storage. No call waits longer than its budget: Playwright's `evaluate` has no timeout of its own.
 */
export async function settleStory(
	page: FramePage,
	id: string,
	{ timeoutMs, pollMs, callMs }: Budgets,
): Promise<Settled> {
	const waited = await awaitOutcome(async () => page.events(), id, timeoutMs, pollMs);
	const none: ViewportRequest = { key: undefined, options: undefined };
	if (!waited.responsive) {
		return { ...waited, request: none };
	}
	const request = await within(page.viewport(), callMs);
	const cleared = request === TIMED_OUT ? TIMED_OUT : await within(page.clearStorage(), callMs);
	if (request === TIMED_OUT || cleared === TIMED_OUT) {
		// A story that decided and then hung its frame is not a pass the next story can build on.
		const stalled = waited.outcome === "passed";
		return {
			...waited,
			outcome: stalled ? "timeout" : waited.outcome,
			detail: stalled ? "the frame did not answer" : waited.detail,
			request: none,
			responsive: false,
		};
	}
	return { ...waited, request };
}

/**
 * Loads the story's document and settles the story. A document that does not load fails only this
 * story. A failure that its frame already recorded outranks the load error, so that a slow document
 * cannot hide a play that threw. The page may hold a half-loaded document or a crash, so the caller
 * retires its context.
 */
async function loadStory(
	page: FramePage,
	url: string,
	id: string,
	budgets: Budgets,
): Promise<Settled> {
	try {
		await page.open(url);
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
			request: { key: undefined, options: undefined },
			responsive: false,
		};
	}
	return settleStory(page, id, budgets);
}

async function openStory(
	frames: Frames,
	origin: string,
	id: string,
	size: Size,
	budgets: Budgets,
): Promise<{ result: Result; request: ViewportRequest }> {
	const page = await frames.page(size);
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
		const url = `${origin}/iframe.html?id=${encodeURIComponent(id)}&viewMode=story`;
		const settled = await loadStory(page, url, id, budgets);
		const { outcome, events, request, responsive } = settled;
		const reason = outcome === "missing" ? missingReason(consoleErrors) : "";
		const detail = reason === "" ? settled.detail : `${settled.detail}: ${reason}`;
		if (!responsive) {
			await frames.close();
		}
		return {
			result: {
				id,
				size,
				outcome,
				detail:
					outcome === "passed" ? "" : describeFailure(detail, lastPhase(events, id), failedRequest),
				loadFailure: isLoadFailure(outcome, failureOf(events)?.event.message ?? reason),
			},
			request,
		};
	} finally {
		stopWatching();
		stopListening();
	}
}

/** Opens a story, and again at its own viewport when it names one. */
async function check(
	frames: Frames,
	origin: string,
	id: string,
	budgets: Budgets,
): Promise<Result> {
	const { result, request } = await openStory(frames, origin, id, DEFAULT_SIZE, budgets);
	let size: Size | undefined;
	try {
		size = viewportSize(request);
	} catch (error) {
		// The story tests render such a story at another width than it claims, so it fails here.
		const detail = error instanceof Error ? error.message : String(error);
		return { id, size: DEFAULT_SIZE, outcome: "unknown-viewport", detail, loadFailure: false };
	}
	if (
		size === undefined ||
		(size.width === DEFAULT_SIZE.width && size.height === DEFAULT_SIZE.height)
	) {
		return result;
	}
	const own = await openStory(frames, origin, id, size, budgets);
	return own.result;
}

export async function checkAll(
	openContext: OpenContext,
	origin: string,
	ids: readonly string[],
	concurrency: number,
	budgets: Budgets = BUDGETS,
): Promise<Result[]> {
	const results: Result[] = [];
	const queue = [...ids];
	const worker = async () => {
		const frames = new Frames(openContext, budgets.callMs);
		try {
			for (let id = queue.shift(); id !== undefined; id = queue.shift()) {
				results.push(await check(frames, origin, id, budgets));
			}
		} finally {
			await frames.close();
		}
	};
	await Promise.all(Array.from({ length: Math.min(concurrency, ids.length) }, worker));
	return results.toSorted((a, b) => a.id.localeCompare(b.id));
}

/** Opens each story once more, one at a time, each in a new browser context. */
export async function checkAgain(
	openContext: OpenContext,
	origin: string,
	ids: readonly string[],
	budgets: Budgets = BUDGETS,
): Promise<Result[]> {
	const results: Result[] = [];
	for (const id of ids) {
		results.push(...(await checkAll(openContext, origin, [id], 1, budgets)));
	}
	return results;
}

const attempt = ({ outcome, detail }: Result) => `${outcome}${detail === "" ? "" : ` — ${detail}`}`;

export const describeResult = (result: Failure) =>
	`  ${result.id} (${result.size.width} × ${result.size.height}): ${result.repeat}; first: ${attempt(result)}; again: ${result.again === undefined ? "not opened" : attempt(result.again)}`;

/** Affected stories use the same viewport and retry rules as the full catalog. */
export async function checkStoryFailures(
	openContext: OpenContext,
	origin: string,
	ids: readonly string[],
	concurrency: number,
): Promise<Failure[]> {
	const first = await checkAll(openContext, origin, ids, concurrency);
	const failed = first.filter((result) => result.outcome !== "passed").map(({ id }) => id);
	return failures(first, await checkAgain(openContext, origin, failed));
}

async function main(args: readonly string[]): Promise<number> {
	const [staticDir] = args;
	if (staticDir === undefined) {
		throw new Error(
			"usage: node scripts/check-story-plays.ts <storybook-static> [--concurrency 4] [--shard <i>/<n>] [--only <id-substring>]",
		);
	}
	const option = (name: string) => {
		const index = args.indexOf(name);
		return index === -1 ? undefined : args[index + 1];
	};
	// One page per vCPU of a hosted runner: more pages starve the plays that wait on timers.
	const concurrency = Number(option("--concurrency") ?? "4");
	const only = option("--only") ?? "";
	const root = path.resolve(staticDir);
	const ids = shardOf(
		storyIds(readJsonFileSync(path.join(root, "index.json"))).filter((id) => id.includes(only)),
		option("--shard") ?? "1/1",
	);
	if (ids.length === 0) {
		throw new Error(`No story to open: the index, --only "${only}" and the shard select none.`);
	}
	const { server, origin } = await serve(root);
	const browser = await chromium.launch();
	try {
		const started = Date.now();
		const failed = await checkStoryFailures(playwrightContexts(browser), origin, ids, concurrency);
		const blocking = failed.filter((failure) => failure.blocking);
		const cleared = failed.filter((failure) => !failure.blocking);
		console.log(
			`Opened ${ids.length} stories in ${Math.round((Date.now() - started) / 1000)} s: ${failed.length} failed the first attempt, ${blocking.length} fail the check.`,
		);
		if (cleared.length > 0) {
			console.log(
				`These stories failed to load once and passed when opened again:\n${cleared.map(describeResult).join("\n")}`,
			);
		}
		if (blocking.length > 0) {
			console.error(
				`These stories fail in a plain Storybook frame:\n${blocking.map(describeResult).join("\n")}`,
			);
		}
		return blocking.length > 0 ? 1 : 0;
	} finally {
		await browser.close();
		server.close();
	}
}

if (import.meta.main) {
	process.exitCode = await main(process.argv.slice(2));
}
