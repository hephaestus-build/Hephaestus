import assert from "node:assert/strict";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { measure } from "./check-webapp-areas.ts";
import { operationIds } from "./lib/web-imports.ts";

import { moduleGraph } from "./lib/module-graph.ts";
import { project, upwardImport } from "./web-modules.ts";

void test("module paths need a purpose and direct, previously declared dependencies", () => {
	const root = "first\t-\tFirst";
	for (const row of [
		root,
		"# comment",
		"bad\tfirst\t",
		"bad\tfirst\tBad\textra",
		"second\tunknown\tSecond",
		"second\tsecond\tSecond",
		"first/part\t-\tBad",
		"second\tfirst first\tBad",
	]) {
		assert.throws(() => moduleGraph(`${root}\n${row}`));
	}
	const graph = moduleGraph(`${root}\nsecond\tfirst\tSecond\nthird\tsecond\tThird\n`);
	assert.deepEqual(graph.get("third"), new Set(["second"]));
	assert.ok(upwardImport("notifications/subscriptions", "notifications/delivery"));
	assert.ok(!upwardImport("notifications/delivery", "notifications/subscriptions"));
	assert.ok(upwardImport("accounts", "context"));
	assert.ok(!upwardImport("context", "accounts"));
});

const guide = "areas/learning/competencies/Guide.tsx";
const profile = "areas/profile/preferences/Profile.tsx";
const editor = "areas/learning/material/Editor.tsx";
const catalog = "areas/learning/catalog/index.ts";
const useGuide = 'import { Guide } from "@/areas/learning/competencies/Guide";';

function violations(files: Record<string, string>, controllers: Record<string, string> = {}) {
	const root = mkdtempSync(path.join(tmpdir(), "webapp-areas-"));
	try {
		for (const [file, source] of Object.entries(files)) {
			const target = path.join(root, "webapp/src", file);
			mkdirSync(path.dirname(target), { recursive: true });
			writeFileSync(target, source);
		}
		for (const [file, source] of Object.entries(controllers)) {
			const target = path.join(
				root,
				"server/application/src/main/java/de/tum/cit/aet/hephaestus",
				file,
			);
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
			[guide]:
				'import "@/components/ui/button"; import "@/areas/learning/competencies/hooks/use-guide";',
			"areas/learning/competencies/hooks/use-guide.ts": "",
			"components/ui/button.tsx": "",
			[profile]: "",
			"routes/index.tsx": `${useGuide}import "@/areas/profile/preferences/Profile";`,
			"areas/.DS_Store": "",
		}),
		[],
	);
});

void test("a dependency on another area is rejected in each form", () => {
	for (const source of [
		useGuide,
		'import type { Guide } from "@/areas/learning/competencies/Guide";',
		'const load = () => import("@/areas/learning/competencies/Guide");',
		'export { Guide } from "@/areas/learning/competencies/Guide";',
		'export * from "../../learning/competencies/Guide";',
		'type Props = import ("@/areas/learning/competencies/Guide").Props;',
		'let guide: typeof import("../../learning/competencies/Guide");',
		'const load = () => import(/* @vite-ignore */ "../../learning/competencies/Guide");',
		"const load = () => import /* chunk */ (`@/areas/learning/competencies/Guide`);",
		'import "@/areas/learning/competencies/Guide.js";',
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
		"areas/reviews/runs/Profile.tsx",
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
			[profile]: `// ${useGuide}\nconst text = 'import("@/areas/learning/competencies/Guide")';`,
		}),
		[],
	);
});

void test("an index file, style sheet or image still has an owner", () => {
	const css = "areas/learning/competencies/guide.module.css";
	const svg = "areas/learning/competencies/icon.svg";
	assert.deepEqual(
		violations({
			[css]: "",
			[svg]: "",
			[catalog]: "",
			[profile]:
				'import "@/areas/learning/catalog"; import "@/areas/learning/competencies/guide.module.css"; import icon from "../../learning/competencies/icon.svg?raw";',
		}),
		[catalog, css, svg].map((file) => `${profile} imports ${file}`),
	);
});

