import assert from "node:assert/strict";
import { test } from "node:test";
// The deadline of a read is the behavior under test here, so these tests wait for elapsed time.
// oxlint-disable-next-line no-restricted-imports
import { setTimeout as sleep } from "node:timers/promises";

import {
	awaitOutcome,
	checkAgain,
	checkAll,
	describeLeftovers,
	coldStories,
	DEFAULT_SIZE,
	describeFailure,
	describeResult,
	describeRequest,
	failures,
	type FramePage,
	lastPhase,
	type LifecycleEvent,
	listenToStorybook,
	missingReason,
	type OpenContext,
	resolveOutcome,
	type Result,
	type Story,
	type Trace,
	storyIds,
	type ViewportRequest,
	viewportSize,
	WATCHED_EVENTS,
} from "./check-story-plays.ts";

const OPTIONS = {
	reflow: { name: "Reflow (320px)", styles: { width: "320px", height: "568px" } },
	broken: { name: "Broken", styles: { width: "50%", height: "568px" } },
};

const result = (id: string, outcome: Result["outcome"]): Result => ({
	id,
	size: DEFAULT_SIZE,
	outcome,
	detail: "",
});

const FETCH_FAILED =
	"Failed to fetch dynamically imported module: http://127.0.0.1:4000/assets/visual-B4zvway1.js";

await test("a story that names a viewport opens at that viewport's size", () => {
	assert.deepEqual(viewportSize({ key: "reflow", options: OPTIONS }), { width: 320, height: 568 });
});

await test("a story that names no viewport keeps the default size", () => {
	assert.equal(viewportSize({ key: undefined, options: OPTIONS }), undefined);
	assert.equal(viewportSize({ key: "", options: OPTIONS }), undefined);
});

await test("a viewport the preview does not define, or not in px, fails", () => {
	assert.throws(() => viewportSize({ key: "watch", options: OPTIONS }), /does not define/u);
	assert.throws(() => viewportSize({ key: "broken", options: OPTIONS }), /in px/u);
});

await test("a second attempt never clears the first", () => {
	const first = [result("late", "timeout"), result("play", "play-failed"), result("ok", "passed")];
	const rerun = [result("late", "passed"), result("play", "play-failed")];
	assert.deepEqual(
		failures(first, rerun).map(({ id, repeat }) => [id, repeat]),
		[
			["late", "intermittent"],
			["play", "consistent"],
		],
	);
});

await test("a missing frame takes its reason from the console, and an exception outranks a fetch", () => {
	const notFound = "Failed to load resource: the server responded with a status of 404 (Not Found)";
	const fetchError = `TypeError: ${FETCH_FAILED}`;
	const threw = "Error: the story module threw while it loaded";
	assert.equal(missingReason([fetchError, threw]), threw);
	assert.equal(missingReason([notFound, fetchError]), fetchError);
	assert.equal(missingReason([notFound]), "");
	assert.equal(missingReason([]), "");
	assert.equal(missingReason(["", " ", threw]), threw);
});

await test("every story is visible in the sidebar and Autodocs and runs in tests", () => {
	const files = ["src/button.stories.tsx"];
	const example = {
		id: "button--default",
		type: "story",
		importPath: "./src/button.stories.tsx",
		title: "Button",
		tags: ["dev", "autodocs", "test"],
	};
	const docs = { ...example, id: "button--docs", type: "docs" };
	const keyboard = { ...example, id: "button--keyboard" };
	assert.deepEqual(storyIds({ entries: { example, keyboard, docs } }, files), [
		example.id,
		keyboard.id,
	]);
	assert.throws(
		() => storyIds({ entries: { example, docs: { ...docs, title: "Icon" } } }, files),
		/No Autodocs page for Button/u,
	);
	for (const tag of example.tags) {
		const excluded = { ...keyboard, tags: keyboard.tags.filter((entry) => entry !== tag) };
		assert.throws(() => storyIds({ entries: { example, excluded, docs } }, files), {
			message: `Story button--keyboard is missing the "${tag}" tag.`,
		});
	}
	assert.throws(() => storyIds({ entries: [] }, files), /JSON object/u);
	assert.throws(
		() => storyIds({ entries: { example, docs } }, [...files, "src/ignored.stories.tsx"]),
		/No story in the index for src\/ignored\.stories\.tsx/u,
	);
});

