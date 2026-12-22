import assert from "node:assert/strict";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { measure, readTable } from "./check-webapp-areas.ts";
import { baselineIds } from "./lib/debt-ratchet.ts";
import { areaPath, inAreaDebt, inAreaPaths } from "./lib/webapp-area-paths.ts";

const AREAS = {
	base: { components: ["ui"] },
	practices: { components: ["guide", "admin/editor"], hooks: ["use-guide"] },
	reviews: { components: ["profile"], lib: ["profile-links"] },
};
const BASE_FILES = {
	"components/ui/button.tsx": "export const Button = 1;",
	"components/guide/Guide.tsx": "export const Guide = 1;",
	"components/admin/editor/Editor.tsx": "export const Editor = 1;",
	"components/profile/Profile.tsx": "export const Profile = 1;",
	"hooks/use-guide.ts": "export const useGuide = 1;",
	"lib/profile-links.ts": "export const link = 1;",
};

function debt(files: Record<string, string>, areas: unknown = AREAS): string[] {
	const root = mkdtempSync(path.join(tmpdir(), "webapp-areas-"));
	try {
		for (const [file, source] of Object.entries(files)) {
			const target = path.join(root, "webapp/src", file);
			mkdirSync(path.dirname(target), { recursive: true });
			writeFileSync(target, source);
		}
		return [...measure(root, readTable(areas, "areas.json")).keys()];
	} finally {
		rmSync(root, { recursive: true, force: true });
	}
}

void test("an area imports itself and the shared base, and a route imports any area", () => {
	assert.deepEqual(
		debt({
			...BASE_FILES,
			"components/guide/Guide.tsx":
				'import { Button } from "@/components/ui/button"; import { useGuide } from "@/hooks/use-guide";',
			"routes/index.tsx":
				'import { Guide } from "@/components/guide/Guide"; import { Profile } from "@/components/profile/Profile";',
		}),
		[],
	);
});

void test("static, type-only, lazy, re-exported and relative imports of another area are debt", () => {
	for (const source of [
		'import { Guide } from "@/components/guide/Guide";',
		'import type { Guide } from "@/components/guide/Guide";',
		'const load = () => import("@/components/guide/Guide");',
		'export { Guide } from "@/components/guide/Guide";',
		'export * from "../guide/Guide";',
		'type Props = import("@/components/guide/Guide").Props;',
		'let guide: typeof import("../guide/Guide");',
		'const load = () => import(/* @vite-ignore */ "../guide/Guide");',
	]) {
		assert.deepEqual(
			debt({ ...BASE_FILES, "components/profile/Profile.tsx": source }),
			["reviews>practices:Profile>Guide"],
			source,
		);
	}
});

void test("the shared base imports no area, and a story's import stays apart from a product import", () => {
	const source = 'import { Guide } from "@/components/guide/Guide";';
	assert.deepEqual(
		debt({
			...BASE_FILES,
			"components/ui/button.tsx": source,
			"components/ui/button.stories.tsx": source,
			"hooks/use-anything.ts": 'import { link } from "@/lib/profile-links";',
			"runtime/start.ts": 'import { link } from "@/lib/profile-links";',
		}),
		[
			"base>practices:button.stories>Guide",
			"base>practices:button>Guide",
			"base>reviews:start>profile-links",
			"base>reviews:use-anything>profile-links",
		],
	);
});

void test("a move into its area keeps every id", () => {
	const guide = 'import { Editor } from "@/components/admin/editor/Editor";';
	const editor = 'import { Guide } from "@/components/guide/Guide";';
	const before = debt({
		...BASE_FILES,
		"components/guide/Guide.tsx": guide,
		"components/admin/editor/Editor.tsx": editor,
		"components/profile/Profile.tsx": editor,
	});
	const { "components/admin/editor/Editor.tsx": _editor, ...rest } = BASE_FILES;
	const after = debt(
		{
			...rest,
			"components/guide/Guide.tsx":
				'import { Editor } from "@/areas/practices/admin/editor/Editor";',
			"areas/practices/admin/editor/Editor.tsx": editor,
			"components/profile/Profile.tsx": editor,
		},
		{ ...AREAS, practices: { components: ["guide"], hooks: ["use-guide"] } },
	);
	assert.deepEqual(before, ["practices:admin/editor<>guide", "reviews>practices:Profile>Guide"]);
	assert.deepEqual(after, before);
});

void test("an import in a comment or a string is no import", () => {
	assert.deepEqual(
		debt({
			...BASE_FILES,
			"components/profile/Profile.tsx": `// import("../guide/Guide")\nconst text = 'import("../guide/Guide")';`,
		}),
		[],
	);
});

void test("a stray file needs no place", () => {
	assert.deepEqual(
		debt({
			...BASE_FILES,
			"components/.DS_Store": "",
			"components/README.md": "",
			"areas/.DS_Store": "",
		}),
		[],
	);
});

void test("a style sheet or image of another area is debt", () => {
	assert.deepEqual(
		debt({
			...BASE_FILES,
			"components/guide/guide.module.css": "",
			"components/guide/guide.svg": "",
			"components/guide/icon.svg": "",
			"components/profile/Profile.tsx":
				'import s from "@/components/guide/guide.module.css"; import "../guide/guide.svg"; import icon from "../guide/icon.svg?raw";',
		}),
		[
			"reviews>practices:Profile>guide.module.css",
			"reviews>practices:Profile>guide.svg",
			"reviews>practices:Profile>icon.svg",
		],
	);
});

