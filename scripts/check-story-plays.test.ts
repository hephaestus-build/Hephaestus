import assert from "node:assert/strict";
import { test } from "node:test";

import {
	awaitOutcome,
	DEFAULT_SIZE,
	describeFailure,
	describeRequest,
	failures,
	lastPhase,
	type LifecycleEvent,
	listenToStorybook,
	resolveOutcome,
	type Result,
	shardOf,
	storyIds,
	viewportSize,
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
const WATCHED = [
	"configError",
	"storyThrewException",
	"storyErrored",
	"playFunctionThrewException",
	"unhandledErrorsWhilePlaying",
	"storyMissing",
	"storyRendered",
	"storyRenderPhaseChanged",
];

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
}

/** Runs the in-page script in a stand-in frame and returns the events it recorded. */
const listen = (channel: FakeChannel | undefined) => {
	Reflect.set(globalThis, "window", globalThis);
	Reflect.set(globalThis, "__STORYBOOK_ADDONS_CHANNEL__", channel);
	listenToStorybook(WATCHED);
	return (): readonly LifecycleEvent[] => window.__storyPlays?.events ?? [];
};

const leaveFrame = () => {
	for (const key of ["window", "__STORYBOOK_ADDONS_CHANNEL__", "__storyPlays"]) {
		Reflect.deleteProperty(globalThis, key);
	}
};

await test("an event sent before the check subscribes still decides the story", () => {
	const channel = new FakeChannel();
	channel.emit("storyRenderPhaseChanged", { newPhase: "completed", storyId: STORY });
	channel.emit("storyRendered", STORY);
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
			detail: "expected 1 to be 2",
		});
	} finally {
		leaveFrame();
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
			{ outcome: "render-failed", detail: "No renderer" },
		);
	} finally {
		leaveFrame();
	}
});

const error = (type: string, message: string): LifecycleEvent => ({ type, message });

await test("an error beats a render, whatever the order they arrived in", () => {
	const rendered: LifecycleEvent = { type: "storyRendered", storyId: STORY };
	for (const events of [
		[error("unhandledErrorsWhilePlaying", "boom"), rendered],
		[rendered, error("unhandledErrorsWhilePlaying", "boom")],
	]) {
		assert.deepEqual(resolveOutcome(events, STORY), { outcome: "play-failed", detail: "boom" });
	}
	assert.equal(
		resolveOutcome([error("configError", "no index"), rendered], STORY)?.outcome,
		"render-failed",
	);
	assert.equal(resolveOutcome([error("storyMissing", ""), rendered], STORY)?.outcome, "missing");
});

await test("a render of another story does not decide this one", () => {
	const events: LifecycleEvent[] = [
		{ type: "storyRendered", storyId: "button--other" },
		{ type: "storyRenderPhaseChanged", storyId: "button--other", phase: "completed" },
	];
	assert.equal(resolveOutcome(events, STORY), undefined);
	assert.equal(lastPhase(events, STORY), undefined);
});

await test("a play that never finishes times out and stays red", async () => {
	const stalled: LifecycleEvent[] = [
		{ type: "storyRenderPhaseChanged", storyId: STORY, phase: "playing" },
	];
	const settled = await awaitOutcome(async () => stalled, STORY, 30, 5);
	assert.equal(settled.outcome, "timeout");
	assert.equal(lastPhase(settled.events, STORY), "playing");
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
	assert.equal(
		describeFailure("line one\n  line two", "preparing", "GET http://127.0.0.1:4000/a.js → 404"),
		"line one line two; last phase: preparing; first failed request: GET http://127.0.0.1:4000/a.js → 404",
	);
	assert.equal(describeFailure("", undefined, undefined), "last phase: none");
});