const STORY = "button--default";

/** Keeps what Storybook's `Channel` keeps (`storybook/dist/_browser-chunks/chunk-OEVTBAPY.js`): listeners run first, then `last` holds the arguments of the latest event of that type. */
class FakeChannel {
	readonly #listeners = new Map<string, ((...args: unknown[]) => void)[]>();
	readonly #data = new Map<string, unknown[]>();

	on(event: string, listener: (...args: unknown[]) => void) {
		this.#listeners.set(event, [...(this.#listeners.get(event) ?? []), listener]);
	}

	emit(event: string, ...args: unknown[]) {
		for (const listener of this.#listeners.get(event) ?? []) {
			listener(...args);
		}
		this.#data.set(event, args);
	}

	last(event: string) {
		return this.#data.get(event);
	}

	/** What Storybook sends when a story's play and `afterEach` end without an error. */
	finish(id: string) {
		this.emit("storyRenderPhaseChanged", { newPhase: "completed", storyId: id });
		this.emit("storyRendered", id);
		this.emit("storyFinished", { storyId: id, status: "success", reporters: [] });
	}
}

/** Runs the in-page script, with the event list the check hands to the page, in a stand-in frame. */
const listen = (channel: FakeChannel | undefined) => {
	Reflect.set(globalThis, "window", globalThis);
	Reflect.set(globalThis, "__STORYBOOK_ADDONS_CHANNEL__", channel);
	listenToStorybook(WATCHED_EVENTS);
	return (): readonly LifecycleEvent[] => window.__storyPlays?.events ?? [];
};

const leaveFrame = () => {
	for (const key of ["window", "__STORYBOOK_ADDONS_CHANNEL__", "__storyPlays"]) {
		Reflect.deleteProperty(globalThis, key);
	}
};

const event = (type: string, fields: Partial<LifecycleEvent> = {}): LifecycleEvent => ({
	type,
	...fields,
});
// A read that no answer ever settles, as `page.evaluate` does on a frame that hangs.
const never = async (): Promise<never> => {
	await sleep(60_000, undefined, { signal: AbortSignal.timeout(5000) });
	throw new Error("unreachable");
};
const later = async <T>(ms: number, value: T) => sleep(ms, value);

await test("an event sent before the check subscribes still decides the story", () => {
	const channel = new FakeChannel();
	channel.finish(STORY);
	try {
		const events = listen(channel);
		assert.deepEqual(resolveOutcome(events(), STORY), { outcome: "passed", detail: "" });
		assert.equal(lastPhase(events(), STORY), "completed");
	} finally {
		leaveFrame();
	}
});

await test("an event sent after the check subscribes decides the story too", () => {
	const channel = new FakeChannel();
	try {
		const events = listen(channel);
		assert.equal(resolveOutcome(events(), STORY), undefined);
		channel.emit("playFunctionThrewException", { message: "expected 1 to be 2" });
		assert.deepEqual(resolveOutcome(events(), STORY), {
			outcome: "play-failed",
			detail: "playFunctionThrewException: expected 1 to be 2",
		});
	} finally {
		leaveFrame();
	}
});

await test("every event the check decides on reaches the page, early or late", () => {
	for (const early of [true, false]) {
		const channel = new FakeChannel();
		const emitAll = () => {
			for (const name of WATCHED_EVENTS) {
				channel.emit(name, { message: name, storyId: STORY });
			}
		};
		if (early) {
			emitAll();
		}
		try {
			const events = listen(channel);
			if (!early) {
				emitAll();
			}
			assert.deepEqual(
				events().map(({ type }) => type),
				[...WATCHED_EVENTS],
			);
		} finally {
			leaveFrame();
		}
	}
});

