/**
 * Each primitive in `webapp/src/components/ui/` has a story file of its own. The story proves that UI
 * SDK's keyboard and ARIA contract survives our look (ADR 0171, `webapp/DESIGN.md` § Component
 * contract).
 *
 * A primitive is a `ui/*.tsx` file that exports a PascalCase name. Its story is the sibling
 * `<name>.stories.tsx`. A gallery such as `motion.stories.tsx` does not count for a primitive: it
 * proves a rule across primitives, not the contract of one.
 *
 * A primitive with a story also meets the docs standard of
 * `.claude/skills/storybook-components/rules/primitive-docs.md`: the parts that the standard marks
 * "checked" (see `docsGaps`).
 *
 * `WITHOUT_STORY` and `WITHOUT_DOCS` are shrink-only. An entry that no longer needs to be there, or
 * whose file is gone, fails the check, so neither list can go stale.
 */
import { readdir, readFile } from "node:fs/promises";
import path from "node:path";

import { parseSync } from "vite-plus";

const REPO_ROOT = path.resolve(import.meta.dirname, "..");
const PRIMITIVE_TREE = "webapp/src/components/ui";

/** The primitives that had no story when this check started. Remove an entry when its story lands. */
export const WITHOUT_STORY: ReadonlySet<string> = new Set([
	"alert-dialog",
	"checkbox",
	"collapsible",
	"combobox",
	"command",
	"dialog",
	"drawer",
	"hover-card",
	"label",
	"listbox",
	"popover",
	"radio-group",
	"sheet",
	"tabs",
	"tooltip",
]);

/** The primitives with a story that did not meet the docs standard when it started. */
export const WITHOUT_DOCS: ReadonlySet<string> = new Set([
	"ToastHost",
	"accordion",
	"alert",
	"avatar",
	"badge",
	"breadcrumb",
	"bubble",
	"button",
	"button-group",
	"calendar",
	"card",
	"chart",
	"code-block",
	"dropdown-menu",
	"empty",
	"field",
	"input",
	"input-group",
	"item",
	"kbd",
	"marker",
	"message",
	"message-scroller",
	"pagination",
	"popup-motion",
	"progress",
	"scroll-area",
	"select",
	"separator",
	"sidebar",
	"skeleton",
	"spinner",
	"switch",
	"table",
	"textarea",
	"timeline",
	"toggle",
	"toggle-group",
	"tree",
]);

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

/** What a primitive's docs miss, by the "checked" items of the docs standard. */
export function docsGaps(
	primitiveSource: string,
	storySource: string,
	exported: readonly string[],
): string[] {
	const gaps: string[] = [];
	const meta = /preview\.meta\(\{(?<meta>[\s\S]*?)\n\}\);/u.exec(storySource)?.groups?.meta ?? "";
	const root = /\bcomponent:\s*(?<root>\w+)/u.exec(meta)?.groups?.root;
	if (!/\btags:\s*\[[^\]]*"autodocs"/u.test(meta)) {
		gaps.push('the meta has no tags: ["autodocs"]');
	}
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
			!doc.includes("https://ui-sdk.dev/docs/components/")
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
	/** Every primitive, by its file name without `.tsx`. */
	primitives: readonly string[];
	/** Primitives with no story that `WITHOUT_STORY` does not name. */
	missing: readonly string[];
	/** `WITHOUT_STORY` entries that now have a story, or are no longer a primitive. */
	stale: readonly string[];
	/** Primitives with a story whose docs miss a checked part, which `WITHOUT_DOCS` does not name. */
	undocumented: readonly { primitive: string; gaps: readonly string[] }[];
	/** `WITHOUT_DOCS` entries that now meet the standard, or have no story or file. */
	staleDocs: readonly string[];
}

export async function measure(
	root: string,
	withoutStory: ReadonlySet<string> = WITHOUT_STORY,
	withoutDocs: ReadonlySet<string> = WITHOUT_DOCS,
): Promise<Measurement> {
	const directory = path.join(root, PRIMITIVE_TREE);
	const names = new Set(await readdir(directory));
	const primitives: string[] = [];
	const gapsOf = new Map<string, string[]>();
	const hasStory = (primitive: string): boolean => names.has(`${primitive}.stories.tsx`);
	for (const name of [...names].toSorted()) {
		if (!name.endsWith(".tsx") || /\.(?:stories|test)\.tsx$/u.test(name)) {
			continue;
		}
		const source = await readFile(path.join(directory, name), "utf8");
		const exported = exportedComponents(name, source);
		if (exported.length === 0) {
			continue;
		}
		const primitive = name.slice(0, -".tsx".length);
		primitives.push(primitive);
		if (hasStory(primitive)) {
			const story = await readFile(path.join(directory, `${primitive}.stories.tsx`), "utf8");
			gapsOf.set(primitive, docsGaps(source, story, exported));
		}
	}
	const missing = primitives.filter(
		(primitive) => !hasStory(primitive) && !withoutStory.has(primitive),
	);
	const stale = [...withoutStory]
		.filter((entry) => !primitives.includes(entry) || hasStory(entry))
		.toSorted();
	const undocumented = [...gapsOf]
		.filter(([primitive, gaps]) => gaps.length > 0 && !withoutDocs.has(primitive))
		.map(([primitive, gaps]) => ({ primitive, gaps }));
	const staleDocs = [...withoutDocs]
		.filter((entry) => (gapsOf.get(entry)?.length ?? 0) === 0)
		.toSorted();
	return { primitives, missing, stale, undocumented, staleDocs };
}

if (import.meta.main) {
	const { primitives, missing, stale, undocumented, staleDocs } = await measure(REPO_ROOT);
	if (primitives.length === 0) {
		console.error(`No primitives found under ${PRIMITIVE_TREE} — this check would pass unchecked.`);
		process.exit(1);
	}
	for (const primitive of missing) {
		console.error(
			`${PRIMITIVE_TREE}/${primitive}.tsx: add ${primitive}.stories.tsx. Its play functions assert the keys, name, role and state of its APG pattern.`,
		);
	}
	for (const entry of stale) {
		console.error(
			`scripts/check-primitive-stories.ts: remove "${entry}" from WITHOUT_STORY. It has a story now, or it is no longer a primitive.`,
		);
	}
	for (const { primitive, gaps } of undocumented) {
		console.error(
			`${PRIMITIVE_TREE}/${primitive}: ${gaps.join("; ")}. See .claude/skills/storybook-components/rules/primitive-docs.md.`,
		);
	}
	for (const entry of staleDocs) {
		console.error(
			`scripts/check-primitive-stories.ts: remove "${entry}" from WITHOUT_DOCS. It meets the docs standard now, or it has no story.`,
		);
	}
	if (missing.length > 0 || stale.length > 0 || undocumented.length > 0 || staleDocs.length > 0) {
		process.exit(1);
	}
	console.log(
		`check-primitive-stories: ${primitives.length - WITHOUT_STORY.size} of ${primitives.length} primitives have a story; ${WITHOUT_STORY.size} still to write. ${primitives.length - WITHOUT_STORY.size - WITHOUT_DOCS.size} meet the docs standard; ${WITHOUT_DOCS.size} still to document.`,
	);
}
