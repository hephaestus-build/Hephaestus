import assert from "node:assert/strict";
import { test } from "node:test";
import { createContext, runInContext } from "node:vm";

import type { LifecycleEvent, OpenContext } from "./check-story-plays.ts";
import {
	checkRenders,
	comparedCommits,
	comparePair,
	comparePixels,
	openCaptureContext,
	pngCodec,
	reviewRow,
	selectStories,
	storyShots,
} from "./visual-review.ts";

function story(id: string, file: string, componentPath?: string, exportName?: string) {
	return [
		id,
		{ type: "story", title: "Components", name: id, importPath: file, componentPath, exportName },
	] as const;
}

function module(id: string, ...importers: string[]) {
	return { id, name: id, reasons: importers.map((moduleName) => ({ moduleName })) };
}

function build(entries: ReturnType<typeof story>[], modules: ReturnType<typeof module>[] = []) {
	return { index: { entries: Object.fromEntries(entries) }, stats: { modules } };
}

const ids = (selection: ReturnType<typeof selectStories>) => selection.stories.map(({ id }) => id);

void test("the required check judges a play at the story's own width, never at a screenshot width", async () => {
	const catalog = build([story("button", "./src/button.stories.tsx")]);
	const { stories } = selectStories(catalog, catalog, ["webapp/src/button.stories.tsx"]);
	const widths: number[] = [];
	const context =
		(key: string | undefined, events: (width: number) => LifecycleEvent[]): OpenContext =>
		async () => ({
			page: async ({ width }) => ({
				open: async () => {
					widths.push(width);
				},
				events: async () => events(width),
				select: async () => undefined,
				describe: async (all) =>
					all.map(() => ({
						viewport: { key, options: { wide: { styles: { width: "700px", height: "600px" } } } },
						file: "./src/button.stories.tsx",
					})),
				leave: async () => ({ overlay: false, late: [], leftovers: [] }),
				watchRequests: () => () => undefined,
				watchConsole: () => () => undefined,
			}),
			close: async () => undefined,
		});
	const completed = [
		{ type: "storyRendered", storyId: "button" },
		{ type: "storyFinished", storyId: "button" },
	];
	const wrongSize = [{ type: "playFunctionThrewException", message: "wrong size" }];
	await checkRenders(
		stories,
		context(undefined, (width) => (width === 1440 ? completed : wrongSize)),
		"http://localhost",
		1,
	);
	// The first document only reads the sizes.
	assert.deepEqual(widths, [1440, 1440]);
	widths.length = 0;
	await checkRenders(
		stories,
		context("wide", (width) => (width === 700 ? completed : wrongSize)),
		"http://localhost",
		1,
	);
	assert.deepEqual(widths, [1440, 700]);
	for (const type of [
		"storyErrored",
		"storyThrewException",
		"playFunctionThrewException",
		"unhandledErrorsWhilePlaying",
	]) {
		await assert.rejects(
			checkRenders(
				stories,
				context("wide", (width) =>
					width === 700 ? [{ type, message: "missing context" }, ...completed] : completed,
				),
				"http://localhost",
				1,
			),
			(error) => {
				assert.ok(error instanceof Error);
				assert.ok(error.message.includes("button (700 × 600)"));
				assert.ok(error.message.includes(`${type}: missing context`));
				return true;
			},
		);
	}
});

void test("selects a story that changed directly or names the changed component", () => {
	const catalog = build([
		story("direct", "./src/direct.stories.tsx"),
		story("component", "./src/component.stories.tsx", "./src/component.tsx"),
		story("other", "./src/other.stories.tsx"),
	]);
	assert.deepEqual(
		ids(
			selectStories(catalog, catalog, [
				"webapp/src/direct.stories.tsx",
				"webapp/src/component.tsx",
			]),
		),
		["component", "direct"],
	);
});