void test("folders of one area may import each other in one direction, and a story does not count", () => {
	const editor = 'import { Editor } from "@/components/admin/editor/Editor";';
	const guide = 'import { Guide } from "@/components/guide/Guide";';
	const cases: Record<string, string>[] = [
		{ "components/guide/Guide.tsx": editor, "components/admin/editor/Editor.stories.tsx": guide },
		{ "components/admin/editor/Editor.tsx": guide, "components/guide/Guide.stories.tsx": editor },
	];
	for (const files of cases) {
		assert.deepEqual(debt({ ...BASE_FILES, ...files }), []);
	}
});

void test("an area that has moved completely keeps its name in the table", () => {
	const {
		"components/profile/Profile.tsx": _profile,
		"lib/profile-links.ts": _links,
		...rest
	} = BASE_FILES;
	const source = 'import { Guide } from "@/components/guide/Guide";';
	assert.deepEqual(
		debt(
			{
				...rest,
				"areas/reviews/profile/Profile.tsx": source,
				"areas/reviews/hooks/use-profile.ts": "",
			},
			{ ...AREAS, reviews: {} },
		),
		["reviews>practices:Profile>Guide"],
	);
});

void test("a folder that holds only images takes an entry", () => {
	assert.deepEqual(
		debt(
			{
				...BASE_FILES,
				"components/art/logo.svg": "",
				"components/profile/Profile.tsx": 'import logo from "@/components/art/logo.svg";',
			},
			{ ...AREAS, base: { components: ["ui", "art"] } },
		),
		[],
	);
});

void test("a second import between modules of the same names is its own debt", () => {
	const source = 'import { Guide } from "@/components/guide/Guide";';
	assert.deepEqual(
		debt({
			...BASE_FILES,
			"components/profile/Profile.tsx": source,
			"components/profile/detail/Profile.tsx": source,
		}),
		["reviews>practices:Profile>Guide", "reviews>practices:Profile>Guide#2"],
	);
});

void test("the table covers every component folder once and names nothing that is gone", () => {
	assert.throws(
		() => debt({ ...BASE_FILES, "components/new/New.tsx": "" }),
		/add components\/new to an area/u,
	);
	assert.throws(
		() => debt({ ...BASE_FILES, "areas/unknown/New.tsx": "" }),
		/has no area "unknown"/u,
	);
	assert.throws(() => debt({ ...BASE_FILES, "areas/base/New.tsx": "" }), /has no area "base"/u);
	assert.throws(() => debt({ ...BASE_FILES, "lib/broken.ts": "import {" }), /lib\/broken\.ts/u);
	const { "hooks/use-guide.ts": _hook, ...rest } = BASE_FILES;
	assert.throws(() => debt(rest), /hooks\/use-guide matches no file/u);
	assert.throws(
		() => readTable({ a: { lib: ["x"] }, b: { lib: ["x"] } }, "areas.json"),
		/lib\/x has two areas/u,
	);
});

void test("the move gives each file one new place and leaves the shared base", () => {
	assert.equal(areaPath("components/teams/Team.tsx"), "areas/workspaces/teams/Team.tsx");
	assert.equal(areaPath("components/site/landing/Hero.tsx"), "areas/site/landing/Hero.tsx");
	assert.equal(
		areaPath("lib/conversation-copy.test.ts"),
		"areas/mentor/lib/conversation-copy.test.ts",
	);
	assert.equal(
		areaPath("components/practice-vocabulary/coverage-mark-defs.ts"),
		"areas/reviews/review-coverage/coverage-mark-defs.ts",
	);
	assert.equal(areaPath("components/ui/button.tsx"), "components/ui/button.tsx");
	const card = "areas/mentor/feedback/PracticeDetailLevel.stories.tsx";
	assert.equal(areaPath("components/practice-profile/PracticeDetailLevel.stories.tsx"), card);
	assert.equal(areaPath("areas/reviews/practice-profile/PracticeDetailLevel.stories.tsx"), card);
	assert.equal(areaPath(card), card);
	assert.equal(
		areaPath("areas/reviews/practice-profile/PracticeObservations.tsx"),
		"areas/reviews/practice-profile/PracticeObservations.tsx",
	);
	assert.equal(
		inAreaPaths('"@/components/teams/Team" "components/teams/Team" "@/components/ui/button"'),
		'"@/areas/workspaces/teams/Team" "components/teams/Team" "@/components/ui/button"',
	);
});

const teamDebt = (id: string) =>
	JSON.stringify([{ id, owner: "teams", reason: "r", removeWhen: "w" }]);

void test("the move renames areas once", () => {
	const after = inAreaDebt(teamDebt("teams>conversation:Team>conversation"));
	const ids = baselineIds(after, "debt.json");
	assert.deepEqual(ids, ["workspaces>mentor:Team>conversation"]);
	assert.equal(inAreaDebt(after), after);
	const paid = teamDebt("workspaces>mentor:Team>conversation");
	assert.equal(inAreaDebt(paid), paid);
});
