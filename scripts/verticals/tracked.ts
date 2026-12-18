import { main, type Sources, testRoot, typeName } from "./paths.ts";
import type { Names } from "./references.ts";

type Reference = (surface: string, file: string, name: string, from?: string, to?: string) => void;

const gradle = "server/application/build.gradle.kts";
export const sourcePath =
	/(?:(?:server\/application\/)?(?:src\/)?(?<scope>main|test|\*\*)\/java\/)?de\/tum\/cit\/aet\/hephaestus\/(?<path>[\w$*/-]+(?:\\?\.java)?)/gu;

function illustration(file: string) {
	return (
		file === "scripts/move-vertical.test.ts" ||
		file === "scripts/check-configuration-reference.test.ts" ||
		file === "webapp/src/stories/practice-detail-story-mock-data.ts" ||
		file === "webapp/src/components/admin/practice-reviews/fixtures.ts" ||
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
		file === "webapp/src/components/practice-guidance/practice-svg.test.ts"
	);
}

function destinations(paths: Sources, match: RegExpExecArray, direct: boolean) {
	const token = match[0];
	const path = match.groups?.path ?? "";
	const scope = match.groups?.scope;
	const input = scope === "main" || scope === "test" ? [scope] : ["main", "test"];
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

function pathReferences(paths: Sources, file: string, source: string, reference: Reference) {
	const workflow = file.startsWith(".github/workflows/");
	const owners = file === ".github/CODEOWNERS";
	const direct =
		file.endsWith("/ContentSourceContractTest.java") &&
		source.includes("Files.list(PROVIDERS_DIR)");
	for (const match of source.matchAll(sourcePath)) {
		const token = match[0];
		const replacements = destinations(paths, match, direct);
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
	for (const hit of block.matchAll(/"(?<pkg>[a-z][\w.]+)"(?<floor>\s+to\s+"[\d.]+")?/gu)) {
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
		if (file.startsWith(main)) {
			paths.set(`main/${file.slice(main.length)}`, `main/${to.slice(main.length)}`);
			production.set(typeName(file), typeName(to));
		} else {
			paths.set(`test/${file.slice(testRoot.length)}`, `test/${to.slice(testRoot.length)}`);
			tests.add(typeName(file));
		}
	}
	const build = files.get(gradle) ?? "";
	const floors = coverage(gradle, build, production, move.root, reference);
	mutations(build, production, tests, reference);
	for (const [file, source] of files) {
		if (source.includes("de/tum/cit/aet/hephaestus/")) {
			pathReferences(paths, file, source, reference);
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
		if (file === "server/application/integration-test-durations.json" && to === "?") {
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
			file === "server/application/integration-test-durations.json" ||
			file.startsWith("docs/")
		) {
			reference("source reference", file, name, name, to);
			return true;
		}
		return false;
	};
}
