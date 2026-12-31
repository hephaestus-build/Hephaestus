import { readdirSync, readFileSync, existsSync } from "node:fs";
import path from "node:path";
import { parseSync } from "vite-plus";
// oxlint-disable-next-line import/no-relative-parent-imports -- Storybook loads its config outside the app resolver.
import { primitiveGroups, patternGroup } from "../src/stories/story-groups.ts";

// Checks compare behavior across components. They appear under Design system.
const checks = [
	"story-viewport",
	"design-system-axes",
	"focus",
	"keyboard-focus",
	"motion",
	"overlay-arrival",
	"overlay-reflow",
];

const providerNames = new Map([
	["github", "GitHub"],
	["gitlab", "GitLab"],
	["slack", "Slack"],
	["outline", "Outline"],
	["figma", "Figma"],
]);

const itemPages = ["WorkPage", "ThreadPage"];

function storyFiles(prefix: string, stems: string[]) {
	if (prefix.startsWith("integrations/")) {
		// Item pages live beside the tool components, but belong to Work in the sidebar.
		return `!(${itemPages.join("|")}).stories.@(ts|tsx)`;
	}
	return prefix.startsWith("patterns/")
		? "*.stories.@(ts|tsx)"
		: `@(${stems.join("|")}).stories.@(ts|tsx)`;
}

function integrationGroup(relative: string, stem: string) {
	const parts = relative.split("/").slice(0, -1);
	const provider = providerNames.get(parts[0] ?? "");
	if (provider !== undefined && itemPages.includes(stem)) {
		return `product/work/${provider}`;
	}
	const labels = new Map([
		...providerNames,
		["pull-request", parts[0] === "gitlab" ? "Merge request" : "Pull request"],
		["pull-request-review", "Pull request review"],
	]);
	return [
		"integrations",
		...parts.map((part) => labels.get(part) ?? part.charAt(0).toUpperCase() + part.slice(1)),
	].join("/");
}

/** Flatten subfolders inside a task so each pattern has one predictable sidebar name. */
export function sharedStories() {
	const titles = new Map<string, string>();
	const groups = new Map<string, Map<string, string[]>>();
	const assigned = new Map(
		primitiveGroups.flatMap(({ prefix, files }) => files.map((file) => [file, prefix] as const)),
	);
	for (const check of checks) {
		assigned.set(check, "design-system/Checks");
	}
	assigned.set("FeatureFlagDevTools", "design-system/Tools");
	assigned.set("RouteError", patternGroup("status"));
	for (const root of ["components", "runtime", "integrations"]) {
		const paths = readdirSync(path.resolve(import.meta.dirname, "../src", root), {
			recursive: true,
			encoding: "utf8",
		}).sort();
		for (const file of paths) {
			const relative = file.replaceAll("\\", "/");
			if (
				!/\.stories\.tsx?$/u.test(relative) ||
				(root === "components" && /^(?:design-system|brand|icons|figma)\//u.test(relative))
			) {
				continue;
			}
			const folder = path.posix.join(root, path.posix.dirname(relative));
			const stem = path.posix.basename(relative).replace(/\.stories\.tsx?$/u, "");
			const [tree, task] = relative.split("/");
			let prefix = assigned.get(stem);
			if (tree === "patterns") {
				prefix = patternGroup(task ?? "");
			} else if (root === "integrations") {
				prefix = integrationGroup(relative, stem);
			} else if (tree === "practice-vocabulary") {
				prefix = patternGroup(tree);
			} else {
				assigned.delete(stem);
			}
			if (prefix === undefined) {
				throw new Error(`No Storybook group for ${root}/${relative}`);
			}

			const folders = groups.get(prefix) ?? new Map<string, string[]>();
			const stems = folders.get(folder) ?? [];
			stems.push(stem);
			folders.set(folder, stems);
			groups.set(prefix, folders);
			if (!prefix.startsWith("design-system/")) {
				titles.set(`${folder}/${stem}`, `${prefix}/${stem}`);
			}
		}
	}
	if (assigned.size > 0) {
		throw new Error(`Missing stories: ${[...assigned.keys()].join(", ")}`);
	}
	if (new Set(titles.values()).size !== titles.size) {
		throw new Error("Duplicate Storybook title inside a task");
	}
	const entries = [...groups].flatMap(([titlePrefix, folders]) =>
		[...folders].map(([folder, stems]) => ({
			directory: `../src/${folder}`,
			titlePrefix,
			files: storyFiles(titlePrefix, stems),
		})),
	);
	for (const [folder, tool] of providerNames) {
		const directory = path.resolve(import.meta.dirname, "../src/integrations", folder);
		// Storybook warns about a pattern that no file matches.
		if (readdirSync(directory).some((file) => file.endsWith(".mdx"))) {
			entries.push({
				directory: `../src/integrations/${folder}`,
				titlePrefix: `integrations/${tool}`,
				files: "*.mdx",
			});
		}
	}
	return { entries, titles };
}

// Only link documented siblings with a direct production import. Tests, fixtures and
// type-only imports do not show where a reader can try a component in the product.
export function componentIndex(shared: ReadonlyMap<string, string>) {
	const src = path.resolve(import.meta.dirname, "../src");
	const titles = new Map(shared);
	for (const file of readdirSync(path.join(src, "areas"), { recursive: true, encoding: "utf8" })) {
		if (/\.stories\.tsx?$/u.test(file)) {
			const stem = file.replaceAll("\\", "/").replace(/\.stories\.tsx?$/u, "");
			titles.set(`areas/${stem}`, `product/${stem}`);
		}
	}
	const graph: Record<string, string[]> = {};
	const modules: Record<string, string> = {};
	const parts: Record<string, string[]> = {};
	for (const [stem, title] of titles) {
		const source = [".tsx", ".ts"]
			.map((ext) => path.join(src, `${stem}${ext}`))
			.find((file) => existsSync(file));
		if (source === undefined) {
			continue;
		}
		if (shared.has(stem)) {
			modules[title] = `@/${stem}`;
		}
		const imports = new Set<string>();
		const { staticImports, staticExports } = parseSync(source, readFileSync(source, "utf8")).module;
		if (title.startsWith("ui/")) {
			parts[path.posix.basename(stem)] = staticExports.flatMap(({ entries }) =>
				entries.flatMap(({ exportName: { name }, isType }) =>
					!isType && name !== null && /^[A-Z].*[a-z]/u.test(name) ? [name] : [],
				),
			);
		}
		for (const entry of staticImports) {
			if (!entry.entries.some((part) => !part.isType)) {
				continue;
			}
			const specifier = entry.moduleRequest.value;
			const dependency = specifier.startsWith("@/")
				? specifier.slice(2)
				: path.posix.join(path.posix.dirname(stem), specifier);
			const target = titles.get(dependency.replace(/\.tsx?$/u, ""));
			if (target !== undefined) {
				imports.add(target);
			}
		}
		graph[title] = [...imports];
	}
	return { graph, parts, modules };
}
