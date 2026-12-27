import assert from "node:assert/strict";
import { mkdir, mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { catalogGaps, docsGaps, measure } from "./check-primitive-stories.ts";

const UI = "webapp/src/components/ui";
const COMPONENT = "function Card() { return null; }\nexport { Card };\n";

async function measureTree(files: Record<string, string>) {
	const root = await mkdtemp(path.join(tmpdir(), "primitive-stories-"));
	try {
		await mkdir(path.join(root, UI), { recursive: true });
		for (const [name, source] of Object.entries(files)) {
			await writeFile(path.join(root, UI, name), source);
		}
		return await measure(root);
	} finally {
		await rm(root, { recursive: true, force: true });
	}
}

void test("a primitive with a documented story passes", async () => {
	const result = await measureTree({
		"tabs.tsx": DOCUMENTED,
		"tabs.stories.tsx": DOCUMENTED_STORY,
	});
	assert.deepEqual(result, { primitives: ["tabs"], missing: [], undocumented: [] });
});

void test("a primitive with no story fails", async () => {
	const result = await measureTree({ "card.tsx": COMPONENT });
	assert.deepEqual(result.missing, ["card"]);
});

void test("UI SDK parts in a TypeScript module need a library entry and a story", async () => {
	const result = await measureTree({
		"index-links.ts": "export const {Root: IndexLinks, Link: IndexLink} = createParts(indexLinks);",
		"chip.ts": "export const Chip = parts.Root;",
		"chip.test.ts": "export const Unrelated = 1;",
	});
	assert.deepEqual(result.missing, ["chip", "index-links"]);
});

void test("a gallery story does not count for a primitive", async () => {
	const result = await measureTree({ "card.tsx": COMPONENT, "motion.stories.tsx": "" });
	assert.deepEqual(result.missing, ["card"]);
});

void test("a module that exports no component is not a primitive", async () => {
	const result = await measureTree({
		"part-class.tsx": "export const PART_CLASS = 'x';\nexport function partClass() {}\n",
	});
	assert.deepEqual(result.primitives, []);
});

void test("the library has no missing stories or documentation gaps", async () => {
	const result = await measure(path.resolve(import.meta.dirname, ".."));
	assert.ok(result.primitives.length > 0);
	assert.deepEqual(result.missing, []);
	assert.deepEqual(result.undocumented, []);
});

const DOCUMENTED = `import { Tabs as TabsPrimitive } from "@ui-sdk/react/tabs";
/**
 * Panels behind a row of tabs.
 *
 * **Use it** to show one of a few views of the same thing.
 * **Not for** steps of a task: use a stepper.
 *
 * [UI SDK](https://ui-sdk.dev/docs/react/components/tabs)
 */
function Tabs() { return null; }
function TabsList() { return null; }
export { Tabs, TabsList };
`;
const DOCUMENTED_STORY = `const meta = preview.meta({
	component: Tabs,
	subcomponents: { TabsList },
});
export const Default = meta.story({ play: async ({ canvas }) => { await checkPattern(canvas.getByRole("tablist"), "tabs"); } });
export const DarkMode = meta.story({ globals: { theme: "dark" } });
`;

void test("a typed preview keeps its component metadata", () => {
	const typed = DOCUMENTED_STORY.replace(
		"preview.meta",
		'preview.type<{ args: Pick<TabsProps, "variant"> }>().meta',
	);
	assert.deepEqual(docsGaps(DOCUMENTED, typed, ["Tabs", "TabsList"]), []);
});

void test("a primitive that meets the docs standard has no gaps", () => {
	assert.deepEqual(docsGaps(DOCUMENTED, DOCUMENTED_STORY, ["Tabs", "TabsList"]), []);
});

void test("each checked part of the docs standard is reported when it is missing", () => {
	const story = DOCUMENTED_STORY.replace("\tsubcomponents: { TabsList },\n", "")
		.replace('globals: { theme: "dark" }', "args: {}")
		.replace('await checkPattern(canvas.getByRole("tablist"), "tabs");', "");
	const source = DOCUMENTED.replace(" * **Not for** steps of a task: use a stepper.\n", "").replace(
		"https://ui-sdk.dev/docs/react/components/tabs",
		"https://example.invalid",
	);
	assert.deepEqual(docsGaps(source, story, ["Tabs", "TabsList"]), [
		"the JSDoc of Tabs has no **Use it** and **Not for** lines",
		"subcomponents does not name TabsList",
		"the JSDoc of Tabs has no link to its UI SDK docs",
		'no story sets globals: { theme: "dark" }',
		"no play drives the keyboard (checkPattern, userEvent.keyboard or userEvent.tab)",
	]);
});

void test("the JSDoc counts only on the component that the meta names", () => {
	const story = DOCUMENTED_STORY.replace("component: Tabs,", "component: TabsList,").replace(
		"subcomponents: { TabsList }",
		"subcomponents: { Tabs }",
	);
	assert.deepEqual(docsGaps(DOCUMENTED, story, ["Tabs", "TabsList"]), [
		"the JSDoc of TabsList has no **Use it** and **Not for** lines",
		"the JSDoc of TabsList has no link to its UI SDK docs",
	]);
});

void test("owned markup needs no SDK link, and a part nobody operates needs no keyboard play", () => {
	const owned = DOCUMENTED.replace(
		'import { Tabs as TabsPrimitive } from "@ui-sdk/react/tabs";',
		"",
	);
	const story = DOCUMENTED_STORY.replace(
		'await checkPattern(canvas.getByRole("tablist"), "tabs");',
		"",
	);
	const ownedSource = owned.replace(
		"https://ui-sdk.dev/docs/react/components/tabs",
		"https://example.invalid",
	);
	assert.deepEqual(docsGaps(ownedSource, story, ["Tabs", "TabsList"]), []);
	const meter = DOCUMENTED.replace("@ui-sdk/react/tabs", "@ui-sdk/react/meter");
	assert.deepEqual(docsGaps(meter, story, ["Tabs", "TabsList"]), []);
});

void test("an empty story file leaves its component undocumented", async () => {
	const result = await measureTree({ "card.tsx": COMPONENT, "card.stories.tsx": "" });
	assert.deepEqual(
		result.undocumented.map(({ primitive }) => primitive),
		["card"],
	);
});

void test("the library reports missing, stale and duplicate entries even when the totals match", () => {
	assert.deepEqual(catalogGaps(["ToastHost", "date-input"], ["Toast Host", "Date Input"]), []);
	assert.deepEqual(catalogGaps(["select", "tabs", "toggle"], ["Tabs", "Tabs", "Tab List"]), [
		"Duplicate primitive in the library: Tabs",
		"Unknown primitive in the library: Tab List",
		"Missing library preview for select",
		"Missing library preview for toggle",
	]);
});
