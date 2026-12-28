/**
 * Each primitive in `webapp/src/components/ui/` has a story file of its own. The story proves that UI
 * SDK's keyboard and ARIA contract survives our look (ADR 0171, `webapp/DESIGN.md` § Component
 * contract).
 *
 * A primitive is a `.ts` or `.tsx` module in `ui/` that exports a PascalCase name. Its story is the sibling
 * `<name>.stories.tsx`. A gallery such as `motion.stories.tsx` does not count for a primitive: it
 * proves a rule across primitives, not the contract of one.
 *
 * A primitive with a story also meets the docs standard of
 * `.claude/skills/storybook-components/rules/primitive-docs.md`: the parts that the standard marks
 * "checked" (see `docsGaps`).
 */
import { readdir, readFile } from "node:fs/promises";
import path from "node:path";

import { parseSync } from "vite-plus";

// oxlint-disable-next-line import/no-relative-parent-imports -- The web app owns the library entries and their Storybook names.
import { groups as libraryGroups, primitiveId } from "../webapp/src/stories/primitive-groups.ts";

const REPO_ROOT = path.resolve(import.meta.dirname, "..");
const PRIMITIVE_TREE = "webapp/src/components/ui";

/** An all-caps constant such as `POPUP_MOTION` is not a component. */
const COMPONENT_NAME = /^[A-Z][a-z]/u;

/** The components that a module exports by value, in source order. A type export is not one. */
const exportedComponents = (file: string, source: string): string[] =>
	parseSync(file, source).module.staticExports.flatMap((statement) =>
		statement.entries.flatMap((entry) => {
			const { name } = entry.exportName;
			return name !== null && COMPONENT_NAME.test(name) && !entry.isType ? [name] : [];
		}),
	);

/** A UI SDK component that the primitive renders: any entry of `@ui-sdk/react` except the toolkit. */
const SDK_COMPONENT = /from "@ui-sdk\/react\/(?!primitive")[\w-]+"/u;

/** UI SDK components that a person does not operate, so their story drives no key. */
const NOT_OPERATED = new Set(["avatar", "field", "meter", "progress", "separator", "timeline"]);

/** Whether the primitive renders a UI SDK component that a person operates with the keyboard. */
const operated = (source: string): boolean =>
	[...source.matchAll(/from "@ui-sdk\/react\/(?<entry>[\w-]+)"/gu)].some(
		({ groups }) =>
			groups?.entry !== undefined &&
			groups.entry !== "primitive" &&
			!NOT_OPERATED.has(groups.entry),
	);

/** The JSDoc block that ends right before the declaration of `name`, or `""`. */
function jsdocOf(source: string, name: string): string {
	const declaration = new RegExp(
		String.raw`/\*\*(?<doc>(?:(?!\*/)[\s\S])*)\*/\s*(?:export\s+)?(?:function\s+${name}\b|const\s+${name}\b)`,
		"u",
	);
	return declaration.exec(source)?.groups?.doc ?? "";
}

/** Both preview.meta and preview.type<…>().meta take the component metadata as their first argument. */
function storyMeta(source: string) {
	for (const statement of parseSync("component.stories.tsx", source).program.body) {
		if (statement.type !== "VariableDeclaration") {
			continue;
		}
		for (const { init } of statement.declarations) {
			if (
				init?.type !== "CallExpression" ||
				init.callee.type !== "MemberExpression" ||
				init.callee.property.type !== "Identifier" ||
				init.callee.property.name !== "meta"
			) {
				continue;
			}
			const [options] = init.arguments;
			if (options?.type === "ObjectExpression") {
				return source.slice(options.start, options.end);
			}
		}
	}
	return "";
}