await test("a channel that appears after the script starts is found", async () => {
	try {
		const events = listen(undefined);
		const channel = new FakeChannel();
		channel.emit("storyErrored", { title: "No renderer", description: "none" });
		Reflect.set(globalThis, "__STORYBOOK_ADDONS_CHANNEL__", channel);
		const settled = await awaitOutcome(async () => events(), STORY, 1000, 5);
		assert.deepEqual(
			{ outcome: settled.outcome, detail: settled.detail },
			{ outcome: "render-failed", detail: "storyErrored: No renderer" },
		);
	} finally {
		leaveFrame();
	}
});

const rendered = event("storyRendered", { storyId: STORY });
const finished = event("storyFinished", { storyId: STORY });

await test("an error beats a pass, whatever the order they arrived in", () => {
	const boom = event("unhandledErrorsWhilePlaying", { message: "boom" });
	for (const events of [
		[boom, rendered, finished],
		[rendered, finished, boom],
	]) {
		assert.deepEqual(resolveOutcome(events, STORY), {
			outcome: "play-failed",
			detail: "unhandledErrorsWhilePlaying: boom",
		});
	}
	assert.equal(
		resolveOutcome([event("configError", { message: "no index" }), rendered, finished], STORY)
			?.outcome,
		"render-failed",
	);
	assert.deepEqual(resolveOutcome([event("storyMissing"), rendered, finished], STORY), {
		outcome: "missing",
		detail: "storyMissing",
	});
});

await test("a render alone is not a pass: afterEach can still throw, in a later snapshot", async () => {
	const channel = new FakeChannel();
	try {
		const events = listen(channel);
		channel.emit("storyRendered", STORY);
		const first = [...events()];
		assert.equal(resolveOutcome(first, STORY), undefined);
		channel.emit("storyThrewException", { message: "React reported a key error" });
		channel.emit("storyFinished", { storyId: STORY, status: "error", reporters: [] });
		assert.equal(resolveOutcome(events(), STORY)?.outcome, "render-failed");
		// The same poll sequence through `awaitOutcome`.
		let reads = 0;
		const settled = await awaitOutcome(
			async () => {
				reads += 1;
				return reads === 1 ? first : events();
			},
			STORY,
			1000,
			1,
		);
		assert.equal(settled.outcome, "render-failed");
	} finally {
		leaveFrame();
	}
});

await test("a finished story passes whatever status its reports have", () => {
	const channel = new FakeChannel();
	channel.emit("storyRendered", STORY);
	channel.emit("storyFinished", {
		storyId: STORY,
		status: "error",
		reporters: [{ status: "failed" }],
	});
	try {
		assert.equal(resolveOutcome(listen(channel)(), STORY)?.outcome, "passed");
	} finally {
		leaveFrame();
	}
});

await test("a render or a finish of another story does not decide this one", () => {
	const other = [
		event("storyRendered", { storyId: "button--other" }),
		event("storyFinished", { storyId: "button--other" }),
		event("storyRenderPhaseChanged", { storyId: "button--other", phase: "completed" }),
	];
	assert.equal(resolveOutcome(other, STORY), undefined);
	assert.equal(
		resolveOutcome([rendered, event("storyFinished", { storyId: "button--other" })], STORY),
		undefined,
	);
	assert.equal(lastPhase(other, STORY), undefined);
});

await test("a play that never finishes times out", async () => {
	const stalled = [event("storyRenderPhaseChanged", { storyId: STORY, phase: "playing" })];
	const settled = await awaitOutcome(async () => stalled, STORY, 30, 5);
	assert.equal(settled.outcome, "timeout");
	assert.equal(settled.responsive, true);
	assert.equal(lastPhase(settled.events, STORY), "playing");
});

await test("a pass that arrives after the deadline is a timeout", async () => {
	const settled = await awaitOutcome(
		async () => later(80, [rendered, finished] as readonly LifecycleEvent[]),
		STORY,
		20,
		5,
	);
	assert.equal(settled.outcome, "timeout");
	assert.equal(settled.responsive, false);
});

