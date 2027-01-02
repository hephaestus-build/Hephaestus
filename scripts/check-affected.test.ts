import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { existsSync, readdirSync, readFileSync, statSync } from "node:fs";
import { mkdtemp, mkdir, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { parse } from "jsonc-parser";

import {
	changedPaths,
	clusterGlobs,
	commandsFor,
	parseBase,
	pathFilters,
	scopesFor,
	serverDocs,
	touchesCluster,
} from "./check-affected.ts";
import { fileChecks, pushScopes, textChecks } from "./check-push.ts";
import { matchesAny, unnamedPaths } from "./find-unnamed-paths.ts";
import {
	environmentForGitFixture,
	environmentWithoutGitRepository,
} from "./lib/git-environment.ts";
import { asArray, asRecord, asString, at } from "./lib/json.ts";
import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";
import { formatGlobs } from "./lib/push-gates.ts";

await test("accepts only the documented arguments", () => {
	assert.equal(parseBase([]), "origin/main");
	assert.equal(parseBase(["--base", "upstream/trunk"]), "upstream/trunk");
	for (const args of [["--base"], ["--base", ""], ["--unknown"], ["--base", "main", "extra"]]) {
		assert.throws(() => parseBase(args), /Usage:/u);
	}
});

await test("selects ordinary workspace changes", () => {
	assert.deepEqual(scopesFor(["webapp/src/a.tsx"]), ["webapp"]);
	assert.deepEqual(scopesFor(["server/application/src/main/java/A.java"]), ["server"]);
});

const repository = path.resolve(import.meta.dirname, "..");
const webappRoot = path.join(repository, "webapp") + path.sep;

const extensionPaths = Object.entries(
	asRecord(
		at(
			parse(readFileSync(path.join(repository, "extension/tsconfig.json"), "utf8")),
			["compilerOptions", "paths"],
			"extension/tsconfig.json",
		),
		"extension/tsconfig.json compilerOptions.paths",
	),
).map(([alias, targets]) => ({
	prefix: alias.replace(/\*$/u, ""),
	target: path.resolve(
		repository,
		"extension",
		asString(asArray(targets, alias)[0], alias).replace(/\*$/u, ""),
	),
}));

const importSpecifier =
	/\b(?:import|export)\s+(?<typeOnly>type\s+)?[^;"'`]*?\bfrom\s*["'](?<from>[^"']+)["']|\bimport\s*\(?\s*["'](?<bare>[^"']+)["']/gu;

function resolveImport(importer: string, specifier: string): string | undefined {
	const request = specifier.replace(/\?.*$/u, "");
	const alias = extensionPaths.find(({ prefix }) => request.startsWith(prefix));
	const base = request.startsWith(".")
		? path.resolve(path.dirname(importer), request)
		: alias && path.join(alias.target, request.slice(alias.prefix.length));
	if (base === undefined) {
		return undefined;
	}
	return ["", ".ts", ".tsx", "/index.ts", "/index.tsx"]
		.map((suffix) => base + suffix)
		.find((candidate) => existsSync(candidate) && statSync(candidate).isFile());
}

/**
 * The webapp files the extension bundles or type-checks, resolved through its `paths`. A module
 * reached only by `import type` is never bundled, so of its own imports only the type-only ones
 * reach the extension.
 */
function webappFilesTheExtensionImports(): string[] {
	const queue = ["extension/src", "extension/.storybook"].flatMap((directory) =>
		readdirSync(path.join(repository, directory), { recursive: true, encoding: "utf8" })
			.filter((file) => /\.tsx?$/u.test(file))
			.map((file) => ({ file: path.join(repository, directory, file), typesOnly: false })),
	);
	const bundled = new Set<string>();
	const typed = new Set<string>();
	for (let next = queue.pop(); next !== undefined; next = queue.pop()) {
		for (const { groups } of readFileSync(next.file, "utf8").matchAll(importSpecifier)) {
			const typesOnly = groups?.typeOnly !== undefined;
			if (next.typesOnly && !typesOnly) {
				continue;
			}
			const target = resolveImport(next.file, groups?.from ?? groups?.bare ?? "");
			const seen = typesOnly ? typed : bundled;
			if (target === undefined || !target.startsWith(webappRoot) || seen.has(target)) {
				continue;
			}
			seen.add(target);
			if (/\.tsx?$/u.test(target)) {
				queue.push({ file: target, typesOnly });
			}
		}
	}
	return [...new Set([...bundled, ...typed])]
		.map((file) => path.relative(repository, file).split(path.sep).join(path.posix.sep))
		.toSorted();
}

const extensionInputs = [
	...webappFilesTheExtensionImports(),
	// The stylesheet `.oxfmtrc.json` sorts every tree's Tailwind classes by.
	"webapp/src/styles.css",
];

await test("finds the webapp files the extension imports", () => {
	for (const file of [
		"webapp/brand/hephaestus-mark.webp",
		"webapp/src/components/ui/spinner.tsx",
		"webapp/src/components/patterns/status/status-def.ts",
	]) {
		assert.ok(extensionInputs.includes(file), file);
	}
	assert.ok(!extensionInputs.includes("webapp/src/components/ui/button.tsx"));
	assert.ok(
		!extensionInputs.includes("webapp/src/components/patterns/results/FacetMultiSelect.tsx"),
	);
});

await test("selects the Chrome extension, and the webapp inputs it imports", () => {
	assert.deepEqual(scopesFor(["extension/src/entrypoints/background.ts"]), ["extension"]);
	assert.deepEqual(scopesFor(["extension/wxt.config.ts", "extension/e2e/seed.sql"]), ["extension"]);
	for (const file of extensionInputs) {
		assert.deepEqual(scopesFor([file]), ["extension", "webapp"], file);
	}
	for (const file of [
		"webapp/src/components/ui/button.tsx",
		"webapp/src/areas/reviews/runs/trace/PracticeTraceTable.tsx",
		"webapp/src/lib/utils.ts",
	]) {
		assert.deepEqual(scopesFor([file]), ["webapp"], file);
	}
	assert.deepEqual(scopesFor(["webapp/src/styles/theme-tokens.css"]), [
		"docs",
		"extension",
		"webapp",
	]);
	// Every lint loads the plugin, so it runs everything. The spec runs the server and the trees of its three clients.
	assert.deepEqual(scopesFor(["webapp/tools/oxlint/rules/a.ts"]), ["full"]);
	assert.deepEqual(scopesFor(["server/openapi.yaml"]), ["agents", "extension", "server", "webapp"]);
});

await test("generated files select the trees that read them, not every scope", () => {
	// CI's generated-artifact check proves each one against its source; locally, its readers run.
	assert.deepEqual(scopesFor(["docs/contributor/erd/integration.mmd"]), ["docs"]);
	assert.deepEqual(scopesFor(["webapp/src/api/core/a.ts"]), ["webapp"]);
	assert.deepEqual(scopesFor(["webapp/src/routeTree.gen.ts"]), ["webapp"]);
	// The theme token check compares the email colors with the light theme.
	assert.deepEqual(
		scopesFor(["server/application/src/main/resources/templates/email/html/layout.html"]),
		["server", "webapp"],
	);
	assert.deepEqual(scopesFor(["extension/src/api/sdk.gen.ts"]), ["extension"]);
	// A schema change: an entity, its migration and the regenerated diagram.
	assert.deepEqual(
		scopesFor([
			"server/application/src/main/java/de/tum/cit/aet/hephaestus/learning/practice/Practice.java",
			"server/application/src/main/resources/db/changelog/next/20261115000000-practice.xml",
			"docs/contributor/erd/practices.mmd",
		]),
		["docs", "server"],
	);
});

/** The globs of one path filter in `cicd.yml`, without its comment lines. */
async function filterGlobs(name: string): Promise<string[]> {
	const workflow = await readFile(".github/workflows/cicd.yml", "utf8");
	const filter = new RegExp(
		`^ {12}${name}:\\n(?<entries>(?: {14}(?:- '[^']+'|#[^\\n]*)\\n)+)`,
		"mu",
	).exec(workflow)?.groups?.entries;
	assert.ok(filter !== undefined, `cicd.yml has a ${name} filter`);
	return [...filter.matchAll(/- '(?<glob>[^']+)'/gu)].map(({ groups }) => groups?.glob ?? "");
}

await test("the CI extension filters select every webapp input the extension imports", async () => {
	const workflow = await readFile(".github/workflows/cicd.yml", "utf8");
	const inputs = [
		...extensionInputs,
		"webapp/src/styles/theme-tokens.css",
		"webapp/tools/oxlint/rules/a.ts",
	];
	for (const name of ["extension", "extension-e2e"]) {
		const filter = new RegExp(`^ {12}${name}:\\n(?<entries>(?: {14}- '[^']+'\\n)+)`, "mu").exec(
			workflow,
		)?.groups?.entries;
		assert.ok(filter !== undefined, `cicd.yml has an ${name} filter`);
		const globs = [...filter.matchAll(/- '(?<glob>[^']+)'/gu)].map(
			({ groups }) => groups?.glob ?? "",
		);
		const webappGlobs = globs.filter(
			(glob) => glob.startsWith("webapp/") && !glob.startsWith("webapp/e2e/"),
		);
		for (const file of inputs) {
			// Browser behavior is unaffected by the lint plugin; the extension's quality leg owns it.
			if (name === "extension-e2e" && file.startsWith("webapp/tools/oxlint/")) {
				continue;
			}
			assert.ok(matchesAny(file, webappGlobs), `the ${name} filter must select ${file}`);
		}
		for (const glob of webappGlobs.filter((entry) => !entry.startsWith("webapp/tools/oxlint/"))) {
			const sample = glob.replace("**", "a.ts");
			assert.ok(
				scopesFor([sample]).includes("extension"),
				`check-affected must map ${glob} to the extension scope`,
			);
		}
	}
});

