import { createHash } from "node:crypto";
import { once } from "node:events";
import { copyFileSync, createReadStream, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { realpath, stat } from "node:fs/promises";
import { createServer, type Server } from "node:http";
import { createRequire } from "node:module";
import path from "node:path";
import { pipeline } from "node:stream/promises";
import { setTimeout as delay } from "node:timers/promises";

import type { Browser, BrowserContext, BrowserContextOptions, Page } from "playwright";

import { asArray, asRecord, asString, asStringArray, readJsonFileSync } from "./lib/json.ts";
import {
	awaitOutcome,
	checkStoryFailures,
	DEFAULT_SIZE,
	describeFailure,
	describeResult,
	lastPhase,
	listenToStorybook,
	playwrightContexts,
	requestedViewport,
	viewportSize,
	WATCHED_EVENTS,
	type LifecycleEvent,
	type OpenContext,
} from "./story-frames.ts";

const STORY_LIMIT = 150;
const FIXED_TIME = new Date("2026-12-02T10:00:00Z");
const VIEWPORTS = {
	desktop: DEFAULT_SIZE,
	mobile: { width: 320, height: 568 },
};
const VARIANTS = ["desktop-light", "desktop-dark", "mobile-light", "mobile-dark"] as const;
type Variant = (typeof VARIANTS)[number];
type Build = "base" | "head";
type Presence = "paired" | "added" | "removed";

interface Story {
	id: string;
	title: string;
	name: string;
}

interface SelectedStory extends Story {
	presence: Presence;
	/** The ID in the base build. It differs from `id` when the title changed. */
	baseId: string;
}

interface Selection {
	stories: SelectedStory[];
	cap: { limit: number; omitted: number; globalInputs: readonly string[] };
}

const usage = `Usage (run check, shoot and stable with node scripts/ci-browser.ts node):
  node scripts/visual-review.ts check <head-build> <NUL-delimited changed paths file> [--concurrency N]
  node scripts/visual-review.ts select <base-build> <head-build> <run-dir> < <NUL-delimited changed paths>
  node scripts/visual-review.ts shoot  <base-build> <head-build> <run-dir> [--concurrency N]
  node scripts/visual-review.ts stable <base-build> <head-build> <run-dir> [--concurrency N]
  node scripts/visual-review.ts report <head-build> <run-dir> <base-sha> <head-sha>`;

function storyIdentity(entry: Record<string, unknown>, id: string): Story {
	return {
		id,
		title: asString(entry.title, `Story ${id} title`),
		name: asString(entry.name, `Story ${id} name`),
	};
}

interface CatalogEntry {
	story: Story;
	files: string[];
	/** The story file and its named export. A new title changes the story ID, but not this. */
	source?: string;
}
type Catalog = ReadonlyMap<string, CatalogEntry>;

function webappPath(file: string): string {
	return path.posix.normalize(`webapp/${file}`);
}

function catalog(index: unknown): Catalog {
	const entries = asRecord(asRecord(index, "index.json").entries, "index.json entries");
	return new Map(
		Object.entries(entries).flatMap(([id, value]) => {
			const entry = asRecord(value, `Index entry ${id}`);
			if (entry.type !== "story") {
				return [];
			}
			const file = webappPath(asString(entry.importPath, `Story ${id} importPath`));
			const files = [file];
			const source =
				entry.exportName === undefined
					? undefined
					: `${file}#${asString(entry.exportName, `Story ${id} exportName`)}`;
			if (entry.componentPath !== undefined) {
				files.push(webappPath(asString(entry.componentPath, `Story ${id} componentPath`)));
			}
			return [[id, { story: storyIdentity(entry, id), files, source }]] as const;
		}),
	);
}

/** The story ID of each source. A source that several entries share identifies none of them. */
function idsBySource(stories: Catalog) {
	const ids = new Map<string, string | undefined>();
	for (const [id, { source }] of stories) {
		if (source !== undefined) {
			ids.set(source, ids.has(source) ? undefined : id);
		}
	}
	return ids;
}

/**
 * The base ID of each head story that the base build has too. The source decides first, because a new
 * title can give a story the old ID of another one. The ID then pairs a story whose file moved.
 */
function pairStories(before: Catalog, after: Catalog) {
	const pairs = new Map<string, string>();
	const baseIds = idsBySource(before);
	for (const [source, id] of idsBySource(after)) {
		const baseId = baseIds.get(source);
		if (id !== undefined && baseId !== undefined) {
			pairs.set(id, baseId);
		}
	}
	const paired = new Set(pairs.values());
	for (const id of after.keys()) {
		if (!pairs.has(id) && before.has(id) && !paired.has(id)) {
			pairs.set(id, id);
		}
	}
	return pairs;
}

function moduleGraph(stats: unknown) {
	const importers = new Map<string, string[]>();
	const imports = new Map<string, string[]>();
	const modules = asArray(asRecord(stats, "preview-stats.json").modules, "Preview modules");
	for (const value of modules) {
		const module = asRecord(value, "Preview module");
		const id = asString(module.id, "Preview module ID");
		const file = webappPath(id.split("?")[0] ?? id);
		const reasons = asArray(module.reasons, `Importers of ${id}`);
		const parents = importers.get(file) ?? [];
		for (const reason of reasons) {
			const name = asString(asRecord(reason, `Importer of ${id}`).moduleName, "Importer name");
			const parent = webappPath(name.split("?")[0] ?? name);
			parents.push(parent);
			const children = imports.get(parent) ?? [];
			children.push(file);
			imports.set(parent, children);
		}
		importers.set(file, parents);
	}
	return { importers, imports };
}

/** The number of edges from the nearest start file to each file that `edges` reaches. */
function distances(edges: ReadonlyMap<string, readonly string[]>, files: readonly string[]) {
	const distance = new Map(files.map((file) => [file, 0]));
	const queue = [...distance];
	for (const [file, steps] of queue) {
		for (const next of edges.get(file) ?? []) {
			if (distance.has(next)) {
				continue;
			}
			distance.set(next, steps + 1);
			queue.push([next, steps + 1]);
		}
	}
	return distance;
}

const PREVIEW_CONFIG = "webapp/.storybook/";

/**
 * Changed files that every story renders with. The preview and each module it imports run for every
 * story. The stats omit CSS `@import`, so a stylesheet that no module imports reaches the stories
 * only through `styles.css`. The build configuration and the dependencies are not modules.
 */
function globalInputs(graphs: readonly ReturnType<typeof moduleGraph>[], files: readonly string[]) {
	const preview = new Set<string>();
	const imported = new Set<string>();
	for (const { importers, imports } of graphs) {
		const roots = [...imports.keys()].filter((file) => file.startsWith(PREVIEW_CONFIG));
		for (const file of distances(imports, roots).keys()) {
			preview.add(file);
		}
		for (const file of importers.keys()) {
			imported.add(file);
		}
	}
	return [...new Set(files)]
		.filter(
			(file) =>
				file === "pnpm-lock.yaml" ||
				file === "webapp/package.json" ||
				/^webapp\/(?:vite\.[^/]+|tsconfig[^/]*\.json)$/u.test(file) ||
				file.startsWith(PREVIEW_CONFIG) ||
				preview.has(file) ||
				(file.startsWith("webapp/src/") && file.endsWith(".css") && !imported.has(file)),
		)
		.toSorted();
}

export function selectStories(
	base: { index: unknown; stats: unknown },
	head: { index: unknown; stats: unknown },
	files: readonly string[],
): Selection {
	const baseGraph = moduleGraph(base.stats);
	const headGraph = moduleGraph(head.stats);
	const global = globalInputs([baseGraph, headGraph], files);
	const before = catalog(base.index);
	const after = catalog(head.index);
	const beforeDistance = distances(baseGraph.importers, files);
	const afterDistance = distances(headGraph.importers, files);
	const pairs = pairStories(before, after);
	const paired = new Set(pairs.values());
	const candidates = [
		...[...after].map(([id, { story, files: current }]) => {
			const baseId = pairs.get(id);
			const presence: Presence = baseId === undefined ? "added" : "paired";
			const old = baseId === undefined ? undefined : before.get(baseId)?.files;
			return { story: { ...story, presence, baseId: baseId ?? id }, old, current };
		}),
		...[...before]
			.filter(([id]) => !paired.has(id))
			.map(([id, { story, files: old }]) => {
				const presence: Presence = "removed";
				// Another head story can now have this ID, and each report row needs its own.
				const rowId = after.has(id) ? `removed:${id}` : id;
				return { story: { ...story, id: rowId, presence, baseId: id }, old, current: undefined };
			}),
	];
	const ranked = candidates.flatMap(({ story, old, current }) => {
		const distance = Math.min(
			...(old ?? []).map((file) => beforeDistance.get(file) ?? Infinity),
			...(current ?? []).map((file) => afterDistance.get(file) ?? Infinity),
			story.presence === "paired" ? Infinity : 0,
		);
		return distance < Infinity || global.length > 0 ? [{ story, distance }] : [];
	});
	const ordered = ranked.toSorted(
		(a, b) => a.distance - b.distance || a.story.id.localeCompare(b.story.id, "en"),
	);
	return {
		stories: ordered.slice(0, STORY_LIMIT).map(({ story }) => story),
		cap: {
			limit: STORY_LIMIT,
			omitted: Math.max(0, ranked.length - STORY_LIMIT),
			globalInputs: global,
		},
	};
}

interface Png {
	width: number;
	height: number;
	data: Buffer;
}

export function pngCodec() {
	const require = createRequire(new URL("../webapp/package.json", import.meta.url));
	// pnpm exposes pngjs to its consumer in the browser test stack.
	const browserRequire = createRequire(require.resolve("@vitest/browser/package.json"));
	const module: unknown = browserRequire("pngjs");
	const { PNG } = asRecord(module, "pngjs");
	const sync: unknown = typeof PNG === "function" ? Reflect.get(PNG, "sync") : undefined;
	const { read, write } = asRecord(sync, "pngjs PNG.sync");
	if (typeof read !== "function" || typeof write !== "function") {
		throw new TypeError("pngjs must expose synchronous read and write functions");
	}
	return {
		read(bytes: Buffer): Png {
			const image: unknown = Reflect.apply(read, sync, [bytes]);
			const { width, height, data } = asRecord(image, "Decoded PNG");
			if (typeof width !== "number" || typeof height !== "number" || !Buffer.isBuffer(data)) {
				throw new TypeError("A decoded PNG must have dimensions and a pixel buffer");
			}
			return { width, height, data };
		},
		write(image: Png): Buffer {
			const bytes: unknown = Reflect.apply(write, sync, [image]);
			if (!Buffer.isBuffer(bytes)) {
				throw new TypeError("An encoded PNG must be a buffer");
			}
			return bytes;
		},
	};
}

function channelDifference(a: Buffer, b: Buffer, offset: number, channel: number): number {
	const alphaA = (a[offset + 3] ?? 0) / 255;
	const alphaB = (b[offset + 3] ?? 0) / 255;
	return ((a[offset + channel] ?? 0) - 255) * alphaA - ((b[offset + channel] ?? 0) - 255) * alphaB;
}

export function comparePixels(base: Png, head: Png, highlight = false) {
	const { width, height } = base;
	if (width !== head.width || height !== head.height) {
		throw new Error(
			`Shot dimensions differ (${width} × ${height} and ${head.width} × ${head.height})`,
		);
	}
	const pixels = width * height;
	const output = highlight ? Buffer.alloc(pixels * 4) : undefined;
	const { data: a } = base;
	const { data: b } = head;
	let changedPixels = 0;
	for (let offset = 0; offset < a.length; offset += 4) {
		const r = channelDifference(a, b, offset, 0);
		const g = channelDifference(a, b, offset, 1);
		const blue = channelDifference(a, b, offset, 2);
		// Use the YIQ distance from Kotsarenko and Ramos (2010), scaled to black versus white.
		const y = 0.299 * r + 0.587 * g + 0.114 * blue;
		const i = 0.596 * r - 0.274 * g - 0.322 * blue;
		const q = 0.211 * r - 0.523 * g + 0.312 * blue;
		const distance = 0.5053 * y ** 2 + 0.299 * i ** 2 + 0.1957 * q ** 2;
		const differs = distance > 0.5053 * (255 * 0.1) ** 2;
		if (differs) {
			changedPixels += 1;
		}
		if (output !== undefined) {
			const gray = Math.round(
				191 + ((a[offset] ?? 255) + (a[offset + 1] ?? 255) + (a[offset + 2] ?? 255)) / 12,
			);
			output[offset] = differs ? 220 : gray;
			output[offset + 1] = differs ? 30 : gray;
			output[offset + 2] = differs ? 68 : gray;
			output[offset + 3] = 255;
		}
	}
	return {
		changedPixels,
		differs: changedPixels > Math.max(pixels * 0.0001, 50),
		diff: output === undefined ? undefined : { width, height, data: output },
	};
}

interface PairComparison {
	differs: boolean;
	changedPixels: number;
}

type PairVerdict = "changed" | "unstable" | "unchanged";

export function comparePair(
	first: PairComparison,
	repeat: () => { pairDiffers: boolean; baseDiffers: boolean; headDiffers: boolean },
): PairVerdict {
	if (!first.differs) {
		return "unchanged";
	}
	const second = repeat();
	return second.pairDiffers && !second.baseDiffers && !second.headDiffers ? "changed" : "unstable";
}

const FILE_TYPES: Readonly<Record<string, string>> = {
	".css": "text/css",
	".html": "text/html",
	".ico": "image/x-icon",
	".js": "text/javascript",
	".json": "application/json",
	".mjs": "text/javascript",
	".png": "image/png",
	".svg": "image/svg+xml",
	".wasm": "application/wasm",
	".woff": "font/woff",
	".woff2": "font/woff2",
};

export async function serve(directory: string): Promise<Server> {
	const root = await realpath(directory);
	const server = createServer((request, response) => {
		async function send() {
			try {
				const url = new URL(request.url ?? "/", "http://127.0.0.1");
				const file = await realpath(path.join(root, decodeURIComponent(url.pathname)));
				const info = file.startsWith(root + path.sep) ? await stat(file) : undefined;
				if (info?.isFile() !== true) {
					response.writeHead(404).end();
					return;
				}
				response.writeHead(200, {
					"content-type": FILE_TYPES[path.extname(file)] ?? "application/octet-stream",
					"service-worker-allowed": "/",
				});
				await pipeline(createReadStream(file), response);
			} catch {
				if (!response.headersSent && !response.destroyed) {
					response.writeHead(404).end();
				}
			}
		}
		void send();
	});
	server.listen(0, "127.0.0.1");
	await once(server, "listening");
	return server;
}

export function origin(server: Server): string {
	const address = server.address();
	if (address === null || typeof address === "string") {
		throw new Error("Storybook server has no port");
	}
	return `http://127.0.0.1:${address.port}`;
}

/** A render alone does not mean success. A play or an afterEach hook can still throw. */
async function renderFailure(id: string, read: () => Promise<readonly LifecycleEvent[]>) {
	const { outcome, detail, events } = await awaitOutcome(read, id, 30_000);
	return outcome === "passed"
		? undefined
		: describeFailure(detail || outcome, lastPhase(events, id), undefined);
}

async function openFrame(page: Page, url: string): Promise<void> {
	for (let attempt = 1; ; attempt += 1) {
		try {
			const response = await page.goto(url, { waitUntil: "load", timeout: 30_000 });
			if (response?.ok() !== true) {
				throw new Error(`Storybook frame returned HTTP ${response?.status() ?? "unknown"}`);
			}
			return;
		} catch (error) {
			if (attempt >= 5 || !String(error).includes("net::ERR_NETWORK_CHANGED")) {
				throw error;
			}
			await delay(attempt * 1000);
		}
	}
}

interface Target {
	id: string;
	variant: Variant;
}

interface Picture extends Target {
	build: Build;
}

interface Shot extends Picture {
	/** The ID that this build knows the story by. */
	storyId: string;
}

function assetStem({ id, variant }: Target): string {
	const hash = createHash("sha256").update(id).digest("hex");
	return `${hash}-${variant}`;
}

function shotPath(directory: string, picture: Picture): string {
	return path.join(directory, `${assetStem(picture)}-${picture.build}.png`);
}

class ThemeError extends Error {
	override name = "ThemeError";
}

/**
 * Fixes the date that a page reads, and leaves its other clocks alone. Do not use `context.clock` for
 * this: it also replaces `performance.now` and `requestAnimationFrame`, and each new document counts
 * them from the time of the context's clock call, not from its own navigation. An animation that takes
 * its `startTime` from a frame, as UI SDK's drawer does, then starts that much later than
 * `document.timeline`. Runs in the page, so it closes over nothing.
 */
function fixDate(time: number) {
	const RealDate = Date;
	globalThis.Date = new Proxy(RealDate, {
		construct: (target, args, newTarget) => {
			const given = args.length === 0 ? [time] : args;
			const date: unknown = Reflect.construct(target, given, newTarget);
			if (!(date instanceof RealDate)) {
				throw new TypeError("Date did not construct a date");
			}
			return date;
		},
		apply: () => new RealDate(time).toString(),
		get: (target, key, receiver): unknown =>
			key === "now" ? () => time : Reflect.get(target, key, receiver),
	});
}

/** The browser context that one picture is taken in. */
export async function openCaptureContext<Context extends Pick<BrowserContext, "addInitScript">>(
	browser: { newContext: (options: BrowserContextOptions) => Promise<Context> },
	dark: boolean,
) {
	const context = await browser.newContext({
		viewport: DEFAULT_SIZE,
		deviceScaleFactor: 1,
		colorScheme: dark ? "dark" : "light",
		timezoneId: "UTC",
		locale: "en-US",
		reducedMotion: "reduce",
	});
	await context.addInitScript(fixDate, FIXED_TIME.getTime());
	await context.addInitScript(listenToStorybook, WATCHED_EVENTS);
	return context;
}

async function capture(
	browser: Browser,
	url: string,
	shot: Shot,
	file: string,
	checkedDark: Set<Build>,
): Promise<string | undefined> {
	const dark = shot.variant.endsWith("-dark");
	const context = await openCaptureContext(browser, dark);
	try {
		const page = await context.newPage();
		const query = new URLSearchParams({
			id: shot.storyId,
			viewMode: "story",
			globals: dark ? "theme:dark" : "theme:light",
		});
		const play = async () => {
			await openFrame(page, `${url}/iframe.html?${query}`);
			return renderFailure(
				shot.storyId,
				async () => (await page.evaluate(() => window.__storyPlays?.events)) ?? [],
			);
		};
		let failure = await play();
		// As in the plain frame check, the first load tells us which viewport the play expects.
		const size = viewportSize(await page.evaluate(requestedViewport));
		if (
			size !== undefined &&
			(size.width !== DEFAULT_SIZE.width || size.height !== DEFAULT_SIZE.height)
		) {
			await page.evaluate(() => {
				localStorage.clear();
				sessionStorage.clear();
			});
			await page.setViewportSize(size);
			failure = await play();
		}
		if (failure !== undefined) {
			return failure;
		}
		// The requested picture size applies only after the play finishes.
		await page.setViewportSize(
			shot.variant.startsWith("desktop-") ? VIEWPORTS.desktop : VIEWPORTS.mobile,
		);
		const renderedDark = await page.evaluate(async () => {
			await document.fonts.ready;
			const { promise, resolve } = Promise.withResolvers<undefined>();
			requestAnimationFrame(() => {
				requestAnimationFrame(() => {
					resolve(undefined);
				});
			});
			await promise;
			return document.documentElement.classList.contains("dark");
		});
		if (dark && !checkedDark.has(shot.build)) {
			if (!renderedDark) {
				throw new ThemeError(
					`The ${shot.build} build did not set <html class="dark"> for globals=theme:dark (${shot.storyId})`,
				);
			}
			checkedDark.add(shot.build);
		}
		await page.screenshot({ path: file, animations: "disabled", caret: "hide", timeout: 30_000 });
		return undefined;
	} catch (error) {
		if (error instanceof ThemeError) {
			throw error;
		}
		return error instanceof Error ? error.message.slice(0, 400) : String(error);
	} finally {
		await context.close();
	}
}

interface RenderFailure extends Picture {
	detail: string;
}

/** The required job opens the current build only. A preview or a pixel comparison cannot affect its verdict. */
export async function checkRenders(
	stories: readonly SelectedStory[],
	openContext: OpenContext,
	url: string,
	concurrency: number,
): Promise<void> {
	const failed = await checkStoryFailures(
		openContext,
		url,
		stories.map(({ id }) => id),
		concurrency,
	);
	if (failed.length > 0) {
		throw new Error(failed.map(describeResult).join("\n"));
	}
}

async function captureShots(
	baseDir: string,
	headDir: string,
	directory: string,
	shots: readonly Shot[],
	concurrency: number,
): Promise<RenderFailure[]> {
	if (shots.length === 0) {
		return [];
	}
	mkdirSync(directory, { recursive: true });
	const { chromium } = await import("playwright");
	await using base = baseDir === headDir ? undefined : await serve(baseDir);
	await using head = await serve(headDir);
	const origins = { base: origin(base ?? head), head: origin(head) };
	const browser = await chromium.launch();
	try {
		const queue = shots.values();
		const checkedDark = new Set<Build>();
		const failures: RenderFailure[] = [];
		let fatal: Error | undefined;
		await Promise.all(
			Array.from({ length: Math.min(concurrency, shots.length) }, async () => {
				while (fatal === undefined) {
					const next = queue.next();
					if (next.done === true) {
						return;
					}
					const shot = next.value;
					try {
						const detail = await capture(
							browser,
							origins[shot.build],
							shot,
							shotPath(directory, shot),
							checkedDark,
						);
						if (detail !== undefined) {
							failures.push({ ...shot, detail });
						}
					} catch (error) {
						fatal = error instanceof Error ? error : new Error(String(error));
					}
				}
			}),
		);
		if (fatal !== undefined) {
			throw fatal;
		}
		return failures;
	} finally {
		await browser.close();
	}
}

function jsonFile(directory: string, name: string, value: unknown): void {
	writeFileSync(path.join(directory, name), `${JSON.stringify(value, null, 2)}\n`);
}

function loadCatalog(directory: string) {
	return {
		index: readJsonFileSync(path.join(directory, "index.json")),
		stats: readJsonFileSync(path.join(directory, "preview-stats.json")),
	};
}

function count(value: unknown, label: string): number {
	if (typeof value !== "number" || !Number.isSafeInteger(value) || value < 0) {
		throw new TypeError(`${label} must be a nonnegative integer`);
	}
	return value;
}

function readSelection(directory: string): Selection {
	const value = asRecord(readJsonFileSync(path.join(directory, "selection.json")), "Selection");
	const stories = asArray(value.stories, "Selected stories").map((item): SelectedStory => {
		const entry = asRecord(item, "Selected story");
		const { presence } = entry;
		if (presence !== "paired" && presence !== "added" && presence !== "removed") {
			throw new TypeError("Selected story must be paired, added or removed");
		}
		return {
			...storyIdentity(entry, asString(entry.id, "Story ID")),
			presence,
			baseId: asString(entry.baseId, "Base story ID"),
		};
	});
	const cap = asRecord(value.cap, "Selection cap");
	return {
		stories,
		cap: {
			limit: count(cap.limit, "Story limit"),
			omitted: count(cap.omitted, "Omitted story count"),
			globalInputs: asStringArray(cap.globalInputs, "Global inputs"),
		},
	};
}

function readVariant(value: unknown): Variant {
	const variant = VARIANTS.find((item) => item === value);
	if (variant === undefined) {
		throw new TypeError(`Unknown variant ${String(value)}`);
	}
	return variant;
}

function readFailures(value: unknown): RenderFailure[] {
	return asArray(value, "Render failures").map((item) => {
		const failure = asRecord(item, "Render failure");
		if (failure.build !== "base" && failure.build !== "head") {
			throw new TypeError("Unknown build in render failure");
		}
		return {
			id: asString(failure.id, "Failed story ID"),
			variant: readVariant(failure.variant),
			build: failure.build,
			detail: asString(failure.detail, "Render failure detail"),
		};
	});
}

interface Change {
	variant: Variant;
	changedPixels: number;
}

interface StoryResult {
	id: string;
	changes: Change[];
	unstableVariants: Variant[];
	failures: RenderFailure[];
}

export function storyShots(
	{ id, baseId, presence }: Pick<SelectedStory, "id" | "baseId" | "presence">,
	variant: Variant,
): Shot[] {
	const base: Shot = { id, variant, build: "base", storyId: baseId };
	const head: Shot = { id, variant, build: "head", storyId: id };
	if (presence === "paired") {
		return [base, head];
	}
	return [presence === "added" ? head : base];
}

async function shoot(base: string, head: string, directory: string, concurrency: number) {
	const { stories } = readSelection(directory);
	const shots = stories.flatMap((story) =>
		VARIANTS.flatMap((variant) => storyShots(story, variant)),
	);
	const failures = await captureShots(
		base,
		head,
		path.join(directory, "first"),
		shots,
		concurrency,
	);
	jsonFile(directory, "failures.json", failures);
	console.log(`First pass: ${shots.length} shots, ${failures.length} render failures.`);
}

async function stable(baseDir: string, headDir: string, directory: string, concurrency: number) {
	const { stories } = readSelection(directory);
	const firstFailures = readFailures(readJsonFileSync(path.join(directory, "failures.json")));
	const results = new Map<string, StoryResult>(
		stories.map(({ id }) => [
			id,
			{
				id,
				changes: [],
				unstableVariants: [],
				failures: firstFailures.filter((failure) => failure.id === id),
			},
		]),
	);
	const firstDir = path.join(directory, "first");
	const repeatDir = path.join(directory, "repeat");
	const diffDir = path.join(directory, "diff");
	const paired = stories.filter(
		({ id, presence }) => presence === "paired" && results.get(id)?.failures.length === 0,
	);
	const png = paired.length === 0 ? undefined : pngCodec();
	const different = paired.flatMap((story) =>
		VARIANTS.flatMap((variant) => {
			const target = { id: story.id, variant };
			const before = shotPath(firstDir, { ...target, build: "base" });
			const after = shotPath(firstDir, { ...target, build: "head" });
			const a = readFileSync(before);
			const b = readFileSync(after);
			if (png === undefined || a.equals(b)) {
				return [];
			}
			const first = comparePixels(png.read(a), png.read(b));
			return first.differs ? [{ story, target, before, after, first }] : [];
		}),
	);
	const failures = await captureShots(
		baseDir,
		headDir,
		repeatDir,
		different.flatMap(({ story, target }) => storyShots(story, target.variant)),
		concurrency,
	);
	for (const failure of failures) {
		results.get(failure.id)?.failures.push(failure);
	}
	for (const { target, before, after, first } of different) {
		const result = results.get(target.id);
		if (png === undefined || result === undefined || result.failures.length > 0) {
			continue;
		}
		const a = png.read(readFileSync(before));
		const b = png.read(readFileSync(after));
		const verdict = comparePair(first, () => {
			const base = png.read(readFileSync(shotPath(repeatDir, { ...target, build: "base" })));
			const head = png.read(readFileSync(shotPath(repeatDir, { ...target, build: "head" })));
			return {
				pairDiffers: comparePixels(base, head).differs,
				baseDiffers: comparePixels(a, base).differs,
				headDiffers: comparePixels(b, head).differs,
			};
		});
		if (verdict === "unstable") {
			result.unstableVariants.push(target.variant);
		}
		if (verdict !== "changed") {
			continue;
		}
		const { diff } = comparePixels(a, b, true);
		if (diff === undefined) {
			throw new Error("Diff image missing for changed variant");
		}
		mkdirSync(diffDir, { recursive: true });
		writeFileSync(path.join(diffDir, `${assetStem(target)}.png`), png.write(diff));
		result.changes.push({ variant: target.variant, changedPixels: first.changedPixels });
	}
	jsonFile(directory, "results.json", [...results.values()]);
	console.log(`Repeat pass: ${different.length} pairs, ${failures.length} render failures.`);
}

function readResults(directory: string): Map<string, StoryResult> {
	const value = readJsonFileSync(path.join(directory, "results.json"));
	return new Map(
		asArray(value, "Story results").map((item) => {
			const entry = asRecord(item, "Story result");
			const id = asString(entry.id, "Story result ID");
			const changes = asArray(entry.changes, "Changed variants").map((variant) => {
				const change = asRecord(variant, "Changed variant");
				return {
					variant: readVariant(change.variant),
					changedPixels: count(change.changedPixels, "Changed pixel count"),
				};
			});
			const unstableVariants = asArray(entry.unstableVariants, "Unstable variants").map(
				readVariant,
			);
			return [id, { id, changes, unstableVariants, failures: readFailures(entry.failures) }];
		}),
	);
}

const html = (value: string) =>
	value
		.replaceAll("&", "&amp;")
		.replaceAll("<", "&lt;")
		.replaceAll(">", "&gt;")
		.replaceAll('"', "&quot;")
		.replaceAll("'", "&#39;");

const variantLabel: Record<Variant, string> = {
	"desktop-light": "Desktop light (1440 × 900)",
	"desktop-dark": "Desktop dark (1440 × 900)",
	"mobile-light": "Mobile light (320 × 568)",
	"mobile-dark": "Mobile dark (320 × 568)",
};

export interface ReviewRow extends Omit<SelectedStory, "baseId">, Omit<StoryResult, "id"> {}

export function reviewRow(row: ReviewRow): string {
	const storyName = html(`${row.title} / ${row.name}`);
	const title =
		row.presence === "removed"
			? storyName
			: `<a href="../?path=/story/${encodeURIComponent(row.id)}">${storyName}</a>`;
	const changes = row.changes
		.map(({ variant, changedPixels }) => {
			const stem = assetStem({ id: row.id, variant });
			const images = (
				[
					["base", "Before"],
					["head", "After"],
					["diff", "Diff"],
				] as const
			)
				.map(([side, label]) => {
					const src = `images/${stem}-${side}.png`;
					return `<figure><figcaption>${label}</figcaption><a href="${src}"><img src="${src}" alt="${label}" loading="lazy"></a></figure>`;
				})
				.join("");
			return `<h4>${variantLabel[variant]} · ${String(changedPixels)} changed pixels</h4><div class="shots">${images}</div>`;
		})
		.join("");
	const unstable = row.unstableVariants.map((variant) => variantLabel[variant]).join(", ");
	const instability = unstable === "" ? "" : `<p>Unstable variants · ${unstable}</p>`;
	const failures = row.failures
		.map(
			({ build, variant, detail }) =>
				`<li>${build === "base" ? "Base" : "Head"} · ${variantLabel[variant]} · ${html(detail)}</li>`,
		)
		.join("");
	const errors =
		failures === ""
			? ""
			: `<ul>${failures}</ul><p>Check this story in the Webapp Storybook build job.</p>`;
	return `<section id="${html(row.id)}"><h3>${title}</h3>${changes}${instability}${errors}</section>`;
}

/**
 * The commits the review compared, from the caller: the PR comment refuses a report whose `head` is not the
 * commit it posts for, so a stale artifact or a rerun never labels a newer push.
 */
export function comparedCommits(base: string, head: string): { base: string; head: string } {
	for (const [label, sha] of [
		["base", base],
		["head", head],
	] as const) {
		if (!/^[0-9a-f]{40}$/u.test(sha)) {
			throw new Error(`The ${label} commit must be a full SHA, not "${sha}"`);
		}
	}
	return { base, head };
}

function report(headBuild: string, directory: string, commits: { base: string; head: string }) {
	const { stories, cap } = readSelection(directory);
	const results = readResults(directory);
	const groups = {
		changed: [] as ReviewRow[],
		added: [] as ReviewRow[],
		removed: [] as ReviewRow[],
		unstable: [] as ReviewRow[],
		couldNotRender: [] as ReviewRow[],
	};
	let unchanged = 0;
	for (const { id, title, name, presence } of stories) {
		const result = results.get(id);
		if (result === undefined) {
			throw new Error(`Story result is missing for ${id}`);
		}
		const row = { ...result, title, name, presence };
		if (row.failures.length > 0) {
			groups.couldNotRender.push(row);
		} else if (presence === "added") {
			groups.added.push(row);
		} else if (presence === "removed") {
			groups.removed.push(row);
		} else if (row.changes.length > 0) {
			groups.changed.push(row);
		} else if (row.unstableVariants.length > 0) {
			groups.unstable.push(row);
		} else {
			unchanged += 1;
		}
	}

	const output = path.join(headBuild, "visual-review");
	const images = path.join(output, "images");
	mkdirSync(images, { recursive: true });
	for (const { id, changes } of groups.changed) {
		for (const { variant } of changes) {
			const target = { id, variant };
			const stem = assetStem(target);
			for (const build of ["base", "head"] as const) {
				const picture = { ...target, build };
				copyFileSync(shotPath(path.join(directory, "first"), picture), shotPath(images, picture));
			}
			copyFileSync(
				path.join(directory, "diff", `${stem}.png`),
				path.join(images, `${stem}-diff.png`),
			);
		}
	}

	const affected = stories.length + cap.omitted;
	const sections = [
		{ label: "Changed", rows: groups.changed },
		{ label: "Added", rows: groups.added },
		{ label: "Removed", rows: groups.removed },
		{ label: "Unstable", rows: groups.unstable },
		{ label: "Could not render", rows: groups.couldNotRender },
	];
	const counts = sections.map(({ label, rows }) => `${label} ${rows.length}`).join(" · ");
	const globalNote =
		cap.globalInputs.length > 0
			? `<p>The whole workshop was affected by ${cap.globalInputs.map((file) => `<code>${html(file)}</code>`).join(", ")}.</p>`
			: "";
	const capNote =
		cap.omitted > 0
			? `<p>${cap.omitted} more affected stories were not diffed. The limit is ${cap.limit}.</p>`
			: "";
	const details = sections
		.filter(({ rows }) => rows.length > 0)
		.map(({ label, rows }) => `<section><h2>${label}</h2>${rows.map(reviewRow).join("")}</section>`)
		.join("\n");
	writeFileSync(
		path.join(output, "index.html"),
		`<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Visual review</title>
<style>
:root { color-scheme: light dark; font: 1rem/1.5 system-ui, sans-serif; }
main { max-width: 100rem; margin: auto; padding: 1rem; }
section { margin-block: 1.5rem; }
section[id] { border-block-start: 1px solid GrayText; }
.shots { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 16rem), 1fr)); gap: 1rem; }
figure { margin: 0; }
img { display: block; max-width: 100%; height: auto; }
</style>
</head>
<body><main>
<h1>Visual review</h1>
<p>Compared <code>${commits.base.slice(0, 10)}</code> → <code>${commits.head.slice(0, 10)}</code>.</p>
<p>${stories.length} of ${affected} affected stories reviewed.</p>
<p>${counts} · Unchanged ${unchanged}</p>
${globalNote}${capNote}${details}
</main></body>
</html>
`,
	);
	jsonFile(output, "visual-review.json", {
		version: 1,
		...commits,
		affected,
		selected: stories.length,
		cap,
		...groups,
		unchanged,
	});
}

function select(base: string, head: string, directory: string) {
	const files = readFileSync(0, "utf8").split("\0").filter(Boolean);
	const selection = selectStories(loadCatalog(base), loadCatalog(head), files);
	mkdirSync(directory);
	jsonFile(directory, "selection.json", selection);
	const { stories, cap } = selection;
	console.log(`Selected ${stories.length} of ${stories.length + cap.omitted} affected stories.`);
	if (cap.globalInputs.length > 0) {
		console.log(`Global inputs: ${cap.globalInputs.join(", ")}`);
	}
	if (cap.omitted > 0) {
		console.log(`${cap.omitted} more affected stories exceeded the ${cap.limit}-story limit.`);
	}
}

function captureConcurrency(options: readonly string[]): number {
	const [option, argument] = options;
	const concurrency = option === undefined ? 8 : Number(argument);
	if (
		(option !== undefined && (option !== "--concurrency" || options.length !== 2)) ||
		!Number.isSafeInteger(concurrency) ||
		concurrency < 1
	) {
		throw new Error(usage);
	}
	return concurrency;
}

async function main(args: readonly string[]) {
	const [command = "", ...rest] = args;
	if (command === "--help") {
		console.log(usage);
		return;
	}
	if (command === "check") {
		const [head, paths, ...options] = rest;
		if (head === undefined || paths === undefined) {
			throw new Error(usage);
		}
		const current = loadCatalog(head);
		const files = readFileSync(paths, "utf8").split("\0").filter(Boolean);
		const { stories, cap } = selectStories(current, current, files);
		console.log(
			`Checking ${stories.length} affected stories at their own viewport. Omitted: ${cap.omitted}.`,
		);
		if (stories.length === 0) {
			return;
		}
		const { chromium } = await import("playwright");
		await using server = await serve(head);
		const browser = await chromium.launch();
		try {
			await checkRenders(
				stories,
				playwrightContexts(browser),
				origin(server),
				captureConcurrency(options),
			);
		} finally {
			await browser.close();
		}
		return;
	}
	if (command === "report") {
		const [headBuild, directory, baseSha, headSha] = rest;
		if (
			rest.length !== 4 ||
			headBuild === undefined ||
			directory === undefined ||
			baseSha === undefined ||
			headSha === undefined
		) {
			throw new Error(usage);
		}
		report(headBuild, directory, comparedCommits(baseSha, headSha));
		return;
	}
	const [base, head, directory, ...options] = rest;
	if (base === undefined || head === undefined || directory === undefined) {
		throw new Error(usage);
	}
	switch (command) {
		case "select": {
			if (options.length > 0) {
				throw new Error(usage);
			}
			select(base, head, directory);
			return;
		}
		case "shoot": {
			await shoot(base, head, directory, captureConcurrency(options));
			return;
		}
		case "stable": {
			await stable(base, head, directory, captureConcurrency(options));
			return;
		}
		default: {
			throw new Error(usage);
		}
	}
}

if (import.meta.main) {
	await main(process.argv.slice(2));
}