/** A read that answers at once, but blocks the event loop past a 20 ms deadline first, as a loaded runner does. */
const lateRead = (events: readonly LifecycleEvent[]) => async () => {
	const resume = Date.now() + 30;
	while (Date.now() < resume) {
		// Busy wait: the wait resumes only after its deadline.
	}
	return events;
};

await test("a read that settled in time decides the story, even when the wait resumes late", async () => {
	const settled = await awaitOutcome(lateRead([rendered, finished]), STORY, 20, 5);
	assert.equal(settled.outcome, "passed");
	assert.equal(settled.responsive, true);
});

await test("a read that settled in time without an outcome is a timeout of a responsive frame", async () => {
	const stalled = [event("storyRenderPhaseChanged", { storyId: STORY, phase: "playing" })];
	const settled = await awaitOutcome(lateRead(stalled), STORY, 20, 5);
	assert.equal(settled.outcome, "timeout");
	assert.equal(settled.responsive, true);
	assert.equal(lastPhase(settled.events, STORY), "playing");
});

await test("a read that never settles ends the wait on time", async () => {
	const started = Date.now();
	const settled = await awaitOutcome(never, STORY, 40, 5);
	assert.equal(settled.outcome, "timeout");
	assert.equal(settled.responsive, false);
	assert.ok(Date.now() - started < 400);
});

await test("a failed story reports where it stopped and its first failed request, without a query", () => {
	assert.equal(
		describeRequest(
			"GET",
			"http://127.0.0.1:4000/assets/Button.stories-abc.js?token=secret#x",
			404,
		),
		"GET http://127.0.0.1:4000/assets/Button.stories-abc.js → 404",
	);
	assert.equal(describeFailure("", undefined, undefined), "last phase: none");
});

await test("the report keeps the first line of a message, with its URLs cut to their paths", async () => {
	const message =
		"Failed to fetch http://example.invalid/a?token=CANARY#frag and https://example.invalid/file(1).js?token=CANARY#frag (404)\nBody: BODY_CANARY\n  at x";
	const settled = await awaitOutcome(
		async () => [event("configError", { message })],
		STORY,
		100,
		5,
	);
	const detail = describeFailure(
		settled.detail,
		lastPhase(settled.events, STORY),
		describeRequest("GET", "http://example.invalid/a?token=CANARY", 404),
	);
	const [failure] = failures(
		[{ ...result(STORY, settled.outcome), detail }],
		[{ ...result(STORY, "timeout"), detail: "the frame did not answer" }],
	);
	assert.ok(failure);
	const report = describeResult(failure);
	assert.equal(
		report,
		"  button--default (1440 × 900): consistent; first: render-failed — configError: Failed to fetch http://example.invalid/a and https://example.invalid/file(1).js (404); last phase: none; first failed request: GET http://example.invalid/a → 404; again: timeout — the frame did not answer",
	);
	assert.doesNotMatch(report, /CANARY|token|frag/u);
});

const NO_VIEWPORT: ViewportRequest = { key: undefined, options: undefined };
const done = (id: string) => [
	event("storyRendered", { storyId: id }),
	event("storyFinished", { storyId: id }),
];
const BUDGETS = { timeoutMs: 40, pollMs: 5, callMs: 40 };

interface Script {
	/** What the story reports. `first` is true for the first story of a document. */
	events?: (first: boolean, earlier: readonly string[]) => Promise<readonly LifecycleEvent[]>;
	viewport?: ViewportRequest;
	file?: string;
	trace?: () => Promise<Partial<Trace>>;
	/** What the story leaves on the page for the next one to find. */
	leaves?: string;
	load?: () => Promise<void>;
	/** Why the document that reads the sizes could not load the story's module. */
	unread?: string;
	/** The story freezes the frame after its result. */
	freezes?: boolean;
	errors?: readonly string[];
}

interface Visit {
	id: string;
	how: "open" | "select";
	context: number;
	width: number;
}