/** Server files that the webapp's tsconfig aliases, with `*` standing for any file name. */
const serverAliasesOfTheWebapp = Object.values(
	asRecord(
		at(
			parse(readFileSync(path.join(repository, "webapp/tsconfig.json"), "utf8")),
			["compilerOptions", "paths"],
			"webapp/tsconfig.json",
		),
		"webapp/tsconfig.json compilerOptions.paths",
	),
)
	.flatMap((targets) => asArray(targets, "webapp/tsconfig.json paths"))
	.map((target) => asString(target, "webapp/tsconfig.json path"))
	.filter((target) => target.startsWith("../server/"))
	.map((target) => target.slice("../".length).replace("*", "a/b.svg"));

/** Server files the webapp's tests read, with a template variable standing for any file name. */
const serverInputsOfTheWebapp = readdirSync(path.join(repository, "webapp/src"), {
	recursive: true,
	encoding: "utf8",
})
	.filter((file) => /\.test\.tsx?$/u.test(file))
	.flatMap((file) =>
		[
			...readFileSync(path.join(repository, "webapp/src", file), "utf8").matchAll(
				/["`]\.\.\/(?<target>server\/[^"`]+)["`]/gu,
			),
		].map(({ groups }) => (groups?.target ?? "").replaceAll(/\$\{[^}]+\}/gu, "1.0.0")),
	);

