/**
 * Opens every story of a built Storybook in a plain frame, as the Storybook interface and Chromatic
 * do, and fails when a story's play or render throws there. The story tests run the same plays in
 * Vitest, which renders inside React's `act`; this check keeps the two from drifting apart (#5911).
 *
 *   node scripts/check-story-plays.ts <storybook-static> [--concurrency 4] [--shard <i>/<n>] [--only <id-substring>]
 *
 * Each story loads in a new document, with reduced motion as in the story tests, at its own viewport
 * (the `viewport` global, or the `defaultViewport` parameter), else at 1440 × 900, the width
 * Chromatic captures. A story that fails once fails the check: an intermittent failure is a defect
 * this check exists to catch. Each failure opens once more on its own, only to label it intermittent
 * or consistent in the report.
 *
 * Run it in the pinned browser image: `node scripts/ci-browser.ts node scripts/check-story-plays.ts …`.
 */
import { once } from "node:events";
import { createReadStream, existsSync, statSync } from "node:fs";
import { createServer, type Server } from "node:http";
import path from "node:path";

import { type Browser, type BrowserContext, chromium, type Page } from "playwright";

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

export interface Failure extends Result {
	/** Whether it failed again when it opened on its own. */
	repeat: "consistent" | "intermittent";
}

/** Every story that failed. The rerun only labels a failure intermittent or consistent. */
export function failures(firstPass: readonly Result[], rerun: readonly Result[]): Failure[] {
	const again = new Map(rerun.map((result) => [result.id, result.outcome]));
	return firstPass
		.filter((result) => result.outcome !== "passed")
		.map((result): Failure => ({
			...result,
			repeat: again.get(result.id) === "passed" ? "intermittent" : "consistent",
		}));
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

interface FrameState {
	outcome: Outcome | "";
	detail: string;
}

declare global {
	interface Window {
		__storyPlays?: FrameState;
	}
}

/** Listens on Storybook's channel in the frame. Runs in the page, so it closes over nothing. */
function listenToStorybook() {
	const state: FrameState = { outcome: "", detail: "" };
	window.__storyPlays = state;
	const fail = (outcome: Outcome) => (payload?: unknown) => {
		// `unhandledErrorsWhilePlaying` sends a list of errors, the other events send one.
		const error: unknown = Array.isArray(payload) ? Reflect.get(payload, 0) : payload;
		const message: unknown =
			typeof error === "object" && error !== null ? Reflect.get(error, "message") : undefined;
		state.detail ||= typeof message === "string" ? message.slice(0, 400) : "";
		state.outcome ||= outcome;
	};
	const hook = () => {
		const channel: unknown = Reflect.get(window, "__STORYBOOK_ADDONS_CHANNEL__");
		const on: unknown =
			typeof channel === "object" && channel !== null ? Reflect.get(channel, "on") : undefined;
		if (typeof on !== "function") {
			setTimeout(hook, 10);
			return;
		}
		const listen = (event: string, listener: (payload?: unknown) => void) => {
			Reflect.apply(on, channel, [event, listener]);
		};
		// Storybook announces a rendered story after its play function finished.
		listen("storyRendered", () => {
			state.outcome ||= "passed";
		});
		listen("playFunctionThrewException", fail("play-failed"));
		// A rejected promise or a thrown timer callback during the play. Storybook still announces the
		// story as rendered afterwards, so this event must decide the outcome first.
		listen("unhandledErrorsWhilePlaying", fail("play-failed"));
		listen("storyThrewException", fail("render-failed"));
		listen("storyErrored", fail("render-failed"));
		listen("storyMissing", fail("missing"));
	};
	hook();
}

/** Reads the viewport the rendered story asks for. Runs in the page. */
function requestedViewport(): ViewportRequest {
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

/**
 * A browser context per worker, with one page per viewport size. Every story loads a new document,
 * so no script state carries over; the context keeps only the HTTP cache, which saves loading the
 * preview's bundle again for each story. Storage is cleared after each story.
 */
class Frames {
	readonly #pages = new Map<string, Page>();
	readonly #context: BrowserContext;

	constructor(context: BrowserContext) {
		this.#context = context;
	}

	static async open(browser: Browser): Promise<Frames> {
		// Reduced motion, as the story tests run (the `storybook` project in `webapp/vite.config.ts`).
		const context = await browser.newContext({
			deviceScaleFactor: 1,
			locale: "en-US",
			reducedMotion: "reduce",
		});
		await context.addInitScript(listenToStorybook);
		return new Frames(context);
	}

	async page(size: Size): Promise<Page> {
		const key = `${size.width}x${size.height}`;
		const existing = this.#pages.get(key);
		if (existing !== undefined) {
			return existing;
		}
		const page = await this.#context.newPage();
		await page.setViewportSize(size);
		this.#pages.set(key, page);
		return page;
	}

	async close(): Promise<void> {
		await this.#context.close();
	}
}

async function openStory(
	frames: Frames,
	origin: string,
	id: string,
	size: Size,
): Promise<Result & { request: ViewportRequest }> {
	const page = await frames.page(size);
	await page.goto(`${origin}/iframe.html?id=${encodeURIComponent(id)}&viewMode=story`, {
		waitUntil: "load",
	});
	const finished = await page
		.waitForFunction(() => window.__storyPlays?.outcome, undefined, {
			timeout: 30_000,
			polling: 50,
		})
		.then(
			() => true,
			() => false,
		);
	const state = await page.evaluate(() => window.__storyPlays);
	const request = await page.evaluate(requestedViewport);
	await page.evaluate(() => {
		localStorage.clear();
		sessionStorage.clear();
	});
	const outcome =
		finished && state !== undefined && state.outcome !== "" ? state.outcome : "timeout";
	return { id, size, outcome, detail: state?.detail ?? "", request };
}

/** Opens a story, and again at its own viewport when it names one. */
async function check(frames: Frames, origin: string, id: string): Promise<Result> {
	const first = await openStory(frames, origin, id, DEFAULT_SIZE);
	let size: Size | undefined;
	try {
		size = viewportSize(first.request);
	} catch (error) {
		// The story tests render such a story at another width than it claims, so it fails here.
		const detail = error instanceof Error ? error.message : String(error);
		return { id, size: first.size, outcome: "unknown-viewport", detail };
	}
	if (
		size === undefined ||
		(size.width === DEFAULT_SIZE.width && size.height === DEFAULT_SIZE.height)
	) {
		return { id, size: first.size, outcome: first.outcome, detail: first.detail };
	}
	const own = await openStory(frames, origin, id, size);
	return { id, size, outcome: own.outcome, detail: own.detail };
}

async function checkAll(
	browser: Browser,
	origin: string,
	ids: readonly string[],
	concurrency: number,
): Promise<Result[]> {
	const results: Result[] = [];
	const queue = [...ids];
	const worker = async () => {
		const frames = await Frames.open(browser);
		try {
			for (let id = queue.shift(); id !== undefined; id = queue.shift()) {
				results.push(await check(frames, origin, id));
			}
		} finally {
			await frames.close();
		}
	};
	await Promise.all(Array.from({ length: Math.min(concurrency, ids.length) }, worker));
	return results.toSorted((a, b) => a.id.localeCompare(b.id));
}

const describeResult = (result: Failure) =>
	`  ${result.id} (${result.size.width} × ${result.size.height}): ${result.outcome}, ${result.repeat}${result.detail === "" ? "" : ` — ${result.detail.split("\n")[0] ?? ""}`}`;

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
		const firstPass = await checkAll(browser, origin, ids, concurrency);
		const failedFirst = firstPass.filter((r) => r.outcome !== "passed").map((r) => r.id);
		const rerun = await checkAll(browser, origin, failedFirst, 1);
		const failed = failures(firstPass, rerun);
		console.log(
			`Opened ${ids.length} stories in ${Math.round((Date.now() - started) / 1000)} s: ${failedFirst.length} failed.`,
		);
		if (failed.length > 0) {
			console.error(
				`These stories fail in a plain Storybook frame:\n${failed.map(describeResult).join("\n")}`,
			);
		}
		return failed.length > 0 ? 1 : 0;
	} finally {
		await browser.close();
		server.close();
	}
}

if (import.meta.main) {
	process.exitCode = await main(process.argv.slice(2));
}