void test("a production cycle can pass through several parts of an area", () => {
	const useEditor = 'import "@/areas/learning/material/Editor";';
	const useCatalog = 'import "@/areas/learning/catalog";';
	assert.deepEqual(violations({ [editor]: useGuide, [guide]: useEditor }), [
		"Circular dependency: learning/competencies -> learning/material -> learning/competencies",
	]);
	assert.deepEqual(violations({ [editor]: useGuide, [guide]: useCatalog, [catalog]: useEditor }), [
		"Circular dependency: learning/catalog -> learning/material -> learning/competencies -> learning/catalog",
	]);
	assert.deepEqual(
		violations({
			[editor]: useGuide,
			[guide]: "",
			"areas/learning/competencies/Guide.stories.tsx": useEditor,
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
		"areas/context/items/activity/Row.tsx",
		"areas/organizations/membership/admin/onboarding/Start.tsx",
		"areas/mentoring/conversations/Message.tsx",
		"domain/evidence/Excerpt.tsx",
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
		const file = "app/shell/commands/search.tsx";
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
			"domain/evidence/fixtures.ts": example,
			"areas/context/items/activity/Row.stories.tsx": example,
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

void test("a domain view stays below areas and a pattern stays below domain and API types", () => {
	const item = "domain/items/Item.tsx";
	const status = "components/patterns/status/Status.tsx";
	const types = "api/types.gen.ts";
	assert.deepEqual(
		violations({
			[item]: useGuide,
			[guide]: "",
			[types]: "",
			[status]: 'import type { Item } from "@/api/types.gen"; import("/src/domain/items/Item");',
		}),
		[`${status} imports ${types}`, `${status} imports ${item}`, `${item} imports ${guide}`],
	);
});

void test("only the lookup can discover tools and artwork stays lazy", () => {
	const from = "domain/integrations/artwork.ts";
	const wrong = "domain/items/table.ts";
	const lazy = 'import.meta.glob("../../integrations/*/artwork.ts")';
	assert.deepEqual(violations({ [from]: lazy }), []);
	for (const [file, source] of [
		[wrong, lazy],
		[from, 'import.meta.glob("../../integrations/*/artwork.ts", { eager: true })'],
	] as const) {
		assert.deepEqual(violations({ [file]: source }), [`${file} has an invalid tool lookup`]);
	}
});

void test("a tool defers previews, including through re-exports", () => {
	const entry = "integrations/example/integration.ts";
	const preview = "integrations/example/components/Preview.tsx";
	const check = (source: string) => violations({ [entry]: source, [preview]: "" });
	assert.deepEqual(
		check(
			'import type { Props } from "./components/Preview"; const load=()=>import("./components/Preview");',
		),
		[],
	);
	for (const source of [
		'import "./components/Preview";',
		'export * from "./components/Preview";',
	]) {
		assert.deepEqual(check(source), [`${entry} eagerly imports ${preview}`]);
	}
});

void test("a new area folder and a new domain folder need an owner", () => {
	assert.deepEqual(
		violations({ "areas/accounts/hooks/example.ts": "", "domain/unknown/Example.tsx": "" }),
		[
			"areas/accounts/hooks/example.ts has no area part",
			"domain/unknown/Example.tsx has no domain owner",
		],
	);
});

void test("a module owns all its operations, and while its area has files only the parts that moved own theirs", () => {
	const java = "../../server/application/src/main/java/de/tum/cit/aet/hephaestus/learning";
	const list = "areas/reviews/runs/Runs.ts";
	const controllers = {
		[`${java}/entry/EntryController.java`]: '@Operation(operationId = "getEntry")',
		[`${java}/practice/PracticeController.java`]: '@Operation(operationId = "getPractice")',
		[`${java}/LearningController.java`]: '@Operation(operationId = "getLearning")',
		"api/sdk.gen.ts": "",
	};
	const read = 'import { getEntry } from "@/api/sdk.gen";';
	const checks = "areas/reviews/checks/Checks.ts";
	const moved = {
		...controllers,
		"modules/learning/entry/use-entry.ts": read,
		[checks]: 'import { getPractice } from "@/api/sdk.gen";',
		[list]: read,
	};
	assert.deepEqual(violations({ ...moved, "areas/learning/material/Old.ts": "" }), [
		`${list} imports api/sdk.gen.ts`,
	]);
	assert.deepEqual(violations(moved), [
		`${checks} imports api/sdk.gen.ts`,
		`${list} imports api/sdk.gen.ts`,
	]);
	assert.deepEqual(violations({ ...controllers, [list]: read }), []);
	// An operation of no part stays free until the whole area has moved.
	const whole = {
		...controllers,
		"modules/learning/entry/use-entry.ts": read,
		[list]: 'import { getLearning } from "@/api/sdk.gen";',
	};
	assert.deepEqual(violations({ ...whole, "areas/learning/material/Old.ts": "" }), []);
	assert.deepEqual(violations(whole), [`${list} imports api/sdk.gen.ts`]);
});

void test("only a route or the app can import another module past shared", () => {
	const page = "modules/notifications/subscriptions/Preferences.tsx";
	const view = "modules/operations/installation/Settings.tsx";
	const read = 'import "@/modules/notifications/subscriptions/Preferences";';
	assert.deepEqual(violations({ [page]: "", [view]: read }), [`${view} imports ${page}`]);
	assert.deepEqual(
		violations({
			[page]: "",
			"app/routes.ts": 'import { routes } from "#routes/operations";',
			"modules/operations/routes.ts":
				'export const routes = [{ file: "modules/operations/installation/settings.route.tsx" }];',
			"modules/operations/installation/settings.route.tsx": read,
			"app/settings.tsx": read,
		}),
		[],
	);
});

void test("a test of the whole app takes only the example data of a part", () => {
	const data = "modules/notifications/subscriptions/preference-examples.ts";
	const page = "modules/notifications/subscriptions/Preferences.tsx";
	assert.deepEqual(
		violations({
			[data]: "",
			[page]: "",
			"test/sweep-fixtures.ts":
				'import "@/modules/notifications/subscriptions/preference-examples"; import "@/modules/notifications/subscriptions/Preferences";',
		}),
		[`test/sweep-fixtures.ts imports ${page}`],
	);
});

void test("shared files use only shared files in the server module order", () => {
	const lower = "modules/platform/navigation/shared/Group.tsx";
	const higher = "modules/notifications/subscriptions/shared/Preferences.tsx";
	const internal = "modules/notifications/subscriptions/Choice.ts";
	assert.deepEqual(
		violations({
			[lower]: 'import "@/modules/notifications/subscriptions/shared/Preferences";',
			[higher]: 'import "../Choice"; import "@/modules/platform/navigation/shared/Group";',
			[internal]: "",
		}),
		[`${higher} imports ${internal}`, `${lower} imports ${higher}`],
	);
});

void test("a module groups files by task instead of by kind", () => {
	for (const kind of ["hooks", "lib", "admin", "components", "vocabulary"]) {
		const file = `modules/notifications/delivery/${kind}/Email.ts`;
		assert.deepEqual(violations({ [file]: "" }), [`${file} groups files by kind`]);
	}
});

void test("a module route leaves requests to the part", () => {
	const file = "modules/notifications/subscriptions/unsubscribe.route.tsx";
	for (const call of [
		'import { useMutation } from "@tanstack/react-query";',
		'import "@/api/sdk.gen";',
		'fetch("/email")',
		'window.fetch("/email")',
	]) {
		assert.deepEqual(violations({ [file]: call, "api/sdk.gen.ts": "" }), [
			`${file} makes a request`,
		]);
	}
});

const subscriptions = "modules/notifications/subscriptions";
const choice = `${subscriptions}/Choice.ts`;
const delivery = "modules/notifications/delivery/Email.ts";
const profileText = "modules/profile/preferences/Text.ts";

void test("the same private file stays private under every spelling, even with a lint directive", () => {
	for (const source of [
		'import "@/modules/profile/preferences/Text";',
		'export type { Text } from "@/modules/profile/preferences/Text.js";',
		'type Label = import("@/modules/profile/preferences/Text").Text;',
		"const load = () => import(`@/modules/profile/preferences/Text`);",
		'import "@/modules/profile/overview/../preferences/Text";',
		'import "/src/modules/profile/preferences/Text.ts?raw";',
		'import "../../profile/preferences/Text";',
	]) {
		const disabled = `// oxlint-disable-next-line hephaestus/module-imports\n${source}`;
		assert.deepEqual(
			violations({ [choice]: disabled, [profileText]: "" }),
			[`${choice} imports ${profileText}`],
			source,
		);
		assert.deepEqual(
			violations({
				[delivery]: source.replace(
					/"[^"]*Text[^"]*"|`[^`]*Text[^`]*`/u,
					'"../subscriptions/Choice"',
				),
				[choice]: "",
			}),
			[],
			source,
		);
	}
	for (const source of [
		'const file="@/modules/profile/preferences/Text"; import(file);',
		"import(file + suffix);",
	]) {
		assert.deepEqual(violations({ [choice]: source }), [`${choice} has a computed import`]);
	}
	assert.deepEqual(violations({ [choice]: 'import "./missing";' }), [
		`${choice} cannot resolve ./missing`,
	]);
});

void test("a part can depend on an earlier part only through an allowed edge", () => {
	for (const from of [
		choice,
		`${subscriptions}/Choice.test.ts`,
		`${subscriptions}/Choice.stories.tsx`,
	]) {
		assert.deepEqual(violations({ [from]: 'import "../delivery/Email";', [delivery]: "" }), [
			`${from} imports ${delivery}`,
		]);
	}
	assert.deepEqual(
		violations({ [delivery]: 'import "../subscriptions/Choice";', [choice]: "" }),
		[],
	);
	for (const file of [
		"modules/notifications/hooks/Choice.ts",
		`${subscriptions}/screen/hooks/Choice.ts`,
		`${subscriptions}/util/Choice.ts`,
	]) {
		assert.match(violations({ [file]: "" })[0] ?? "", /has no module part|groups files by kind/u);
	}
	const route = "modules/operations/installation/fake.route.tsx";
	assert.deepEqual(
		violations({ [route]: 'import "@/modules/notifications/subscriptions/Choice";', [choice]: "" }),
		[`${route} imports ${choice}`],
	);
});

void test("an unknown source root and a neutral root cannot publish product code", () => {
	for (const tree of ["common", "environment"]) {
		const file = `${tree}/index.ts`;
		assert.ok(
			violations({
				[file]: 'export * from "@/modules/profile/preferences/Text";',
				[profileText]: "",
			}).includes(`${file} imports ${profileText}`),
		);
	}
	assert.deepEqual(
		violations({ "environment/index.ts": 'export * from "@/lib/text";', "lib/text.ts": "" }),
		[],
	);
	assert.deepEqual(violations({ "common/index.ts": "" }), ["common/index.ts has no source root"]);
});

void test("tool declarations govern lazy imports, discovery and choices by sets", () => {
	const gitlab = "integrations/gitlab/tool.ts";
	const github = "integrations/github/tool.ts";
	const toolFiles = { [gitlab]: "", [github]: "" };
	for (const source of ['import "../github/tool";', 'import("@/integrations/github/./tool");']) {
		assert.deepEqual(violations({ ...toolFiles, [gitlab]: source }), [
			`${gitlab} imports ${github}`,
		]);
	}
	assert.deepEqual(violations({ ...toolFiles, [gitlab]: 'import("././tool");' }), []);
	for (const from of [
		"modules/reviews/checks/Check.ts",
		"modules/mentoring/conversations/Message.ts",
	]) {
		for (const value of ['provider === "GITHUB"', 'new Set(["GITHUB","GITLAB"]).has(provider)']) {
			assert.deepEqual(
				violations({ ...toolFiles, [from]: `// oxlint-disable-next-line\n${value}` }),
				[`${from}:2 tool branch or map`],
			);
		}
		assert.deepEqual(
			violations({ ...toolFiles, [from]: 'new Set(["open","closed"]).has(state)' }),
			[],
		);
		for (const method of [".glob", '["glob"]']) {
			assert.deepEqual(
				violations({
					...toolFiles,
					[from]: `import.meta${method}("@/integrations/*/tool.ts")`,
				}),
				[`${from} has an invalid tool lookup`],
			);
		}
	}
});

void test("the pagination helper does not grant access to other SDK exports", () => {
	const queries = "api/@tanstack/react-query.gen.ts";
	const source = "@/api/@tanstack/react-query.gen";
	const helper = `import { createInfiniteParams as page } from "${source}";`;
	assert.deepEqual(violations({ [choice]: helper, [queries]: "" }), []);
	assert.deepEqual(
		operationIds(
			queries,
			new Set([
				"createInfiniteParams",
				"listConversationEntriesInfiniteOptions",
				"getConversationThreadInfiniteQueryKey",
			]),
		),
		["listConversationEntries", "getConversationThread"],
	);
	for (const request of [
		`import { createInfiniteParams, unknownInfiniteOptions } from "${source}";`,
		`import { unknownOptions as createInfiniteParams } from "${source}";`,
		`import { createInfiniteParamsOptions } from "${source}";`,
		`${helper} import * as queries from "${source}";`,
		`${helper} export * from "${source}";`,
		`${helper} import("${source}");`,
		`${helper} import "${source}";`,
	]) {
		assert.deepEqual(violations({ [choice]: request, [queries]: "" }), [
			`${choice} imports ${queries}`,
		]);
	}
	const sdk = "api/sdk.gen.ts";
	assert.deepEqual(
		violations({ [choice]: 'import { createInfiniteParams } from "@/api/sdk.gen";', [sdk]: "" }),
		[`${choice} imports ${sdk}`],
	);
});

void test("a shared export needs a production caller in another part and cannot publish internals", () => {
	const label = `${subscriptions}/shared/label.ts`;
	const use = 'import { label as text } from "../subscriptions/shared/label";';
	const value = "export const label = 1;";
	assert.deepEqual(violations({ [label]: value, [delivery]: use }), []);
	assert.deepEqual(
		violations({
			[label]: value,
			[choice]: 'import {label} from "./shared/label";',
			[delivery.replace(".ts", ".test.ts")]: use,
		}),
		[`${label}#label has no outside consumer`],
	);
	for (const [target, request] of [
		[choice, "../Choice"],
		["api/sdk/getProfile.gen.ts", "@/api/sdk/getProfile.gen"],
		["api/@tanstack/react-query/getProfile.gen.ts", "@/api/@tanstack/react-query/getProfile.gen"],
	] as const) {
		const source = `export type { Data } from "${request}";`;
		assert.ok(violations({ [label]: source, [target]: "" }).includes(`${label} imports ${target}`));
	}
});

void test("the SDK operation belongs to the controller's part, including query wrappers", () => {
	const controllers = {
		"notifications/subscriptions/PreferencesController.java":
			'@Operation(operationId = "settings")',
	};
	for (const [file, symbol] of [
		["api/sdk.gen.ts", "settings"],
		["api/@tanstack/react-query.gen.ts", "settingsOptions"],
	] as const) {
		const source = `import { ${symbol} } from "@/${file.slice(0, -3)}";`;
		assert.deepEqual(violations({ [choice]: source, [file]: "" }, controllers), []);
		assert.deepEqual(violations({ [delivery]: source, [file]: "" }, controllers), [
			`${delivery} imports ${file}`,
		]);
	}
});

void test("the direction check includes the login registrations discovered by the lookup", () => {
	const root = mkdtempSync(path.join(tmpdir(), "webapp-logins-"));
	try {
		for (const file of [
			"integrations/github/login.ts",
			"integrations/gitlab/login.ts",
			"integrations/github/tool.ts",
		]) {
			const target = path.join(root, "webapp/src", file);
			mkdirSync(path.dirname(target), { recursive: true });
			writeFileSync(target, "");
		}
		const result = project(root).inspect(
			"domain/integrations/login.ts",
			'import.meta.glob("../../integrations/*/login.ts", { eager: true })',
		);
		assert.deepEqual(result.violations, []);
		assert.deepEqual(
			result.targets,
			new Set(["integrations/github/login.ts", "integrations/gitlab/login.ts"]),
		);
	} finally {
		rmSync(root, { recursive: true, force: true });
	}
});

void test("a mapped method gives the SDK its name unless the controller declares a different ID", () => {
	const file = "api/sdk/preferences.gen.ts";
	const source = 'import { preferences } from "@/api/sdk/preferences.gen";';
	const caller = { [choice]: source, [file]: "" };
	const controller = "notifications/subscriptions/PreferencesController.java";
	const handler =
		'@GetMapping("/me") @Operation(summary = "Preferences") public ResponseEntity<List<Preference>> preferences() {}';
	assert.deepEqual(violations(caller, { [controller]: handler }), []);
	const refused = [`${choice} imports ${file}`];
	for (const [location, java] of [
		["notifications/delivery/EmailController.java", handler],
		["notifications/NotificationsController.java", handler],
		[controller, handler.replace("summary", "operationId")],
		[
			controller,
			'@RequestMapping("/me") public class PreferencesController { public void preferences() {} }',
		],
	] as const) {
		assert.deepEqual(violations(caller, { [location]: java }), refused);
	}
	assert.throws(
		() =>
			violations(caller, {
				[controller]: handler,
				"notifications/delivery/EmailController.java": handler,
			}),
		/explicit operationId/u,
	);
});