await test("selects the webapp for the server resources its tests and stories read", async () => {
	assert.ok(serverInputsOfTheWebapp.length > 0, "the webapp's tests read server resources");
	const globs = await filterGlobs("webapp");
	for (const file of [
		...serverInputsOfTheWebapp,
		...serverAliasesOfTheWebapp,
		"server/application/src/test/resources/architecture/target-modules.tsv",
		"server/application/src/test/resources/architecture/webapp-structure.txt",
		"server/application/src/main/java/de/tum/cit/aet/hephaestus/notifications/subscriptions/NotificationPreferencesController.java",
	]) {
		const scopes = scopesFor([file]);
		assert.ok(scopes.includes("server") && scopes.includes("webapp"), file);
		assert.ok(matchesAny(file, globs), `the webapp filter must select ${file}`);
	}
});

/** The CI leg that formats and lints the files of a tree. */
const legOfTree = (tree?: string) => (tree === "webapp" || tree === "extension" ? tree : "tooling");

await test("each tracked file selects the CI leg that runs its checks of the hook", async () => {
	const filters = pathFilters(await readFile(".github/workflows/cicd.yml", "utf8"));
	const legOf = {
		agents: "tooling",
		apps: "tooling",
		changesets: "tooling",
		docs: "tooling",
		extension: "extension",
		server: "server",
		webapp: "webapp",
	};
	const every = pushScopes(undefined).length;
	const files = execFileSync("git", ["ls-files", "-z"], {
		encoding: "utf8",
		env: environmentWithoutGitRepository(),
		maxBuffer: CAPTURE_LIMIT_BYTES,
	});
	const missing = files.split("\0").flatMap((file) => {
		// The job `Generated API` generates the specification again, and a path that no leg names selects them all.
		if (file === "" || file === "server/openapi.yaml" || unnamedPaths([file], filters).length > 0) {
			return [];
		}
		const scopes = pushScopes([file], filters);
		// A file that selects every scope is one whose readers the hook does not know. The leg of the repository checks
		// always judges it, and the tree legs judge it where their filters name it.
		const legs = scopes.length === every ? ["tooling"] : scopes.map((scope) => legOf[scope]);
		const trees = Object.entries(formatGlobs).filter(([, globs]) => matchesAny(file, globs));
		legs.push(...trees.map(([tree]) => legOfTree(tree)));
		for (const { name } of fileChecks([file])) {
			if (name.startsWith("Java format")) {
				legs.push("server");
			} else if (!name.startsWith("format")) {
				legs.push(legOfTree(/^lint of (?<tree>\w+)\/$/u.exec(name)?.groups?.tree));
			}
		}
		return [...new Set(legs)]
			.filter((leg) => !matchesAny(file, filters[leg] ?? []))
			.map((leg) => `${leg}: ${file}`);
	});
	assert.deepEqual(missing, []);
});