void test("follows transitive importers on both builds and ranks closer stories first", () => {
	const stories = [story("far", "./src/far.stories.tsx"), story("near", "./src/near.stories.tsx")];
	const base = build(stories, [
		module("./src/primitive.tsx", "./src/bridge.tsx"),
		module("./src/bridge.tsx", "./src/far.stories.tsx", "./src/primitive.tsx"),
	]);
	const head = build(stories, [module("./src/primitive.tsx", "./src/near.stories.tsx")]);
	assert.deepEqual(ids(selectStories(base, head, ["webapp/src/primitive.tsx"])), ["near", "far"]);
});

void test("includes stories added to or removed from the index", () => {
	const shared = story("shared", "./src/shared.stories.tsx");
	const base = build([shared, story("old", "./src/shared.stories.tsx")]);
	const head = build([shared, story("new", "./src/shared.stories.tsx")]);
	assert.deepEqual(
		selectStories(base, head, ["webapp/src/shared.stories.tsx"]).stories.map(({ id, presence }) => [
			id,
			presence,
		]),
		[
			["new", "added"],
			["old", "removed"],
			["shared", "paired"],
		],
	);
});

function exported(id: string, file: string, exportName: string) {
	return story(id, `./src/${file}.stories.tsx`, undefined, exportName);
}

function rows(base: ReturnType<typeof story>[], head: ReturnType<typeof story>[]) {
	const { stories } = selectStories(build(base), build(head), ["webapp/.storybook/main.ts"]);
	return stories
		.map((selected) => [
			selected.presence,
			selected.id,
			...storyShots(selected, "desktop-light").map(({ build: side, storyId }) => [side, storyId]),
		])
		.toSorted((a, b) => String(a[1]).localeCompare(String(b[1]), "en"));
}

void test("a story that keeps its file and export is one pair under a new title, with each build's own ID", () => {
	assert.deepEqual(
		rows(
			[exported("ui-button--default", "button", "Default")],
			[exported("actions-button--default", "button", "Default")],
		),
		[
			[
				"paired",
				"actions-button--default",
				["base", "ui-button--default"],
				["head", "actions-button--default"],
			],
		],
	);
	const base = build([exported("ui-button--default", "button", "Default")]);
	const head = build([exported("actions-button--default", "button", "Default")]);
	assert.deepEqual(ids(selectStories(base, head, ["webapp/src/other.ts"])), []);
});

void test("another export, another file or a shared export is never the same story under a new ID", () => {
	assert.deepEqual(
		rows(
			[exported("old--a", "button", "A"), exported("old--b", "card", "B")],
			[exported("new--a", "button", "Other"), exported("new--b", "panel", "B")],
		).map(([presence, id]) => [presence, id]),
		[
			["added", "new--a"],
			["added", "new--b"],
			["removed", "old--a"],
			["removed", "old--b"],
		],
	);
	assert.deepEqual(
		rows(
			[exported("old--a", "button", "A")],
			[exported("one--a", "button", "A"), exported("two--a", "button", "A")],
		).map(([presence, id]) => [presence, id]),
		[
			["removed", "old--a"],
			["added", "one--a"],
			["added", "two--a"],
		],
	);
});

void test("a story that takes another story's old ID is compared with its own past", () => {
	assert.deepEqual(
		rows(
			[exported("x", "button", "A"), exported("y", "card", "A")],
			[exported("y", "button", "A"), exported("x", "card", "A")],
		),
		[
			["paired", "x", ["base", "y"], ["head", "x"]],
			["paired", "y", ["base", "x"], ["head", "y"]],
		],
	);
	assert.deepEqual(
		rows(
			[exported("x", "button", "A")],
			[exported("y", "button", "A"), exported("x", "panel", "A")],
		),
		[
			["added", "x", ["head", "x"]],
			["paired", "y", ["base", "x"], ["head", "y"]],
		],
	);
	// The button is gone, and the card has its ID. Both rows need their own place in the report.
	assert.deepEqual(
		rows([exported("x", "button", "A"), exported("y", "card", "A")], [exported("x", "card", "A")]),
		[
			["removed", "removed:x", ["base", "x"]],
			["paired", "x", ["base", "y"], ["head", "x"]],
		],
	);
});

