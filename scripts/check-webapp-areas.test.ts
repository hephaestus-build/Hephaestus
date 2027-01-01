import assert from "node:assert/strict";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { measure } from "./check-webapp-areas.ts";

const guide = "areas/learning/guide/Guide.tsx";
const profile = "areas/reviews/checks/history/Profile.tsx";
const editor = "areas/learning/admin/editor/Editor.tsx";
const catalog = "areas/learning/catalog/admin/index.ts";
const useGuide = 'import { Guide } from "@/areas/learning/guide/Guide";';

function violations(files: Record<string, string>) {
	const root = mkdtempSync(path.join(tmpdir(), "webapp-areas-"));
	try {
		for (const [file, source] of Object.entries(files)) {
			const target = path.join(root, "webapp/src", file);
			mkdirSync(path.dirname(target), { recursive: true });
			writeFileSync(target, source);
		}
		return measure(root);
	} finally {
		rmSync(root, { recursive: true, force: true });
	}
}

void test("routes combine areas and features can import shared code and their own area", () => {
	assert.deepEqual(
		violations({
			[guide]: 'import "@/components/ui/button"; import "@/areas/learning/hooks/use-guide";',
			"areas/learning/hooks/use-guide.ts": "",
			"components/ui/button.tsx": "",
			[profile]: "",
			"routes/index.tsx": `${useGuide}import "@/areas/reviews/checks/history/Profile";`,
			"areas/.DS_Store": "",
		}),
		[],
	);
});

void test("a dependency on another area is rejected in each form", () => {
	for (const source of [
		useGuide,
		'import type { Guide } from "@/areas/learning/guide/Guide";',
		'const load = () => import("@/areas/learning/guide/Guide");',
		'export { Guide } from "@/areas/learning/guide/Guide";',
		'export * from "../../practices/guide/Guide";',
		'type Props = import ("@/areas/learning/guide/Guide").Props;',
		'let guide: typeof import("../../practices/guide/Guide");',
		'const load = () => import(/* @vite-ignore */ "../../practices/guide/Guide");',
		"const load = () => import /* chunk */ (`@/areas/learning/guide/Guide`);",
		'import "@/areas/learning/guide/Guide.js";',
	]) {
		assert.deepEqual(
			violations({ [guide]: "", [profile]: source }),
			[`${profile} imports ${guide}`],
			source,
		);
	}
});

void test("the file path identifies violations even in stories, tests and modules with identical names", () => {
	const files = [
		"components/ui/button.tsx",
		"components/ui/button.stories.tsx",
		"hooks/use-guide.ts",
		"lib/name.test.ts",
		"runtime/start.ts",
		profile,
		"areas/reviews/detail/Profile.tsx",
	];
	assert.deepEqual(
		violations({ [guide]: "", ...Object.fromEntries(files.map((file) => [file, useGuide])) }),
		files.toSorted().map((file) => `${file} imports ${guide}`),
	);
});

void test("comments and strings are not imports", () => {
	assert.deepEqual(
		violations({
			[guide]: "",
			[profile]: `// ${useGuide}\nconst text = 'import("@/areas/learning/guide/Guide")';`,
		}),
		[],
	);
});

void test("an index file, style sheet or image still has an owner", () => {
	const css = "areas/learning/guide/guide.module.css";
	const svg = "areas/learning/guide/icon.svg";
	assert.deepEqual(
		violations({
			[css]: "",
			[svg]: "",
			[catalog]: "",
			[profile]:
				'import "@/areas/learning/catalog/admin"; import "@/areas/learning/guide/guide.module.css"; import icon from "../../practices/guide/icon.svg?raw";',
		}),
		[catalog, css, svg].map((file) => `${profile} imports ${file}`),
	);
});

void test("a production cycle can pass through several features, including two admin features", () => {
	const useEditor = 'import "@/areas/learning/admin/editor/Editor";';
	const useCatalog = 'import "@/areas/learning/catalog/admin";';
	assert.deepEqual(violations({ [editor]: useGuide, [guide]: useEditor }), [
		"Circular dependency: practices/admin/editor -> practices/guide -> practices/admin/editor",
	]);
	assert.deepEqual(violations({ [editor]: useGuide, [guide]: useCatalog, [catalog]: useEditor }), [
		"Circular dependency: practices/admin/catalog -> practices/admin/editor -> practices/guide -> practices/admin/catalog",
	]);
	assert.deepEqual(
		violations({
			[editor]: useGuide,
			[guide]: "",
			"areas/learning/guide/Guide.stories.tsx": useEditor,
		}),
		[],
	);
});

void test("reject an unknown area or a file that cannot be parsed", () => {
	for (const area of ["base", "unknown"]) {
		assert.throws(() => violations({ [`areas/${area}/New.tsx`]: "" }), /unknown product area/u);
	}
	assert.throws(() => violations({ "lib/broken.ts": "import {" }), /lib\/broken\.ts/u);
});

