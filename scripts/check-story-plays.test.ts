import assert from "node:assert/strict";
import { test } from "node:test";
// The deadline of a read is the behavior under test here, so these tests wait for elapsed time.
// oxlint-disable-next-line no-restricted-imports
import { setTimeout as sleep } from "node:timers/promises";

import {
	awaitOutcome,
	checkAll,
	DEFAULT_SIZE,
	describeFailure,
	describeResult,
	describeRequest,
	failures,
	type FramePage,
	lastPhase,
	type LifecycleEvent,
	listenToStorybook,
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

const result = (id: string, outcome: Result["outcome"]): Result => ({
	id,
	size: DEFAULT_SIZE,
	outcome,
	detail: "",
});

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

await test("a story that fails once fails the check, and the rerun only labels it", () => {
	const first = [result("a", "play-failed"), result("b", "timeout"), result("c", "passed")];
	const rerun = [result("a", "play-failed"), result("b", "passed")];
	assert.deepEqual(
		failures(first, rerun).map(({ id, repeat }) => [id, repeat]),
		[
			["a", "consistent"],
			["b", "intermittent"],
		],
	);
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

await test("a play that never finishes times out and stays red", async () => {
	const stalled = [event("storyRenderPhaseChanged", { storyId: STORY, phase: "playing" })];
	const settled = await awaitOutcome(async () => stalled, STORY, 30, 5);
	assert.equal(settled.outcome, "timeout");
	assert.equal(settled.responsive, true);
	assert.equal(lastPhase(settled.events, STORY), "playing");
});

await test("a pass that arrives after the deadline stays red", async () => {
	const settled = await awaitOutcome(
		async () => later(80, [rendered, finished] as readonly LifecycleEvent[]),
		STORY,
		20,
		5,
	);
	assert.equal(settled.outcome, "timeout");
	assert.equal(settled.responsive, false);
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
		[{ id: STORY, size: DEFAULT_SIZE, outcome: settled.outcome, detail }],
		[],
	);
	assert.ok(failure);
	const report = describeResult(failure);
	assert.equal(
		report,
		"  button--default (1440 × 900): render-failed, consistent — configError: Failed to fetch http://example.invalid/a and https://example.invalid/file(1).js (404); last phase: none; first failed request: GET http://example.invalid/a → 404",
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
) => {
	const started: { id: string; at: number }[] = [];
	const openContext: OpenContext = async () => {
		const storage = new Set<string>();
		let current = "";
		const page: FramePage = {
			open: async (url) => {
				current = new URL(url).searchParams.get("id") ?? "";
				started.push({ id: current, at: Date.now() });
				storage.add(`written by ${current}`);
			},
			events: async () => (await scripts[current]?.(storage)) ?? [],
			viewport: async () => viewport(current),
			clearStorage: async () => {
				storage.clear();
			},
			watchRequests: () => () => undefined,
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
