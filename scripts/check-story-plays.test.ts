import assert from "node:assert/strict";
import { test } from "node:test";
// The deadline of a read is the behavior under test here, so these tests wait for elapsed time.
// oxlint-disable-next-line no-restricted-imports
import { setTimeout as sleep } from "node:timers/promises";

import {
	awaitOutcome,
	checkAgain,
	checkAll,
	DEFAULT_SIZE,
	describeFailure,
	describeResult,
	describeRequest,
	failures,
	type FramePage,
	isLoadFailure,
	lastPhase,
	type LifecycleEvent,
	listenToStorybook,
	missingReason,
	type OpenContext,
	resolveOutcome,
	type Result,
	shardOf,
	storyIds,
	type ViewportRequest,
	viewportSize,
	WATCHED_EVENTS,
} from "./check-story-plays.ts";

const OPTIONS = {
	reflow: { name: "Reflow (320px)", styles: { width: "320px", height: "568px" } },
	broken: { name: "Broken", styles: { width: "50%", height: "568px" } },
};

const result = (id: string, outcome: Result["outcome"], loadFailure = false): Result => ({
	id,
	size: DEFAULT_SIZE,
	outcome,
	detail: "",
	loadFailure,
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

await test("only a load failure that passes when opened again does not fail the check", () => {
	const first = [
		result("cleared", "timeout", true),
		result("again", "timeout", true),
		result("unopened", "timeout", true),
		result("play", "play-failed"),
		result("viewport", "unknown-viewport"),
		result("passed", "passed"),
	];
	const rerun = [
		result("cleared", "passed"),
		result("again", "render-failed", true),
		result("play", "passed"),
		result("viewport", "passed"),
	];
	assert.deepEqual(
		failures(first, rerun).map(({ id, repeat, again, blocking }) => [
			id,
			repeat,
			again?.outcome,
			blocking,
		]),
		[
			["cleared", "intermittent", "passed", false],
			["again", "consistent", "render-failed", true],
			["unopened", "consistent", undefined, true],
			["play", "intermittent", "passed", true],
			["viewport", "intermittent", "passed", true],
		],
	);
});

await test("only a timeout, a module fetch or a missing frame without an error is a load failure", () => {
	assert.equal(isLoadFailure("timeout", ""), true);
	assert.equal(isLoadFailure("missing", ""), true);
	assert.equal(isLoadFailure("render-failed", FETCH_FAILED), true);
	assert.equal(isLoadFailure("render-failed", "Importing a module script failed."), true);
	assert.equal(isLoadFailure("missing", `TypeError: ${FETCH_FAILED}`), true);
	assert.equal(isLoadFailure("render-failed", ""), false);
	assert.equal(isLoadFailure("render-failed", "TypeError: x is not a function"), false);
	assert.equal(isLoadFailure("play-failed", FETCH_FAILED), false);
	assert.equal(isLoadFailure("unknown-viewport", ""), false);
});

await test("an error that only contains a module fetch message is no load failure", () => {
	for (const message of [
		`Unexpected render error while handling: ${FETCH_FAILED}`,
		"Importing a module script failed. The cache key is undefined",
		"Failed to fetch dynamically imported module: the error heading is missing",
	]) {
		assert.equal(isLoadFailure("render-failed", message), false, message);
		assert.equal(isLoadFailure("missing", message), false, message);
	}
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

await test("the index lists stories, not docs", () => {
	const index = {
		v: 5,
		entries: {
			"button--default": { id: "button--default", type: "story" },
			"button--docs": { id: "button--docs", type: "docs" },
		},
	};
	assert.deepEqual(storyIds(index), ["button--default"]);
	assert.throws(() => storyIds({ entries: [] }), /JSON object/u);
});

await test("shards split the catalog between them, each story in one shard", () => {
	const ids = ["a", "b", "c", "d", "e"];
	const shards = ["1/2", "2/2"].map((shard) => shardOf(ids, shard));
	assert.deepEqual(shards, [
		["a", "c", "e"],
		["b", "d"],
	]);
	assert.deepEqual(shardOf(ids, "1/1"), ids);
	assert.throws(() => shardOf(ids, "3/2"), /--shard/u);
	assert.throws(() => shardOf(ids, "two"), /--shard/u);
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
		[{ ...result(STORY, "timeout", true), detail: "the frame did not answer" }],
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
const DONE = [event("storyRendered", { storyId: "b" }), event("storyFinished", { storyId: "b" })];
const BUDGETS = { timeoutMs: 40, pollMs: 5, callMs: 40 };

/** Browser contexts that keep storage between pages, as a real one does, and a script per story. */
const fakeBrowser = (
	scripts: Record<string, (storage: ReadonlySet<string>) => Promise<readonly LifecycleEvent[]>>,
	viewport: (id: string) => Promise<ViewportRequest> = async () => NO_VIEWPORT,
	{
		load = async () => undefined,
		errors = {},
	}: { load?: (id: string) => Promise<void>; errors?: Record<string, readonly string[]> } = {},
) => {
	const started: { id: string; at: number; context: number }[] = [];
	let contexts = 0;
	const openContext: OpenContext = async () => {
		contexts += 1;
		const context = contexts;
		let onError: ((text: string) => void) | undefined;
		const storage = new Set<string>();
		let current = "";
		const page: FramePage = {
			open: async (url) => {
				current = new URL(url).searchParams.get("id") ?? "";
				started.push({ id: current, at: Date.now(), context });
				storage.add(`written by ${current}`);
				for (const text of errors[current] ?? []) {
					onError?.(text);
				}
				await load(current);
			},
			events: async () => (await scripts[current]?.(storage)) ?? [],
			viewport: async () => viewport(current),
			clearStorage: async () => {
				storage.clear();
			},
			watchRequests: () => () => undefined,
			watchConsole: (listener) => {
				onError = listener;
				return () => {
					onError = undefined;
				};
			},
		};
		return { page: async () => page, close: async () => undefined };
	};
	return { openContext, started };
};

await test("a frame that stops answering after the last poll does not hold the worker", async () => {
	const { openContext, started } = fakeBrowser(
		{ a: async () => [], b: async () => DONE },
		async (id) => (id === "a" ? never() : NO_VIEWPORT),
	);
	const began = Date.now();
	const results = await checkAll(openContext, "http://x", ["a", "b"], 1, BUDGETS);
	assert.deepEqual(
		results.map(({ id, outcome }) => [id, outcome]),
		[
			["a", "timeout"],
			["b", "passed"],
		],
	);
	const b = started.find(({ id }) => id === "b");
	assert.ok(b && b.at - began < BUDGETS.timeoutMs + BUDGETS.callMs + 400);
});

await test("a story whose frame stops answering leaves its storage behind a retired context", async () => {
	const seen: string[][] = [];
	const { openContext } = fakeBrowser({
		a: async () => never(),
		b: async (storage) => {
			seen.push([...storage]);
			return DONE;
		},
	});
	await checkAll(openContext, "http://x", ["a", "b"], 1, BUDGETS);
	assert.deepEqual(seen[0], ["written by b"]);
});

await test("the whole message decides a load failure, and the report shows only its shortened form", async () => {
	const long = `Failed to fetch dynamically imported module: http://x/${"a".repeat(400)} and the heading was missing`;
	const { openContext } = fakeBrowser({
		fetch: async () => [event("storyThrewException", { message: `${FETCH_FAILED}?token=CANARY` })],
		long: async () => [event("storyThrewException", { message: long })],
		multiline: async () => [
			event("storyThrewException", { message: `${FETCH_FAILED}\nthen it threw` }),
		],
	});
	const results = await checkAll(
		openContext,
		"http://x",
		["fetch", "long", "multiline"],
		1,
		BUDGETS,
	);
	assert.deepEqual(
		results.map(({ id, loadFailure }) => [id, loadFailure]),
		[
			["fetch", true],
			["long", false],
			["multiline", false],
		],
	);
	assert.ok(results.every(({ detail }) => !detail.includes("CANARY")));
});

const missing = async () => [event("storyMissing")];

await test("a missing story is a load failure unless its module threw", async () => {
	const { openContext } = fakeBrowser({ quiet: missing, threw: missing }, undefined, {
		errors: { threw: [`TypeError: ${FETCH_FAILED}`, "Error: the module threw\n  at BODY_CANARY"] },
	});
	const results = await checkAll(openContext, "http://x", ["quiet", "threw"], 1, BUDGETS);
	assert.deepEqual(
		results.map(({ id, detail, loadFailure }) => [id, detail, loadFailure]),
		[
			["quiet", "storyMissing; last phase: none", true],
			["threw", "storyMissing: Error: the module threw; last phase: none", false],
		],
	);
});

await test("a document that does not load fails its own story, and cannot hide a play that threw", async () => {
	const timeout = Object.assign(new Error("Timeout 30000ms exceeded."), { name: "TimeoutError" });
	const { openContext, started } = fakeBrowser(
		{
			crash: async () => {
				throw new Error("Target crashed");
			},
			slow: async () => [],
			threw: async () => [event("playFunctionThrewException", { message: "expected 1 to be 2" })],
			b: async () => DONE,
		},
		undefined,
		{
			load: async (id) => {
				if (id === "crash") {
					throw new Error("Page crashed");
				}
				if (id !== "b") {
					throw timeout;
				}
			},
		},
	);
	const ids = ["crash", "slow", "threw", "b"];
	const results = await checkAll(openContext, "http://x", ids, 1, BUDGETS);
	assert.deepEqual(
		results.map(({ id, outcome, loadFailure }) => [id, outcome, loadFailure]),
		[
			["b", "passed", false],
			["crash", "render-failed", false],
			["slow", "timeout", true],
			["threw", "play-failed", false],
		],
	);
	assert.deepEqual(
		started.map(({ context }) => context),
		[1, 2, 3, 4],
		"a page that did not load is not used again",
	);
});

await test("each second attempt opens alone, in a new browser context", async () => {
	const { openContext, started } = fakeBrowser({
		a: async () => [
			event("storyRendered", { storyId: "a" }),
			event("storyFinished", { storyId: "a" }),
		],
		b: async () => DONE,
	});
	const results = await checkAgain(openContext, "http://x", ["a", "b"], BUDGETS);
	assert.deepEqual(
		results.map(({ outcome }) => outcome),
		["passed", "passed"],
	);
	assert.deepEqual(
		started.map(({ id, context }) => [id, context]),
		[
			["a", 1],
			["b", 2],
		],
	);
});