await test("combines independent workspaces", () => {
	assert.deepEqual(scopesFor(["webapp/src/a.tsx", "server/application/src/main/java/A.java"]), [
		"server",
		"webapp",
	]);
});

await test("selects the tooling scope for the Figma plugin, whose gates and tests run with the tooling", async () => {
	assert.deepEqual(scopesFor(["figma-plugin/src/code.ts", "figma-plugin/manifest.json"]), [
		"agents",
	]);
	const globs = await filterGlobs("tooling");
	assert.ok(globs.includes("figma-plugin/**"), "the CI tooling filter must run the plugin's gates");
	const webapp = await filterGlobs("webapp");
	for (const file of ["figma-plugin/src/review-view.ts", "figma-plugin/src/ui.html"]) {
		assert.deepEqual(scopesFor([file]), ["agents", "webapp"], file);
		assert.ok(webapp.includes(file), file);
	}
});

await test("selects the tooling scope for the evals, whose tests run with the tooling", async () => {
	assert.deepEqual(scopesFor(["evals/README.md", "evals/package.json"]), ["agents"]);
	const globs = await filterGlobs("tooling");
	assert.ok(globs.includes("evals/**"), "the CI tooling filter must run the evals tests");
});

await test("native changes select the app gates locally and in CI", async () => {
	const ios = "ios/Hephaestus/Hephaestus/ContentView.swift";
	const android = "android/app/build.gradle.kts";
	for (const [platform, file] of Object.entries({ ios, android })) {
		assert.deepEqual(scopesFor([file]), ["apps"]);
		assert.ok(
			textChecks([file]).some(({ name }) => name === "scripts/check-toolchain.ts"),
			file,
		);
		assert.deepEqual(await filterGlobs(platform), [`${platform}/**`]);
	}
	assert.deepEqual(scopesFor([ios, android]), ["apps"]);
	assert.deepEqual(scopesFor([android, "docs/index.mdx"]), ["apps", "docs"]);
	assert.deepEqual(scopesFor([ios, "package.json"]), ["full"]);
	assert.deepEqual(commandsFor(["apps"]), [["run", "affected:apps"]]);
});

await test("selects the tooling tests for the bundled catalog and guidance they judge", async () => {
	const globs = await filterGlobs("tooling");
	const practices = "server/application/src/main/resources/practices/";
	for (const [file, scopes] of [
		[`${practices}group/a-practice/figures/a.svg`, ["agents", "server", "webapp"]],
		// A guide is product voice: the webapp scope runs the prose gate on it.
		[`${practices}group/a-practice/guide.md`, ["agents", "server", "webapp"]],
		[`${practices}group/a-practice/practice.md`, ["agents", "server", "webapp"]],
		[`${practices}catalog.yaml`, ["agents", "server", "webapp"]],
	] as const) {
		assert.deepEqual(scopesFor([file]), scopes, file);
		assert.ok(matchesAny(file, globs), `the tooling filter must select ${file}`);
	}
});

await test("a change to a shipped workflow or its compiler rebuilds the server package", async () => {
	for (const file of [
		"runtime/src/reviews/workflows/catalog/workflows/default.ts",
		"runtime/src/reviews/workflows/graph/publish.ts",
		"runtime/package.json",
	]) {
		assert.deepEqual(scopesFor([file]), ["agents", "server", "webapp"]);
		for (const filter of ["tooling", "webapp", "server", "server-image", "e2e"]) {
			assert.ok(
				matchesAny(file, await filterGlobs(filter)),
				`the ${filter} filter must select ${file}`,
			);
		}
	}
	assert.deepEqual(scopesFor(["runtime/test/smoke.ts"]), ["agents", "webapp"]);
	for (const file of [
		"runtime/src/platform/runtime/engine.ts",
		"runtime/test/state.ts",
		"runtime/loader.capnp",
	]) {
		assert.deepEqual(
			scopesFor([file]),
			file.endsWith(".capnp") ? ["agents", "server"] : ["agents", "server", "webapp"],
		);
		assert.ok(matchesAny(file, await filterGlobs("server")));
	}
});

