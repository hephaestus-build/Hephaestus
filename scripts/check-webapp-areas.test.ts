import assert from "node:assert/strict";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { measure } from "./check-webapp-areas.ts";

const guide = "areas/practices/guide/Guide.tsx";
const profile = "areas/reviews/profile/Profile.tsx";
const editor = "areas/practices/admin/editor/Editor.tsx";
const catalog = "areas/practices/admin/catalog/index.ts";
const useGuide = 'import { Guide } from "@/areas/practices/guide/Guide";';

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
			[guide]: 'import "@/components/ui/button"; import "@/areas/practices/hooks/use-guide";',
			"areas/practices/hooks/use-guide.ts": "",
			"components/ui/button.tsx": "",
			[profile]: "",
			"routes/index.tsx": `${useGuide}import "@/areas/reviews/profile/Profile";`,
			"areas/.DS_Store": "",
		}),
		[],
	);
});

void test("a dependency on another area is rejected in each form", () => {
	for (const source of [
		useGuide,
		'import type { Guide } from "@/areas/practices/guide/Guide";',
		'const load = () => import("@/areas/practices/guide/Guide");',
		'export { Guide } from "@/areas/practices/guide/Guide";',
		'export * from "../../practices/guide/Guide";',
		'type Props = import ("@/areas/practices/guide/Guide").Props;',
		'let guide: typeof import("../../practices/guide/Guide");',
		'const load = () => import(/* @vite-ignore */ "../../practices/guide/Guide");',
		"const load = () => import /* chunk */ (`@/areas/practices/guide/Guide`);",
		'import "@/areas/practices/guide/Guide.js";',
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
			[profile]: `// ${useGuide}\nconst text = 'import("@/areas/practices/guide/Guide")';`,
		}),
		[],
	);
});

void test("an index file, style sheet or image still has an owner", () => {
	const css = "areas/practices/guide/guide.module.css";
	const svg = "areas/practices/guide/icon.svg";
	assert.deepEqual(
		violations({
			[css]: "",
			[svg]: "",
			[catalog]: "",
			[profile]:
				'import "@/areas/practices/admin/catalog"; import "@/areas/practices/guide/guide.module.css"; import icon from "../../practices/guide/icon.svg?raw";',
		}),
		[catalog, css, svg].map((file) => `${profile} imports ${file}`),
	);
});

void test("a production cycle can pass through several features, including two admin features", () => {
	const useEditor = 'import "@/areas/practices/admin/editor/Editor";';
	const useCatalog = 'import "@/areas/practices/admin/catalog";';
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
			"areas/practices/guide/Guide.stories.tsx": useEditor,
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
		[mark]: "",
		[view]: 'import "@/integrations/github/components/Mark";',
		[base]: 'const view=import("@/integrations/gitlab/items/issue/Issue");',
	};
	assert.deepEqual(violations(files), [`${base} imports ${view}`, `${view} imports ${mark}`]);
});
