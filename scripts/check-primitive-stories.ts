/**
 * Each primitive in `webapp/src/components/ui/` has a story file of its own. The story proves that UI
 * SDK's keyboard and ARIA contract survives our look (ADR 0171, `webapp/DESIGN.md` § Component
 * contract).
 *
 * A primitive is a `ui/*.tsx` file that exports a PascalCase name. Its story is the sibling
 * `<name>.stories.tsx`. A gallery such as `motion.stories.tsx` does not count for a primitive: it
 * proves a rule across primitives, not the contract of one.
 *
 * `WITHOUT_STORY` is shrink-only. An entry that has a story, or whose file is gone, fails the check, so
 * the list cannot go stale.
 */
import { readdir, readFile } from "node:fs/promises";
import path from "node:path";

import { parseSync } from "vite-plus";

const REPO_ROOT = path.resolve(import.meta.dirname, "..");
const PRIMITIVE_TREE = "webapp/src/components/ui";

/** The primitives that had no story when this check started. Remove an entry when its story lands. */
export const WITHOUT_STORY: ReadonlySet<string> = new Set([
	"alert-dialog",
	"alert",
	"avatar",
	"badge",
	"breadcrumb",
	"bubble",
	"button-group",
	"calendar",
	"card",
	"chart",
	"checkbox",
	"collapsible",
	"combobox",
	"command",
	"dialog",
	"drawer",
	"empty",
	"field",
	"hover-card",
	"input-group",
	"item",
	"label",
	"listbox",
	"marker",
	"message-scroller",
	"message",
	"pagination",
	"popover",
	// The motion helpers of every overlay. `motion.stories.tsx` proves them across the overlays, so
	// this entry can stay until a story of their own says more.
	"popup-motion",
	"progress",
	"questionnaire",
	"radio-group",
	"scroll-area",
	"separator",
	"sheet",
	"sidebar",
	"skeleton",
	"spinner",
	"table",
	"tabs",
	"textarea",
	"tooltip",
]);

/** An all-caps constant such as `POPUP_MOTION` is not a component. */
const COMPONENT_NAME = /^[A-Z][a-z]/u;

const exportsComponent = (file: string, source: string): boolean =>
	parseSync(file, source).module.staticExports.some((statement) =>
		statement.entries.some((entry) => {
			const { name } = entry.exportName;
			return name !== null && COMPONENT_NAME.test(name);
		}),
	);

export interface Measurement {
	/** Every primitive, by its file name without `.tsx`. */
	primitives: readonly string[];
	/** Primitives with no story that `WITHOUT_STORY` does not name. */
	missing: readonly string[];
	/** `WITHOUT_STORY` entries that now have a story, or are no longer a primitive. */
	stale: readonly string[];
}

export async function measure(
	root: string,
	withoutStory: ReadonlySet<string> = WITHOUT_STORY,
): Promise<Measurement> {
	const directory = path.join(root, PRIMITIVE_TREE);
	const names = new Set(await readdir(directory));
	const primitives: string[] = [];
	for (const name of [...names].toSorted()) {
		if (!name.endsWith(".tsx") || /\.(?:stories|test)\.tsx$/u.test(name)) {
			continue;
		}
		if (exportsComponent(name, await readFile(path.join(directory, name), "utf8"))) {
			primitives.push(name.slice(0, -".tsx".length));
		}
	}
	const hasStory = (primitive: string): boolean => names.has(`${primitive}.stories.tsx`);
	const missing = primitives.filter(
		(primitive) => !hasStory(primitive) && !withoutStory.has(primitive),
	);
	const stale = [...withoutStory]
		.filter((entry) => !primitives.includes(entry) || hasStory(entry))
		.toSorted();
	return { primitives, missing, stale };
}

if (import.meta.main) {
	const { primitives, missing, stale } = await measure(REPO_ROOT);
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
	if (missing.length > 0 || stale.length > 0) {
		process.exit(1);
	}
	console.log(
		`check-primitive-stories: ${primitives.length - WITHOUT_STORY.size} of ${primitives.length} primitives have a story; ${WITHOUT_STORY.size} still to write.`,
	);
}