await test("a docs page that a server test reads selects the server checks locally and in CI", async () => {
	const globs = await filterGlobs("server");
	for (const page of [
		"docs/admin/dsms/personal-data-map.mdx",
		"docs/admin/upgrade.mdx",
		"docs/admin/webhook-ingestion-operations.mdx",
		"docs/contributor/api-error-handling.mdx",
		"docs/contributor/system-design.mdx",
		"docs/user/integrations.mdx",
	]) {
		assert.ok(serverDocs.has(page), page);
	}
	for (const page of serverDocs) {
		assert.deepEqual(scopesFor([page]), ["docs", "server"], page);
		// CI is the only place that runs these tests, so a page outside this filter goes unchecked.
		assert.ok(matchesAny(page, globs), `the server filter in cicd.yml must select ${page}`);
	}
});

await test("selects documentation changes", () => {
	assert.deepEqual(scopesFor(["docs/contributor/example.mdx"]), ["docs"]);
	assert.deepEqual(scopesFor(["docs/images/readme/example.png"]), ["docs", "webapp"]);
});

await test("maps scopes to the documented commands", () => {
	assert.deepEqual(commandsFor(["agents", "docs", "extension", "server", "webapp"]), [
		["run", "affected:agents"],
		["run", "affected:docs"],
		["run", "affected:extension"],
		["run", "affected:server"],
		["run", "affected:webapp"],
	]);
});

await test("release notes select their validation without expanding an unrelated change", () => {
	assert.deepEqual(scopesFor([".changeset/fix-feedback.md"]), ["changesets"]);
	assert.deepEqual(scopesFor([".migration/fix-feedback.md"]), ["changesets", "docs"]);
	assert.deepEqual(scopesFor([".migration/README.md"]), ["full"]);
	assert.deepEqual(scopesFor(["webapp/src/a.tsx", ".changeset/fix-feedback.md"]), [
		"changesets",
		"webapp",
	]);
	assert.deepEqual(commandsFor(["changesets"]), [["run", "affected:changesets"]]);
	for (const file of [
		".changeset/README.md",
		".changeset/config.json",
		".changeset/nested/note.md",
	]) {
		assert.deepEqual(scopesFor([file]), ["full"], file);
	}
});

await test("fails closed for shared, tooling, and unknown inputs", () => {
	for (const file of [
		"package.json",
		"pnpm-lock.yaml",
		"pnpm-workspace.yaml",
		"patches/zod@4.4.3.patch",
		".oxlintrc.json",
		"webapp/tools/oxlint/index.ts",
		"scripts/check-affected.ts",
		".vite-hooks/pre-push",
		"docker/docker-bake.hcl",
		"webapp/CLAUDE.md",
		"some-new-root-input.txt",
	]) {
		assert.deepEqual(scopesFor([file]), ["full"], file);
	}
});

await test("a full-gate input overrides scoped inputs", () => {
	assert.deepEqual(scopesFor(["webapp/src/a.tsx", "package.json"]), ["full"]);
	assert.deepEqual(scopesFor(["extension/src/a.tsx", "pnpm-lock.yaml"]), ["full"]);
	// The evals tests are not a gate, so the complete gate does not reach them.
	assert.deepEqual(commandsFor(["full"]), [
		["run", "quality"],
		["run", "test:evals"],
	]);
});