/** What a primitive's docs miss, by the "checked" items of the docs standard. */
export function docsGaps(
	primitiveSource: string,
	storySource: string,
	exported: readonly string[],
): string[] {
	const gaps: string[] = [];
	const meta = storyMeta(storySource);
	const root = /\bcomponent:\s*(?<root>\w+)/u.exec(meta)?.groups?.root;
	if (root === undefined) {
		gaps.push("the meta names no component");
	} else {
		const doc = jsdocOf(primitiveSource, root);
		if (!/^\s*\*\s*\*\*Use it\*\*/mu.test(doc) || !/^\s*\*\s*\*\*Not for\*\*/mu.test(doc)) {
			gaps.push(`the JSDoc of ${root} has no **Use it** and **Not for** lines`);
		}
		const parts = exported.filter((name) => name !== root);
		const listed = /\bsubcomponents:\s*\{(?<listed>[^}]*)\}/u.exec(meta)?.groups?.listed ?? "";
		const unlisted = parts.filter((part) => !new RegExp(String.raw`\b${part}\b`, "u").test(listed));
		if (unlisted.length > 0) {
			gaps.push(`subcomponents does not name ${unlisted.join(", ")}`);
		}
		if (
			SDK_COMPONENT.test(primitiveSource) &&
			!doc.includes("https://ui-sdk.dev/docs/react/components/")
		) {
			gaps.push(`the JSDoc of ${root} has no link to its UI SDK docs`);
		}
	}
	if (!/\btheme:\s*"dark"/u.test(storySource)) {
		gaps.push('no story sets globals: { theme: "dark" }');
	}
	if (operated(primitiveSource) && !/\bcheckPattern\(|\.keyboard\(|\.tab\(/u.test(storySource)) {
		gaps.push("no play drives the keyboard (checkPattern, userEvent.keyboard or userEvent.tab)");
	}
	return gaps;
}

export interface Measurement {
	/** Every primitive, by its file name without its extension. */
	primitives: readonly string[];
	missing: readonly string[];
	undocumented: readonly { primitive: string; gaps: readonly string[] }[];
}

export async function measure(root: string): Promise<Measurement> {
	const directory = path.join(root, PRIMITIVE_TREE);
	const names = new Set(await readdir(directory));
	const primitives: string[] = [];
	const gapsOf = new Map<string, string[]>();
	const hasStory = (primitive: string): boolean => names.has(`${primitive}.stories.tsx`);
	for (const name of [...names].toSorted()) {
		if (!/\.tsx?$/u.test(name) || /\.(?:stories|test)\.tsx?$/u.test(name)) {
			continue;
		}
		const source = await readFile(path.join(directory, name), "utf8");
		const exported = exportedComponents(name, source);
		if (exported.length === 0) {
			continue;
		}
		const primitive = path.parse(name).name;
		primitives.push(primitive);
		if (hasStory(primitive)) {
			const story = await readFile(path.join(directory, `${primitive}.stories.tsx`), "utf8");
			gapsOf.set(primitive, docsGaps(source, story, exported));
		}
	}
	const missing = primitives.filter((primitive) => !hasStory(primitive));
	const undocumented = [...gapsOf]
		.filter(([, gaps]) => gaps.length > 0)
		.map(([primitive, gaps]) => ({ primitive, gaps }));
	return { primitives, missing, undocumented };
}

/** Compare the names that build the docs links with the actual primitive file stems. */
export function catalogGaps(primitives: readonly string[], entries: readonly string[]) {
	const expected = new Set(primitives.map((name) => name.toLowerCase()));
	const found = new Set<string>();
	const gaps: string[] = [];
	for (const part of entries) {
		const id = primitiveId(part);
		if (!expected.has(id)) {
			gaps.push(`Unknown primitive in the library: ${part}`);
		}
		if (found.has(id)) {
			gaps.push(`Duplicate primitive in the library: ${part}`);
		}
		found.add(id);
	}
	for (const id of expected) {
		if (!found.has(id)) {
			gaps.push(`Missing library preview for ${id}`);
		}
	}
	return gaps;
}

if (import.meta.main) {
	const { primitives, missing, undocumented } = await measure(REPO_ROOT);
	if (primitives.length === 0) {
		console.error(`No primitives found under ${PRIMITIVE_TREE} — this check would pass unchecked.`);
		process.exit(1);
	}
	for (const primitive of missing) {
		console.error(
			`${PRIMITIVE_TREE}/${primitive}: add ${primitive}.stories.tsx. Its play functions assert the keys, name, role and state of its APG pattern.`,
		);
	}
	for (const { primitive, gaps } of undocumented) {
		console.error(
			`${PRIMITIVE_TREE}/${primitive}: ${gaps.join("; ")}. See .claude/skills/storybook-components/rules/primitive-docs.md.`,
		);
	}
	const gaps = catalogGaps(
		primitives,
		libraryGroups.flatMap(({ parts }) => [...parts]),
	);
	for (const gap of gaps) {
		console.error(`${gap}. Check webapp/src/stories/primitive-groups.ts.`);
	}
	if (missing.length > 0 || undocumented.length > 0 || gaps.length > 0) {
		process.exit(1);
	}
	console.log(
		`check-primitive-stories: all ${primitives.length} primitives have stories, documentation and one library entry.`,
	);
}
