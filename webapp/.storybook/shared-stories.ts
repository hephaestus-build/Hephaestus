import { readdirSync, readFileSync, existsSync } from "node:fs";
import path from "node:path";
import { storyNameFromExport, toId } from "storybook/internal/csf";
import { parseSync } from "vite-plus";
// oxlint-disable-next-line import/no-relative-parent-imports -- Storybook loads its config outside the app resolver.
import type { ReviewEntry } from "../src/stories/review-pages.ts";
// oxlint-disable-next-line import/no-relative-parent-imports -- Storybook loads its config outside the app resolver.
import { primitiveGroups, patternGroup } from "../src/stories/story-groups.ts";
import { startCase } from "./component-name.ts";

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
	const [tool = ""] = parts;
	if (providerNames.has(tool) && itemPages.includes(stem)) {
		// The folder of the tool, so the item page stands with the tool's parts of the Work page.
		return `product/context/queries/${tool}`;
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

const src = path.resolve(import.meta.dirname, "../src");

/** The Storybook title of each story file outside the design system, by its path under `src` without the extension. */
function storyTitles(shared: ReadonlyMap<string, string>) {
	const titles = new Map(shared);
	for (const file of readdirSync(path.join(src, "areas"), { recursive: true, encoding: "utf8" })) {
		if (/\.stories\.tsx?$/u.test(file)) {
			const stem = file.replaceAll("\\", "/").replace(/\.stories\.tsx?$/u, "");
			titles.set(`areas/${stem}`, `product/${stem}`);
		}
	}
	return titles;
}

const TAGS = /tags:\s*\[(?<tags>[^\]]*)\]/gu;

function hasTag(source: string, tag: string) {
	return [...source.matchAll(TAGS)].some(
		(match) => match.groups?.tags?.includes(`"${tag}"`) === true,
	);
}

/**
 * What the Review guide lists: each story file with the `page` or the `drawer-level` tag, and each
 * shared pattern and tool component. A tag on the meta counts for the file, and a tag on a story
 * makes that story the one to open. A tag must be an array literal, because this reads the source.
 */
export function reviewIndex(shared: ReadonlyMap<string, string>) {
	const pages: ReviewEntry[] = [];
	const levels: ReviewEntry[] = [];
	const parts: ReviewEntry[] = [];
	for (const [file, title] of storyTitles(shared)) {
		const story = [".stories.tsx", ".stories.ts"]
			.map((ext) => path.join(src, `${file}${ext}`))
			.find((candidate) => existsSync(candidate));
		if (story === undefined) {
			continue;
		}
		const source = readFileSync(story, "utf8");
		const exports = parseSync(story, source).module.staticExports.flatMap(
			({ start, end, entries }) =>
				entries.flatMap(({ exportName: { name }, isType }) =>
					isType || name === null ? [] : [{ name, text: source.slice(start, end) }],
				),
		);
		const first = exports[0];
		if (first === undefined) {
			continue;
		}
		const meta = source.slice(0, source.indexOf(first.text));
		const entryFor = (opened: { name: string }): ReviewEntry => ({
			file,
			title,
			name: [
				// A tool page has the name of each other tool page, so the tool comes first.
				...(file.startsWith("integrations/")
					? [`${startCase(title.split("/").at(-2) ?? "")}:`]
					: []),
				startCase(path.posix.basename(title)),
			].join(" "),
			docs: toId(title, "docs"),
			open: toId(title, storyNameFromExport(opened.name)),
			stories: exports.length,
		});
		const tagged = (tag: string) =>
			hasTag(meta, tag) ? first : exports.find(({ text }) => hasTag(text, tag));
		const page = tagged("page");
		const level = tagged("drawer-level");
		if (page) {
			pages.push(entryFor(page));
		}
		if (level) {
			levels.push(entryFor(level));
		}
		if (/^(?:patterns|integrations)\//u.test(title)) {
			parts.push(entryFor(first));
		}
	}
	return { pages, levels, parts };
}

// Only link documented siblings with a direct production import. Tests, fixtures and
// type-only imports do not show where a reader can try a component in the product.
export function componentIndex(shared: ReadonlyMap<string, string>) {
	const titles = storyTitles(shared);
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

/** The import graph of the preview. A title is long and is in many lists, so each list gives positions. */
export interface IndexedImports {
	titles: string[];
	/** For each title, the positions in `titles` of the components that it imports. */
	imports: number[][];
}

export function indexedImports(graph: Readonly<Record<string, string[]>>): IndexedImports {
	const titles = [...new Set([...Object.keys(graph), ...Object.values(graph).flat()])];
	const position = new Map(titles.map((title, index) => [title, index]));
	return {
		titles,
		imports: titles.map((title) =>
			(graph[title] ?? []).flatMap((dependency) => position.get(dependency) ?? []),
		),
	};
}