await test("discovers committed, staged, unstaged, untracked, deleted, and renamed paths", async (t) => {
	const directory = await mkdtemp(path.join(tmpdir(), "check-affected-"));
	const git = (...args: string[]) =>
		execFileSync("git", args, { cwd: directory, env: environmentForGitFixture() });
	const put = async (file: string, content = file) => {
		await mkdir(path.join(directory, file, ".."), { recursive: true });
		await writeFile(path.join(directory, file), content);
	};
	try {
		git("init", "-b", "main");
		git("config", "core.quotePath", "true");
		git("config", "user.email", "test@example.com");
		git("config", "user.name", "Test");
		const renameSource = "server/renamé.ts";
		const renameDestination = "webapp/renamé.ts";
		const unstaged = "webapp/édit.ts";
		await put(renameSource);
		await put("docs/deleted.md");
		await put(unstaged);
		git("add", ".");
		git("commit", "-m", "initial");
		git("checkout", "-q", "-b", "feature");
		const committed = "webapp/src/café.ts";
		await put(committed);
		git("add", "--", committed);
		git("commit", "-m", "feature");

		const javaTasks = ["scripts/check-java-nullness.ts"];
		await t.test("a committed Unicode path selects only the webapp", () => {
			const paths = changedPaths("main", directory);
			const tasks = new Set(textChecks(paths).map(({ name }) => name));
			assert.deepEqual(
				{
					paths,
					scopes: scopesFor(paths),
					javaTasks: javaTasks.filter((task) => tasks.has(task)),
				},
				{
					paths: [committed],
					scopes: ["webapp"],
					javaTasks: [],
				},
			);
		});

		await t.test("a shared input still selects the full scope", async () => {
			await put("package.json", "{}\n");
			const paths = changedPaths("HEAD", directory);
			assert.deepEqual(paths, ["package.json"]);
			assert.deepEqual(scopesFor(paths), ["full"]);
			const tasks = new Set(textChecks(paths).map(({ name }) => name));
			assert.deepEqual(
				javaTasks.filter((task) => tasks.has(task)),
				javaTasks,
			);
			await rm(path.join(directory, "package.json"));
		});

		// Windows filenames cannot contain tabs or newlines.
		const staged = process.platform === "win32" ? "docs/stagé.md" : "docs/staged\tname.md";
		const untracked =
			process.platform === "win32" ? "docker/untrackéd.txt" : "docker/untracked\nname.txt";
		await put(unstaged, "changed");
		await put(staged);
		git("add", "--", staged);
		await put(untracked);
		await rm(path.join(directory, "docs/deleted.md"));
		git("mv", "--", renameSource, renameDestination);

		assert.deepEqual(changedPaths("main", directory), [
			untracked,
			"docs/deleted.md",
			staged,
			renameSource,
			renameDestination,
			committed,
			unstaged,
		]);
	} finally {
		await rm(directory, { recursive: true, force: true });
	}
});

await test("a change that the CI cluster jobs exercise gets the cluster reminder, from the CI path filter", () => {
	const globs = clusterGlobs(
		readFileSync(new URL("../.github/workflows/cicd.yml", import.meta.url), "utf8"),
	);
	assert.ok(globs.includes("deploy/chart/**"));
	for (const file of [
		"deploy/chart/hephaestus/templates/sandbox.yaml",
		"scripts/kubernetes-cluster.ts",
		"server/application/src/main/resources/application-prod.yml",
	]) {
		assert.equal(touchesCluster([file], globs), true, file);
	}
	assert.equal(touchesCluster(["webapp/src/main.tsx", "docs/contributor/ci-cd.mdx"], globs), false);
	const alerts = "deploy/chart/hephaestus/files/hephaestus-alerts.yml";
	assert.equal(touchesCluster([alerts], globs), false);
	assert.equal(touchesCluster([alerts, "scripts/kubernetes-cluster.ts"], globs), true);
	assert.throws(
		() =>
			clusterGlobs(
				"jobs:\n  changes:\n    steps:\n      - with:\n          filters: |\n            docs:\n              - 'docs/**'\n",
			),
		/no kubernetes/u,
	);
});

await test("every file that a CI path filter names exists", () => {
	const named = [
		...readFileSync(new URL("../.github/workflows/cicd.yml", import.meta.url), "utf8").matchAll(
			/^\s+- '(?<file>[^'*!{[]+)'\s*$/gmu,
		),
	].map((match) => match.groups?.file ?? "");
	assert.ok(named.length > 0);
	assert.deepEqual(
		named.filter((file) => !existsSync(new URL(`../${file}`, import.meta.url))),
		[],
	);
});

await test("every path that CODEOWNERS names exists", () => {
	const named = readFileSync(new URL("../.github/CODEOWNERS", import.meta.url), "utf8")
		.split("\n")
		.map((line) => line.trim().split(/\s+/u)[0] ?? "")
		.filter((pattern) => pattern !== "" && pattern !== "*" && !pattern.startsWith("#"));
	assert.ok(named.length > 0);
	// A pattern with a wildcard names no path that exists, so it is refused too.
	assert.deepEqual(
		named.filter(
			(pattern) => !existsSync(new URL(`../${pattern.replace(/^\//u, "")}`, import.meta.url)),
		),
		[],
	);
});