void test("a pattern composes a primitive, never the reverse", () => {
	const button = "components/ui/button.tsx";
	const pattern = "components/patterns/forms/Save.tsx";
	const files = { [pattern]: 'import "@/components/ui/button";' };
	assert.deepEqual(violations({ ...files, [button]: "" }), []);
	for (const source of [
		'import "../patterns/forms/Save";',
		'export * from "@/components/patterns/forms/Save";',
	]) {
		assert.deepEqual(violations({ ...files, [button]: source }), [`${button} imports ${pattern}`]);
	}
});

void test("shared components must have a layer and patterns must have a task", () => {
	for (const file of [
		"common/Save.tsx",
		"layout/Save.tsx",
		"Save.tsx",
		"patterns/Save.tsx",
		"patterns/misc/Save.tsx",
		"patterns/practice-vocabulary/Save.tsx",
	]) {
		assert.throws(
			() => violations({ [`components/${file}`]: "" }),
			/unknown (?:component layer|pattern group)/u,
		);
	}
});

void test("tools cannot import each other and the base cannot import a tool", () => {
	const view = "integrations/gitlab/items/issue/Issue.tsx";
	const mark = "integrations/github/components/Mark.tsx";
	const base = "components/patterns/status/Status.tsx";
	const files = {
		"integrations/github/tool.ts": "",
		"integrations/gitlab/tool.ts": "",
		[mark]: "",
		[view]: 'import "@/integrations/github/components/Mark";',
		[base]: 'const view=import("@/integrations/gitlab/items/issue/Issue");',
	};
	assert.deepEqual(violations(files), [`${base} imports ${view}`, `${view} imports ${mark}`]);
});

const quillroom = {
	"integrations/quillroom/tool.ts":
		'export const tool = { provider: "QUILL_ROOM", name: "Quillroom" } as const;',
	"integrations/quillroom/Mark.tsx": "export const Mark = () => <span>Quillroom</span>;",
};

void test("the integration declaration identifies the tool even in a route or shared integration", () => {
	for (const from of [
		"routes/_authenticated/w/$workspaceSlug/activity.tsx",
		"areas/context/queries/activity/Row.tsx",
		"areas/organizations/membership/admin/onboarding/Start.tsx",
		"areas/mentoring/conversations/Message.tsx",
		"integrations/citations/Excerpt.tsx",
		profile,
		guide,
	]) {
		const source = 'export { Mark } from "@/integrations/quillroom/Mark";';
		assert.deepEqual(violations({ ...quillroom, [from]: source }), [
			`${from} imports integrations/quillroom/Mark.tsx`,
		]);
	}
});

void test("shared copy and marks belong to the declared tool", () => {
	for (const source of [
		"const view = <span>Open in Quillroom</span>",
		'const view = <button aria-label="Connect Quillroom" />',
		`const text = \`See \${item} on Quillroom.\``,
		'const name = "Quillroom"',
		"const icon = <QuillroomMark />",
		"const icon = <Quillroom />",
		'import { QuillroomIcon as Logo } from "icons";',
		"const logo = siQuillroom",
	]) {
		const file = "lib/commands/search.tsx";
		assert.equal(violations({ ...quillroom, [file]: source }).length, 1, source);
	}
});

void test("comparisons and maps use the declaration's wire value or folder", () => {
	for (const source of [
		'const yes = item.origin.provider === "QUILL_ROOM"',
		'const yes = "quillroom" !== provider',
		"const yes = provider === Provider.QUILL_ROOM",
		"const yes = provider === `QUILL_ROOM`",
		'switch (provider) { case "QUILL_ROOM": break; }',
		"const labels = { QUILL_ROOM: title }",
		'const labels = { ["QUILL_ROOM"]: title }',
		'const labels = new Map([["QUILL_ROOM", title]])',
		'labels.set("QUILL_ROOM", title)',
		'const yes = ["QUILL_ROOM"].includes(provider)',
	]) {
		assert.deepEqual(
			violations({ ...quillroom, [profile]: source }),
			[`${profile}:1 tool branch or map`],
			source,
		);
	}
});

void test("only the tool owns presentation, while routes, payloads and examples can identify it", () => {
	const example = 'const item = { provider: "QUILL_ROOM", name: "Quillroom" };';
	assert.deepEqual(
		violations({
			...quillroom,
			"integrations/quillroom/Card.tsx": `import { Mark } from "./Mark";${example}`,
			"integrations/citations/fixtures.ts": example,
			"areas/context/queries/activity/Row.stories.tsx": example,
			"routes/activity.test.tsx": example,
			"api/types.gen.ts": example,
			"routes/index.tsx": `
			// QuillroomMark and provider === "QUILL_ROOM"
			const data = { provider: "QUILL_ROOM", path: "/docs/Quillroom/install" };
			const setup = { QUILL_ROOM: "/workspaces/new/quillroom" };
			const link = <a href={REPOSITORY_URL}>Quillroom</a>;
			const code = "QuillroomSettings";
			const asset = "Quillroom.svg";
		`,
		}),
		[],
	);
});
