import { matchesGlob } from "node:path/posix";

import { main, type Sources, testRoot, typeName } from "./paths.ts";
import type { Names } from "./references.ts";

type Reference = (surface: string, file: string, name: string, from?: string, to?: string) => void;

const gradle = "server/application/build.gradle.kts";
const sourceRoot =
	/(?:(?:server\/application\/)?(?:src\/)?(?<scope>main|test|\*\*|\{main,test\})\/java\/)?/u;
/** The test durations name each class of the split test tiers. */
const TEST_DURATIONS: ReadonlySet<string> = new Set([
	"server/application/integration-test-durations.json",
	"server/application/database-test-durations.json",
]);
const packagePath = /de\/tum\/cit\/aet\/hephaestus\/(?<path>[\w$*/-]+(?:\\?\.java)?)/u;
const relativeGlob =
	/(?<glob>(?:\*\*\/|(?:(?<=java\/)|(?<![\\\w$*/.}:-]))(?=[\w$/.-]+[*?[]|[*?[][\w-]))(?:[\w$*?[\]-]+|\{[\w,.-]+\})\/(?:[\w$*/.?[\]-]|\{[\w,.-]+\})*)/u;
export const sourcePath = new RegExp(
	`${sourceRoot.source}(?:${packagePath.source}|${relativeGlob.source})`,
	"gu",
);

function illustration(file: string) {
	return (
		file === "scripts/move-vertical.test.ts" ||
		file === "scripts/verticals/settled-by-hand.json" ||
		file === "scripts/check-configuration-reference.test.ts" ||
		file === "webapp/src/stories/practice-detail-story-mock-data.ts" ||
		file === "webapp/src/areas/reviews/admin/practice-reviews/fixtures.ts" ||
		(file.startsWith("webapp/") && file.endsWith(".stories.tsx"))
	);
}

// A selector can split into several destinations. Check both directions: the
// projected selectors must cover every original member and no incoming member.
function directoryTargets(paths: Sources, prefix: string, suffix: string, direct: boolean) {
	const roots = new Set<string>();
	function matches(path: string, dir: string) {
		return (
			path.startsWith(dir) &&
			(!direct || !path.slice(dir.length).includes(prefix.endsWith(".") ? "." : "/")) &&
			(suffix === "**" || path.slice(dir.length).startsWith(suffix))
		);
	}
	for (const [from, to] of paths) {
		if (!matches(from, prefix)) {
			continue;
		}
		const tail = from.slice(prefix.length);
		if (!to.endsWith(tail)) {
			return [];
		}
		roots.add(to.slice(0, -tail.length));
	}
	for (const [from, to] of paths) {
		if (!matches(from, prefix) && [...roots].some((dir) => matches(to, dir))) {
			return [];
		}
	}
	return [...roots].toSorted(
		(a, b) => Number(b === prefix) - Number(a === prefix) || a.localeCompare(b),
	);
}

function pathConsumer(file: string) {
	return (
		file.startsWith(".github/workflows/") ||
		file === ".github/CODEOWNERS" ||
		file.startsWith("docs/") ||
		file.startsWith(testRoot) ||
		file === ".vale/product-copy-allowlist.json" ||
		file === "scripts/check-no-legacy.ts" ||
		(file.startsWith("scripts/") && file.endsWith(".test.ts")) ||
		file === "server/application/src/test/resources/native-id-provider-binding-baseline.txt" ||
		file === "server/application/src/test/resources/agent/pi-provider-usage.spec.ts" ||
		file === "webapp/src/areas/practices/practice-guidance/practice-svg.test.ts"
	);
}

function matchesSourceGlob(file: string, pattern: string) {
	return matchesGlob(file, pattern.endsWith("/") ? `${pattern}**` : pattern);
}

// A globstar can also match a nested package. Preserve the exact set on both
// sides of a split, including siblings that did not move.
function globTargets(paths: Sources, token: string, glob: string, input: string[]) {
	const prefix = glob.startsWith("**/") ? "**/" : "";
	const root = glob.slice(prefix.length, glob.indexOf("/", prefix.length) + 1);
	const suffix = glob.slice(prefix.length + root.length);
	const targets = new Set<string>();
	const selection: { destination: string; selected: boolean }[] = [];
	for (const [from, to] of paths) {
		const kind = input.find((dir) => from.startsWith(`${dir}/`));
		if (kind === undefined) {
			continue;
		}
		const path = from.slice(kind.length + 1);
		const destination = to.slice(kind.length + 1);
		const selected = matchesSourceGlob(path, glob);
		selection.push({ destination, selected });
		if (!selected) {
			continue;
		}
		if (!path.startsWith(root)) {
			targets.add(glob);
			continue;
		}
		const tail = path.slice(root.length);
		if (!destination.endsWith(tail)) {
			return [];
		}
		targets.add(prefix + destination.slice(0, -tail.length) + suffix);
	}
	const patterns = targets.size === 0 ? [glob] : [...targets].toSorted();
	for (const { destination, selected } of selection) {
		if (selected !== patterns.some((item) => matchesSourceGlob(destination, item))) {
			return [];
		}
	}
	if (patterns.length === 1 && patterns[0] === glob) {
		return;
	}
	return patterns.map((pattern) => token.slice(0, -glob.length) + pattern);
}

function relativeDestinations(
	paths: Sources,
	token: string,
	glob: string,
	input: string[],
	roots: Set<string>,
) {
	const segments = glob.split("/");
	for (const part of segments) {
		if (
			part.startsWith("{") &&
			part
				.slice(1, -1)
				.split(",")
				.some((name) => roots.has(name))
		) {
			return [];
		}
	}
	const start = segments.findIndex(
		(part, index) =>
			roots.has(part) &&
			(index === 0 || ["**", "java", "hephaestus"].includes(segments[index - 1] ?? "")),
	);
	if (start === -1) {
		// A wildcard can hide a renamed root. A destination can also enter a
		// filter that selected no sources before the move.
		const anchor = /^(?:server|src)\//u.exec(glob)?.[0];
		for (const [from, to] of paths) {
			if (from === to || !input.some((kind) => from.startsWith(`${kind}/`))) {
				continue;
			}
			const offset = from.indexOf("/") + 1;
			const dir = from.startsWith("main/") ? main : testRoot;
			const prefix = anchor === undefined ? "" : dir.slice(dir.indexOf(anchor));
			if (
				matchesSourceGlob(prefix + from.slice(offset), glob) !==
				matchesSourceGlob(prefix + to.slice(offset), glob)
			) {
				return [];
			}
		}
		return;
	}
	const offset = segments[start - 1] === "**" ? start - 1 : start;
	return globTargets(paths, token, segments.slice(offset).join("/"), input);
}

function destinations(paths: Sources, match: RegExpExecArray, direct: boolean, roots: Set<string>) {
	const token = match[0];
	const path = match.groups?.path ?? "";
	const scope = match.groups?.scope;
	const input = scope === "main" || scope === "test" ? [scope] : ["main", "test"];
	const glob = match.groups?.glob;
	if (glob !== undefined) {
		return relativeDestinations(paths, token, glob, input, roots);
	}
	const exact = path.endsWith(".java") && !path.includes("*");
	const dir = exact
		? path.replace(String.raw`\.`, ".")
		: `${path.replace(/(?:\/[^/]*\*[^/]*)?\/?$/u, "")}/`;
	const suffix = path.slice(dir.length).split("*")[0] ?? "";
	const targets = new Set<string>();
	for (const kind of input) {
		const key = `${kind}/${dir}`;
		if (exact) {
			const to = paths.get(key);
			if (to !== undefined) {
				targets.add(to.slice(kind.length + 1));
			}
		} else {
			for (const to of directoryTargets(paths, key, suffix, direct)) {
				targets.add(to.slice(kind.length + 1));
			}
		}
	}
	if (targets.size === 1 && targets.has(dir)) {
		return;
	}
	if (
		targets.size === 0 &&
		![...paths.keys()].some((p) => input.some((k) => p.startsWith(`${k}/${dir}`)))
	) {
		return;
	}
	return [...targets].map((to) =>
		token.replace(
			exact ? path : dir.replace(/\/$/u, ""),
			exact
				? to.replace(".java", path.endsWith(String.raw`\.java`) ? String.raw`\.java` : ".java")
				: to.replace(/\/$/u, ""),
		),
	);
}

// A bare directory in prose or an archive command can name resources.
function isResourcePath(
	file: string,
	source: string,
	match: RegExpExecArray,
	resourceFilters: Set<string>,
) {
	const token = match[0];
	return (
		match.groups?.glob === token &&
		!token.includes("**/") &&
		!token.endsWith(".java") &&
		((file === "docs/contributor/ci-cd.mdx" && resourceFilters.has(token)) ||
			file.endsWith(".java") ||
			(file === "scripts/sandbox-security.ts" &&
				source.slice(0, match.index).endsWith('output("unzip", ["-q", archive, "')) ||
			(file === ".github/workflows/release.yml" &&
				source.slice(0, match.index).endsWith(`"\${EXTENSION_PACKAGE}.sigstore.json" `)))
	);
}

function pathReferences(
	paths: Sources,
	file: string,
	source: string,
	reference: Reference,
	roots: Set<string>,
	resourceFilters: Set<string>,
) {
	const workflow = file.startsWith(".github/workflows/");
	const owners = file === ".github/CODEOWNERS";
	const direct =
		file.endsWith("/ContentSourceContractTest.java") &&
		source.includes("Files.list(PROVIDERS_DIR)");
	for (const match of source.matchAll(sourcePath)) {
		const token = match[0];
		if (isResourcePath(file, source, match, resourceFilters)) {
			continue;
		}
		const replacements = destinations(paths, match, direct, roots);
		if (replacements === undefined) {
			continue;
		}
		const line = source.slice(source.lastIndexOf("\n", match.index) + 1).split("\n", 1)[0] ?? "";
		const history = file.startsWith("docs/decisions/") && !line.includes("github.com/");
		if (illustration(file) || history) {
			reference("historical example", file, token, token, token);
			continue;
		}
		const [only] = replacements;
		if (only !== undefined && replacements.length === 1 && pathConsumer(file)) {
			reference("source path", file, token, token, only);
		} else if (
			only !== undefined &&
			(owners || workflow) &&
			line.trimStart().startsWith(owners ? token : "- ") &&
			line.split(token).length === 2
		) {
			reference(
				"split source filter",
				file,
				token,
				line,
				replacements.map((to) => line.replace(token, to)).join("\n"),
			);
		} else {
			reference("unresolved source path", file, token);
		}
	}
}

// JaCoCo PACKAGE rules match direct production classes. Descendants and test
// sources cannot keep an otherwise empty coverage check alive.
function coverage(
	file: string,
	source: string,
	production: Sources,
	root: string,
	reference: Reference,
) {
	const handled = new Set<string>();
	const block = /tasks\.jacocoTestCoverageVerification\s*\{[\s\S]*?^\}/mu.exec(source)?.[0];
	if (block === undefined) {
		if (source.includes("tasks.jacocoTestCoverageVerification {")) {
			reference("unresolved coverage", file, root);
		}
		return handled;
	}
	const readable = /"(?<pkg>[a-z][\w.]+)"(?<floor>\s+to\s+"[\d.]+")?/gu;
	const unread = /\S+\s+to\s+[^\s,)]+/u.exec(
		block.replaceAll(/\/\/[^\n]*|"[a-z][\w.]+"\s+to\s+"[\d.]+"/gu, ""),
	)?.[0];
	if (unread !== undefined) {
		reference("unresolved coverage floor", file, unread);
	}
	for (const hit of block.matchAll(readable)) {
		const name = hit.groups?.pkg ?? "";
		const floor = hit.groups?.floor ?? "";
		if (!name.startsWith(`${root}.`) && !floor) {
			continue;
		}
		const pkg = floor ? `${root}.${name}` : name;
		handled.add(pkg);
		const packages = directoryTargets(production, `${pkg}.`, "", true);
		const values = packages.map((p) => `"${p.slice(floor ? root.length + 1 : 0, -1)}"${floor}`);
		reference(
			"coverage package",
			file,
			pkg,
			hit[0],
			values.length > 0 ? values.join(", ") : undefined,
		);
	}
	if (handled.size === 0) {
		reference("empty coverage", file, root);
	}
	return handled;
}