/** A browser whose documents remember their stories, with a script for each story. */
const fakeBrowser = (scripts: Record<string, Script>) => {
	const visits: Visit[] = [];
	let contexts = 0;
	const openContext: OpenContext = async () => {
		contexts += 1;
		const context = contexts;
		const pages = new Map<number, FramePage>();
		const pageOf = (width: number): FramePage => {
			let stories: string[] = [];
			let leftovers: string[] = [];
			let onError: ((text: string) => void) | undefined;
			const current = () => stories.at(-1) ?? "";
			const begin = async (id: string, how: Visit["how"]) => {
				const left = scripts[current()]?.leaves;
				stories = how === "open" ? [id] : [...stories, id];
				leftovers = how === "open" || left === undefined ? [] : [left];
				visits.push({ id, how, context, width });
				for (const text of scripts[id]?.errors ?? []) {
					onError?.(text);
				}
			};
			return {
				open: async (url) => {
					const id = new URL(url).searchParams.get("id") ?? "";
					await begin(id, "open");
					// The first document only reads the sizes.
					if (context > 1) {
						await scripts[id]?.load?.();
					}
				},
				select: async (id) =>
					scripts[current()]?.freezes === true ? never() : begin(id, "select"),
				events: async () => {
					const script = scripts[current()]?.events;
					return script === undefined
						? done(current())
						: script(stories.length === 1, stories.slice(0, -1));
				},
				describe: async (ids) =>
					ids.map((id) => ({
						viewport: scripts[id]?.viewport ?? NO_VIEWPORT,
						file: scripts[id]?.file ?? "./src/areas/work/Work.stories.tsx",
						...(scripts[id]?.unread === undefined ? {} : { error: scripts[id].unread }),
					})),
				leave: async () => ({
					overlay: false,
					late: [],
					leftovers,
					...(await scripts[current()]?.trace?.()),
				}),
				watchRequests: () => () => undefined,
				watchConsole: (listener) => {
					onError = listener;
					return () => {
						onError = undefined;
					};
				},
			};
		};
		return {
			page: async ({ width }) => {
				const page = pages.get(width) ?? pageOf(width);
				pages.set(width, page);
				return page;
			},
			close: async () => undefined,
		};
	};
	return {
		openContext,
		/** The stories that opened, without the document that only read the sizes. */
		visits: () => visits.slice(1).map(({ id, how, width }) => `${how} ${id} ${width}`),
		contexts: () => visits.slice(1).map(({ context }) => context),
	};
};

const run = async (scripts: Record<string, Script>, concurrency = 1) => {
	const browser = fakeBrowser(scripts);
	const pass = await checkAll(
		browser.openContext,
		"http://x",
		Object.keys(scripts),
		concurrency,
		BUDGETS,
	);
	return {
		...pass,
		...browser,
		outcomes: pass.results.map(({ id, outcome }) => [id, outcome]),
	};
};

await test("stories of one size share a document, and each story opens once at its own size", async () => {
	const reflow = { key: "reflow", options: OPTIONS };
	const { outcomes, visits, documents } = await run({
		a: {},
		b: { viewport: reflow },
		c: {},
		d: { viewport: reflow },
	});
	assert.deepEqual(visits(), ["open a 1440", "select c 1440", "open b 320", "select d 320"]);
	assert.ok(outcomes.every(([, outcome]) => outcome === "passed"));
	assert.equal(documents, 3, "one to read the sizes, and one for each size");
});

await test("a story with an unknown viewport fails without opening", async () => {
	const { outcomes, visits } = await run({
		a: {},
		b: { viewport: { key: "watch", options: OPTIONS } },
	});
	assert.deepEqual(outcomes, [
		["a", "passed"],
		["b", "unknown-size"],
	]);
	assert.deepEqual(visits(), ["open a 1440"]);
});

const overlay = async () => ({ overlay: true });
const SHARED = "./src/components/ui/dialog.stories.tsx";

const visit = (id: string, file: string, trace: Partial<Trace>, width = DEFAULT_SIZE.width) => ({
	story: { id, size: { ...DEFAULT_SIZE, width }, file } satisfies Story,
	trace: { overlay: false, late: [], leftovers: [], ...trace },
});