void test("a story whose file moved still pairs by its ID", () => {
	assert.deepEqual(rows([exported("x", "old/button", "A")], [exported("x", "new/button", "A")]), [
		["paired", "x", ["base", "x"], ["head", "x"]],
	]);
});

void test("names each global input and selects the entire catalog up to the cap", () => {
	const catalog = build(
		Array.from({ length: 151 }, (_, index) =>
			story(`story-${index}`, `./src/story-${index}.stories.tsx`),
		),
	);
	for (const file of [
		"pnpm-lock.yaml",
		"webapp/package.json",
		"webapp/vite.config.ts",
		"webapp/vite.shared.ts",
		"webapp/tsconfig.json",
		"webapp/src/styles.css",
		"webapp/.storybook/preview.tsx",
	]) {
		const selection = selectStories(catalog, catalog, [file, "webapp/src/story-99.stories.tsx"]);
		assert.equal(selection.stories.length, 150);
		assert.equal(selection.stories[0]?.id, "story-99");
		assert.deepEqual(selection.cap, { limit: 150, omitted: 1, globalInputs: [file] });
	}
});

void test("selects the entire catalog for a file that only the preview renders", () => {
	const stories = Array.from({ length: 151 }, (_, index) =>
		story(`story-${index}`, `./src/story-${index}.stories.tsx`),
	);
	const catalog = build(stories, [
		module("./src/mocks/handlers.ts", "./.storybook/preview.tsx"),
		module("./src/mocks/fixtures.ts", "./src/mocks/handlers.ts"),
		module("./src/styles.css", "./.storybook/preview.tsx"),
		module("./src/component.tsx", "./src/story-0.stories.tsx"),
		module("./src/component.module.css", "./src/component.tsx"),
	]);
	// The stats do not record the `@import` of theme-tokens.css in styles.css.
	for (const file of ["webapp/src/mocks/fixtures.ts", "webapp/src/styles/theme-tokens.css"]) {
		const selection = selectStories(catalog, catalog, [file]);
		assert.equal(selection.stories.length, 150, file);
		assert.deepEqual(selection.cap, { limit: 150, omitted: 1, globalInputs: [file] });
	}
	const local = selectStories(catalog, catalog, ["webapp/src/component.module.css"]);
	assert.deepEqual(ids(local), ["story-0"]);
	assert.deepEqual(local.cap.globalInputs, []);
});

void test("caps transitive selection and reports the number of omitted stories", () => {
	const files = Array.from({ length: 151 }, (_, index) => `./src/story-${index}.stories.tsx`);
	const catalog = build(
		files.map((file, index) => story(`story-${index}`, file)),
		[module("./src/primitive.tsx", ...files)],
	);
	const selection = selectStories(catalog, catalog, [
		"webapp/src/primitive.tsx",
		"webapp/src/story-99.stories.tsx",
	]);
	assert.equal(selection.stories.length, 150);
	assert.equal(selection.stories[0]?.id, "story-99");
	assert.deepEqual(selection.cap, { limit: 150, omitted: 1, globalInputs: [] });
});

function fixture(width: number, height: number, changed = 0, gray = 0) {
	const data = Buffer.alloc(width * height * 4, 255);
	for (let index = 0; index < changed * 4; index += 4) {
		data.fill(gray, index, index + 3);
	}
	const png = pngCodec();
	return png.read(png.write({ width, height, data }));
}