function mutations(
	build: string,
	production: Sources,
	tests: ReadonlySet<string>,
	reference: Reference,
) {
	for (const match of build.matchAll(
		/target(?<kind>Classes|Tests)\.set\(\s*setOf\((?<names>[^)]*)\)/gu,
	)) {
		const targets = match.groups?.kind === "Classes" ? production : tests;
		const names = [...(match.groups?.names ?? "").matchAll(/"(?<name>[\w.]+)"/gu)];
		if (names.length === 0) {
			reference("empty mutation selection", gradle, match[0]);
		}
		for (const [, name] of names) {
			if (name !== undefined && !targets.has(name)) {
				reference("unresolved mutation target", gradle, name);
			}
		}
	}
}

export function trackedReferences(files: Sources, move: Names, reference: Reference) {
	const paths = new Map<string, string>();
	const roots = new Set<string>();
	const production = new Map<string, string>();
	const tests = new Set<string>();
	for (const file of files.keys()) {
		if (
			(!file.startsWith(main) && !file.startsWith(testRoot)) ||
			file.endsWith("/package-info.java")
		) {
			continue;
		}
		const to = move.paths.get(file) ?? file;
		if (file !== to) {
			const dir = file.startsWith(main) ? main : testRoot;
			roots.add(file.slice(dir.length).split("/")[0] ?? "");
		}
		if (file.startsWith(main)) {
			paths.set(`main/${file.slice(main.length)}`, `main/${to.slice(main.length)}`);
			production.set(typeName(file), typeName(to));
		} else {
			paths.set(`test/${file.slice(testRoot.length)}`, `test/${to.slice(testRoot.length)}`);
			tests.add(typeName(file));
		}
	}
	// The CI guide abbreviates resource filters and Java packages on the same line.
	const workflow = files.get(".github/workflows/cicd.yml") ?? "";
	const resourceFilters = new Set(
		[
			...workflow.matchAll(
				/- ['"]server\/application\/src\/(?:main|test)\/resources\/(?<filter>[^'"]+)['"]/gu,
			),
		].map((hit) => hit.groups?.filter ?? ""),
	);
	const build = files.get(gradle) ?? "";
	const floors = coverage(gradle, build, production, move.root, reference);
	mutations(build, production, tests, reference);
	for (const [file, source] of files) {
		if (
			source.includes("de/tum/cit/aet/hephaestus/") ||
			(source.includes("/") && /[*?[]/u.test(source))
		) {
			pathReferences(paths, file, source, reference, roots, resourceFilters);
		}
		if (file.startsWith("scripts/kubernetes-chart-render-")) {
			for (const match of source.matchAll(/javaCapacityConstant\(\s*"(?<name>[\w/]+\.java)"/gu)) {
				const name = match[1] ?? "";
				const to = move.paths.get(main + name);
				if (to !== undefined) {
					reference("capacity test source", file, name, name, to.slice(main.length));
				}
			}
		}
	}
	return (file: string, name: string, to: string) => {
		if (file === gradle && floors.has(name)) {
			return true;
		}
		if (TEST_DURATIONS.has(file) && to === "?") {
			// A past duration can outlive a removed test. Only a source declaration gives it a new identity.
			reference("historical test duration", file, name, name, name);
			return true;
		}
		if (illustration(file) || file.startsWith("docs/decisions/")) {
			reference("historical example", file, name, name, name);
			return true;
		}
		if (
			file === gradle ||
			file === "server/pmd-ruleset.xml" ||
			file === "scripts/check-pmd-canary.ts" ||
			TEST_DURATIONS.has(file) ||
			file.startsWith("docs/")
		) {
			reference("source reference", file, name, name, to);
			return true;
		}
		return false;
	};
}