await test("a cold page opens one story for each late script, each overlay of a shared component, and the narrowest of each other file", () => {
	const area = "./src/areas/work/Work.stories.tsx";
	const chosen = coldStories([
		visit("b", area, { late: ["/assets/sheet-1.js"] }),
		visit("a", area, { late: ["/assets/sheet-1.js", "/assets/chart-2.js"] }),
		visit("c", SHARED, { overlay: true }),
		visit("d", SHARED, {}),
		visit("e", area, { overlay: true }),
		visit("f", area, { overlay: true }, 320),
		visit("g", area, {}, 200),
		visit("h", "./src/areas/work/Late.stories.tsx", { overlay: true, late: ["/assets/tip-3.js"] }),
	]);
	assert.deepEqual(
		[...chosen].map(([{ id }, reason]) => [id, reason]),
		[
			["a", "loads sheet-1.js, chart-2.js"],
			["c", "opens an overlay of a shared component"],
			["h", "loads tip-3.js"],
			["f", "is the narrowest story of its file that opens an overlay"],
		],
	);
});

await test("a story that opens on a cold page too must pass both times", async () => {
	const { results, visits, cold } = await run({
		a: {},
		coldFault: {
			file: SHARED,
			trace: overlay,
			events: async (first) =>
				first
					? [event("playFunctionThrewException", { message: "Shown in the page" })]
					: done("coldFault"),
		},
		fine: { file: SHARED, trace: overlay },
	});
	assert.deepEqual(visits(), [
		"open a 1440",
		"select coldFault 1440",
		"select fine 1440",
		"open coldFault 1440",
		"open fine 1440",
	]);
	assert.equal(cold.size, 2);
	assert.deepEqual(
		results.map(({ id, outcome }) => [id, outcome]),
		[
			["a", "passed"],
			["coldFault", "play-failed"],
			["fine", "passed"],
		],
	);
});

await test("a story that leaves something behind is named, and the next one starts on a clean page", async () => {
	const { outcomes, visits, leftovers } = await run({
		leaks: { leaves: '<div id="portal"> in <body>' },
		next: {
			events: async (_cold, earlier) =>
				earlier.includes("leaks")
					? [event("playFunctionThrewException", { message: "found two dialogs" })]
					: done("next"),
		},
		last: {},
	});
	assert.deepEqual(leftovers, [
		{ after: "leaks", before: "next", marks: ['<div id="portal"> in <body>'] },
	]);
	assert.deepEqual(visits(), [
		"open leaks 1440",
		"select next 1440",
		"open next 1440",
		"select last 1440",
	]);
	assert.ok(outcomes.every(([, outcome]) => outcome === "passed"));
});

await test("a story that fails after another one fails the check, also when it passes alone", async () => {
	const scripts: Record<string, Script> = {
		a: {},
		b: {
			events: async (first) =>
				first ? done("b") : [event("playFunctionThrewException", { message: "stale state" })],
		},
	};
	const { openContext, results } = await run(scripts);
	const again = await checkAgain(
		openContext,
		"http://x",
		[{ id: "b", size: DEFAULT_SIZE }],
		BUDGETS,
	);
	const failed = failures(results, again);
	assert.deepEqual(
		failed.map(({ id, repeat }) => [id, repeat]),
		[["b", "intermittent"]],
	);
	assert.match(failed.map(describeResult).join(""), /again: passed; ran after: a$/u);
});

await test("the document of a failed story takes no other story", async () => {
	const { visits, outcomes } = await run({
		a: { events: async () => [event("storyErrored", { message: "broken" })] },
		b: {},
	});
	assert.deepEqual(visits(), ["open a 1440", "open b 1440"]);
	assert.deepEqual(outcomes, [
		["a", "render-failed"],
		["b", "passed"],
	]);
});

