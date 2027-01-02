/**
 * The curated style of the pictures in the shipped Learning entries. The server already refuses unsafe markup and a
 * picture that its page does not show. It accepts any safe picture. These checks cover that gap.
 * `docs/contributor/practice-visuals.mdx` is the style guide that they enforce.
 */
import assert from "node:assert/strict";
import { globSync, readdirSync, readFileSync } from "node:fs";
import path from "node:path";
import { test } from "node:test";
import { fileURLToPath } from "node:url";

import { fromMarkdown } from "mdast-util-from-markdown";

const LEARNING = fileURLToPath(
	new URL("../server/application/src/main/resources/learning/", import.meta.url),
);

// The classes the webapp maps to theme tokens (`PRACTICE_SVG_THEME` in `PracticeVisual.tsx`).
const THEME_CLASSES = new Set([
	"pv-fill-ink",
	"pv-fill-muted",
	"pv-fill-surface",
	"pv-fill-accent",
	"pv-fill-accent-soft",
	"pv-stroke-ink",
	"pv-stroke-muted",
	"pv-stroke-line",
	"pv-stroke-accent",
	// The code font, for one code token.
	"pv-mono",
]);
const DESCRIPTION_LENGTH = 250;
// The words of a visual: titles, labels and examples together. Another figure has no limit.
const VISUAL_WORDS = 24;
// The style guide's one value set for each drawing attribute. An attribute that is not listed is free.
const DRAWING_VALUES: Record<string, ReadonlySet<string>> = {
	"font-size": new Set(["15", "16"]),
	"font-weight": new Set(["600"]),
	"stroke-width": new Set(["1.5", "2"]),
	rx: new Set(["3", "8", "12"]),
	// Opacity gives a different contrast in each theme, so no value is allowed.
	opacity: new Set(),
	"fill-opacity": new Set(),
	"stroke-opacity": new Set(),
};
// A screen reader already announces an image, so this opening repeats it.
const REDUNDANT_OPENING = /^(?:image|picture) of\b/iu;
// The server accepts only well-formed SVG with no style element, so a flat scan finds every attribute.
const ATTRIBUTE = /\s(?<name>[\w:-]+)=(?<quote>["'])(?<value>.*?)\k<quote>/gsu;
const TEXT = /<text\b[^>]*>(?<content>.*?)<\/text>/gsu;
const TAG = /<[^>]*>/gu;

type Markdown = ReturnType<typeof fromMarkdown>;
type MarkdownNode = Markdown | Markdown["children"][number];

const read = (file: string) => readFileSync(path.join(LEARNING, file), "utf8");

function attributesOf(svg: string) {
	return [...svg.matchAll(ATTRIBUTE)].map(({ groups }) => ({
		name: groups?.name ?? "",
		value: groups?.value ?? "",
	}));
}

/** The root viewBox as `[x, y, width, height]`. */
function canvasOf(svg: string): number[] {
	const viewBox = attributesOf(svg).find(({ name }) => name === "viewBox")?.value ?? "";
	return viewBox.trim().split(/\s+/u).map(Number);
}

/** Colors that do not follow the theme: a class other than `pv-*`, or a fill or stroke other than none. */
function fixedColors(svg: string): string[] {
	return attributesOf(svg).flatMap(({ name, value }) => {
		if (name === "class") {
			return value
				.trim()
				.split(/\s+/u)
				.filter((token) => !THEME_CLASSES.has(token))
				.map((token) => `class "${token}"`);
		}
		return (name === "fill" || name === "stroke") && value !== "none" ? [`${name}="${value}"`] : [];
	});
}

/** Drawing attributes with a value outside the style guide's set, such as a third text size. */
function offGrammar(svg: string): string[] {
	return attributesOf(svg).flatMap(({ name, value }) => {
		const allowed = DRAWING_VALUES[name];
		return allowed === undefined || allowed.has(value) ? [] : [`${name}="${value}"`];
	});
}

/** The words of every text element, with the markup of a tspan removed. */
function wordsOf(svg: string): string[] {
	return [...svg.matchAll(TEXT)].flatMap(({ groups }) =>
		(groups?.content ?? "").replaceAll(TAG, " ").split(/\s+/u).filter(Boolean),
	);
}

function assertVisualWords(file: string, svg: string) {
	const words = wordsOf(svg);
	assert.ok(
		words.length <= VISUAL_WORDS,
		`${file}: ${VISUAL_WORDS} words or fewer, titles, labels and examples together, not ${words.length}`,
	);
}

/** The checks that every bundled picture and every starter template shares. */
function assertPicture(file: string, svg: string, maxHeight: number) {
	const [x, y, width, height] = canvasOf(svg);
	assert.deepEqual([x, y, width], [0, 0, 640], `${file}: viewBox "0 0 640 H"`);
	assert.ok(
		(height ?? Number.NaN) <= maxHeight,
		`${file}: the viewBox height is ${maxHeight} or less`,
	);
	assert.deepEqual(fixedColors(svg), [], `${file}: color with pv-* classes only`);
	assert.deepEqual(
		offGrammar(svg),
		[],
		`${file}: sizes, weights, strokes and radii of the style guide`,
	);
}

function assertDescription(alt: string, label: string) {
	assert.doesNotMatch(alt, REDUNDANT_OPENING, label);
	assert.ok(
		alt.length <= DESCRIPTION_LENGTH,
		`${label}: ${DESCRIPTION_LENGTH} characters or fewer`,
	);
}

function* nodesOf(node: MarkdownNode): Generator<MarkdownNode> {
	yield node;
	if ("children" in node) {
		for (const child of node.children) {
			yield* nodesOf(child);
		}
	}
}

/** The pictures that a page shows. */
const imagesOf = (markdown: string) =>
	[...nodesOf(fromMarkdown(markdown))].flatMap((image) =>
		image.type === "image" ? [{ url: image.url, alt: image.alt ?? "" }] : [],
	);

const pictures = globSync("*/*/*.svg", { cwd: LEARNING }).toSorted();
const shown = new Map(
	globSync("*/*/*.md", { cwd: LEARNING }).flatMap((page) =>
		imagesOf(read(page)).map(({ url, alt }) => [path.join(path.dirname(page), url), alt] as const),
	),
);

await test("every picture of a shipped entry stands on its page", () => {
	assert.ok(pictures.length > 0, "the shipped entries have pictures");
	assert.deepEqual(pictures, [...shown.keys()].toSorted());
});

for (const [file, alt] of shown) {
	const visual = path.basename(file) === "visual.svg";
	await test(`${file} follows the style guide`, () => {
		const svg = read(file);
		assertPicture(file, svg, visual ? 320 : 480);
		if (visual) {
			assertVisualWords(file, svg);
		}
		assertDescription(alt, `${file}: the description`);
	});
}

// The admin docs offer these starters, so they show the same grammar as the bundled pictures.
const STARTERS = fileURLToPath(new URL("../docs/public/", import.meta.url));
const starters = readdirSync(STARTERS).filter((name) =>
	/^practice-visual-template.*\.svg$/u.test(name),
);

await test("the starter templates follow the style guide", () => {
	assert.ok(starters.length > 0, "docs/public/ has starter templates");
	for (const starter of starters) {
		const svg = readFileSync(path.join(STARTERS, starter), "utf8");
		assertPicture(starter, svg, 320);
		assertVisualWords(starter, svg);
	}
});

// The checks above pass silently if their helpers see nothing, so each helper is proved on a failure.

await test("the color check finds a class outside the theme and a fixed color", () => {
	const svg = `<svg viewBox="0 0 640 320">
		<rect class="pv-fill-surface brand" fill='#d33'/>
		<path class="pv-stroke-accent" fill="none" stroke="currentColor"/>
	</svg>`;
	assert.deepEqual(fixedColors(svg), ['class "brand"', 'fill="#d33"', 'stroke="currentColor"']);
	assert.deepEqual(canvasOf(svg), [0, 0, 640, 320]);
});

await test("the grammar check finds an off size, weight, stroke, radius and any opacity", () => {
	const svg = `<svg viewBox="0 0 640 320">
		<text font-size="15" font-weight="600"/>
		<text font-size="20" font-weight="700"/>
		<rect rx="8" stroke-width="1.5"/>
		<rect rx="6" stroke-width="3" opacity="0.4"/>
		<path fill-opacity="1" stroke-opacity="0.5"/>
	</svg>`;
	assert.deepEqual(offGrammar(svg), [
		'font-size="20"',
		'font-weight="700"',
		'rx="6"',
		'stroke-width="3"',
		'opacity="0.4"',
		'fill-opacity="1"',
		'stroke-opacity="0.5"',
	]);
});

await test("the word count reads every text and tspan", () => {
	const svg = `<svg viewBox="0 0 640 320">
		<text font-size="16">A sprawling change</text>
		<text font-size="15">Read <tspan class="pv-mono">try?</tspan> end to end</text>
		<title>Not a label</title>
	</svg>`;
	assert.deepEqual(wordsOf(svg), ["A", "sprawling", "change", "Read", "try?", "end", "to", "end"]);
});

await test("the page reader finds each picture with its description", () => {
	assert.deepEqual(imagesOf("## How\n\n[A source](https://example.com) ![A figure.](a.svg)"), [
		{ url: "a.svg", alt: "A figure." },
	]);
});