void test("uses a per-pixel threshold of 0.1 and requires more than 50 changed pixels", () => {
	const white = fixture(10, 10);
	const subtle = comparePixels(white, fixture(10, 10, 100, 230));
	assert.equal(subtle.changedPixels, 0);
	const visible = comparePixels(white, fixture(10, 10, 51, 229), true);
	assert.equal(visible.changedPixels, 51);
	assert.equal(visible.differs, true);
	assert.deepEqual(visible.diff?.data.subarray(0, 4), Buffer.from([220, 30, 68, 255]));
	assert.equal(comparePixels(white, fixture(10, 10, 50)).differs, false);
});

void test("uses the percentage cutoff when it exceeds 50 pixels", () => {
	const white = fixture(1000, 600);
	assert.equal(comparePixels(white, fixture(1000, 600, 60)).differs, false);
	assert.equal(comparePixels(white, fixture(1000, 600, 61)).differs, true);
});

void test("requests a second pair only if the first pair differs", () => {
	const white = fixture(10, 10);
	const first = comparePixels(white, white);
	const verdict = comparePair(first, () => assert.fail("An unchanged pair requested another shot"));
	assert.equal(verdict, "unchanged");
});

void test("reports a change only if both pairs differ and each build agrees with itself", () => {
	const white = fixture(10, 10);
	const black = fixture(10, 10, 100);
	const gray = fixture(10, 10, 100, 128);
	const first = comparePixels(white, black);
	const compare = (base: typeof white, head: typeof black) =>
		comparePair(first, () => ({
			pairDiffers: comparePixels(base, head).differs,
			baseDiffers: comparePixels(white, base).differs,
			headDiffers: comparePixels(black, head).differs,
		}));
	assert.equal(compare(white, black), "changed");
	assert.equal(compare(gray, black), "unstable");
	assert.equal(compare(white, gray), "unstable");
	assert.equal(compare(white, white), "unstable");
});

void test("each story section keeps its story ID as its anchor, which the PR comment links to", () => {
	const row = {
		id: "ui-button--default",
		title: "UI/Button",
		name: "Default",
		presence: "paired" as const,
		changes: [{ variant: "desktop-light" as const, changedPixels: 120 }],
		unstableVariants: [],
		failures: [],
	};
	assert.match(reviewRow(row), /^<section id="ui-button--default">/u);
	assert.match(reviewRow({ ...row, id: "a&b" }), /^<section id="a&amp;b">/u);
});

void test("the report names the commits it compared, and takes only full SHAs", () => {
	const base = "a".repeat(40);
	const head = "b".repeat(40);
	assert.deepEqual(comparedCommits(base, head), { base, head });
	assert.throws(() => comparedCommits("abc1234", head), /base commit must be a full SHA/u);
	assert.throws(() => comparedCommits(base, "HEAD"), /head commit must be a full SHA/u);
});

void test("a picture's page reads a fixed date and keeps its own animation clocks", async () => {
	const page = createContext({ setTimeout: () => 0 });
	runInContext(
		`var window = globalThis;
		var performance = { now: () => 5 };
		var requestAnimationFrame = () => 7;
		var clocks = [performance, performance.now, requestAnimationFrame];`,
		page,
	);
	await openCaptureContext(
		{
			// A stand-in with init scripts only: a call to Playwright's `context.clock` fails here.
			newContext: async () => ({
				addInitScript: async (script: unknown, argument: unknown) => {
					runInContext(`(${String(script)})(${JSON.stringify(argument)})`, page);
					return {
						dispose: async () => undefined,
						[Symbol.asyncDispose]: async () => undefined,
					};
				},
			}),
		},
		false,
	);

	const read = (source: string): unknown => runInContext(source, page);
	const fixed = Date.parse("2026-12-02T10:00:00Z");
	assert.equal(read("Date.now()"), fixed);
	assert.equal(read("new Date().getTime()"), fixed);
	assert.equal(read("new Date(0).getTime()"), 0);
	assert.equal(read("new Date() instanceof Date"), true);
	assert.equal(
		read(
			"[performance, performance.now, requestAnimationFrame].every((each, i) => each === clocks[i])",
		),
		true,
	);
});