await test("a frame that stops answering does not hold the worker, and its context is retired", async () => {
	const began = Date.now();
	const { outcomes, contexts } = await run({
		a: { events: async () => never() },
		b: { trace: async () => never() },
		c: {},
	});
	assert.deepEqual(outcomes, [
		["a", "timeout"],
		["b", "timeout"],
		["c", "passed"],
	]);
	assert.equal(new Set(contexts()).size, 3);
	assert.ok(Date.now() - began < 2 * (BUDGETS.timeoutMs + BUDGETS.callMs) + 400);
});

await test("a story that freezes the frame after its result does not hold the worker", async () => {
	const { outcomes, results, contexts } = await run({ a: { freezes: true }, b: {}, c: {} });
	assert.deepEqual(outcomes, [
		["a", "passed"],
		["b", "timeout"],
		["c", "passed"],
	]);
	assert.deepEqual(results[1]?.after, ["a"], "the report names the story that froze the frame");
	assert.deepEqual(contexts(), [2, 3]);
});

await test("a story whose size could not be read fails, and does not open at the default size", async () => {
	const { results, visits } = await run({
		a: {},
		b: { unread: `${FETCH_FAILED}?token=CANARY` },
	});
	assert.deepEqual(
		results.map(({ id, outcome, detail }) => [id, outcome, detail]),
		[
			["a", "passed", ""],
			["b", "unknown-size", `its module did not load: ${FETCH_FAILED}; last phase: none`],
		],
	);
	assert.deepEqual(visits(), ["open a 1440"]);
});

const missing = async () => [event("storyMissing")];

await test("a missing story reports what its module threw", async () => {
	const { results } = await run({
		quiet: { events: missing },
		threw: {
			events: missing,
			errors: [`TypeError: ${FETCH_FAILED}`, "Error: the module threw\n  at BODY_CANARY"],
		},
	});
	assert.deepEqual(
		results.map(({ id, detail }) => [id, detail]),
		[
			["quiet", "storyMissing; last phase: none"],
			["threw", "storyMissing: Error: the module threw; last phase: none"],
		],
	);
});

await test("a document that does not load fails its own story, and cannot hide a play that threw", async () => {
	const timeout = Object.assign(new Error("Timeout 30000ms exceeded."), { name: "TimeoutError" });
	const late = async () => {
		throw timeout;
	};
	const { outcomes, contexts } = await run({
		crash: {
			load: async () => {
				throw new Error("Page crashed");
			},
			events: async () => {
				throw new Error("Target crashed");
			},
		},
		slow: { load: late, events: async () => [] },
		threw: {
			load: late,
			events: async () => [event("playFunctionThrewException", { message: "expected 1 to be 2" })],
		},
		z: {},
	});
	assert.deepEqual(outcomes, [
		["crash", "render-failed"],
		["slow", "timeout"],
		["threw", "play-failed"],
		["z", "passed"],
	]);
	assert.equal(new Set(contexts()).size, 4, "a page that did not load is not used again");
});

await test("each second attempt opens alone, in a new browser context", async () => {
	const { openContext, visits, contexts } = fakeBrowser({ first: {}, a: {}, b: {} });
	await openContext();
	const results = await checkAgain(
		openContext,
		"http://x",
		["first", "a", "b"].map((id) => ({ id, size: DEFAULT_SIZE })),
		BUDGETS,
	);
	assert.ok(results.every(({ outcome }) => outcome === "passed"));
	assert.deepEqual(visits(), ["open a 1440", "open b 1440"]);
	assert.equal(new Set(contexts()).size, 2);
});

void test("the report names the most frequent mark first, with the stories that left it", () => {
	const everywhere = '<div id="new-tool-layer"> in <body>';
	const report = describeLeftovers([
		{ after: "z", before: "a", marks: ['<body> style="color: red"'] },
		...["b", "c", "d", "e"].map((after) => ({ after, before: "next", marks: [everywhere] })),
	]);
	assert.equal(
		report,
		[
			"Opened 5 new documents because a story left something behind:",
			`  4 times: ${everywhere}, first left by b (found by next), c (found by next), d (found by next)`,
			'  1 times: <body> style="color: red", first left by z (found by a)',
		].join("\n"),
	);
});
