import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import path from "node:path";
import { test } from "node:test";

import { contrast, measure, staleEmailColors } from "./check-theme-tokens.ts";

const TINTS = `
	--badge-destructive: color-mix(in oklab, var(--destructive) 20%, transparent);
	--badge-success: color-mix(in oklab, var(--success) 20%, transparent);
	--badge-warning: color-mix(in oklab, var(--warning) 20%, transparent);
	--focus-halo: color-mix(in oklab, var(--ring) 90%, transparent);
	--highlight-wash: color-mix(in oklab, var(--highlight) 5%, transparent);
	--success-wash: color-mix(in oklab, var(--success) 10%, transparent);
	--success-pressed: color-mix(in oklab, var(--success) 10%, transparent);
	--success-pressed-hover: color-mix(in oklab, var(--success) 15%, transparent);
	--destructive-pressed: color-mix(in oklab, var(--destructive) 10%, transparent);
	--destructive-pressed-hover: color-mix(in oklab, var(--destructive) 15%, transparent);
`;
const css = (light: string, dark = "", darkTints = TINTS) =>
	`:root,\n.light {\n${light}${TINTS}\n}\n\n.dark {\n${dark}${darkTints}\n}\n`;
const GROUNDS = `
	--background: oklch(1 0 0);
	--card: oklch(1 0 0);
	--popover: oklch(1 0 0);
	--accent: oklch(1 0 0);
	--muted: oklch(1 0 0);
	--secondary: oklch(1 0 0);
	--sidebar: oklch(1 0 0);
	--sidebar-accent: oklch(1 0 0);
	--primary: oklch(0.3 0 0);
	--foreground: oklch(0.2 0 0);
	--muted-foreground: oklch(0.4 0 0);
	--destructive: oklch(0.3 0 0);
	--success: oklch(0.3 0 0);
	--warning: oklch(0.3 0 0);
	--highlight: oklch(0.3 0 0);
	--ring: oklch(0.5 0 0);
	--input: oklch(0.9 0 0);
	--control-edge: oklch(0.5 0 0);
	--chart-1: oklch(0.6 0 0);
	--chart-2: oklch(0.6 0 0);
	--chart-3: oklch(0.6 0 0);
	--chart-4: oklch(0.6 0 0);
	--chart-5: oklch(0.6 0 0);
`;

void test("contrast matches WCAG for black and white", () => {
	assert.equal(contrast("oklch(1 0 0)", "oklch(0 0 0)")?.toFixed(1), "21.0");
	assert.equal(contrast("oklch(0.5 0 0)", "oklch(0.5 0 0)"), 1);
	assert.equal(contrast("oklch(0 0 0 / 25%)", "oklch(1 0 0)"), undefined);
});

void test("a token pair below 4.5:1 fails in both themes", () => {
	const tokens = css(
		`${GROUNDS}\n\t--primary: oklch(0.6 0 0);\n\t--primary-foreground: oklch(0.7 0 0);`,
	);
	const { failing } = measure(tokens);
	assert.deepEqual(
		failing.map((pair) => `${pair.theme} ${pair.foreground} on ${pair.ground}`),
		["light primary-foreground on primary", "dark primary-foreground on primary"],
	);
});

void test("dark values override light ones, through var() references", () => {
	const tokens = css(
		`${GROUNDS}\n\t--brand: oklch(0.3 0 0);\n\t--highlight: var(--brand);`,
		"\t--background: oklch(0.3 0 0);\n\t--card: oklch(0.3 0 0);\n\t--popover: oklch(0.3 0 0);",
	);
	const { failing } = measure(tokens);
	const darkHighlight = failing.filter(
		(pair) => pair.theme === "dark" && pair.foreground === "highlight",
	);
	assert.deepEqual(
		darkHighlight.map(({ ground }) => ground),
		[
			"background",
			"card",
			"popover",
			"highlight-wash over background",
			"highlight-wash over card",
			"highlight-wash over popover",
			"the started-here tint over background",
			"the started-here tint over card",
			"the started-here tint over popover",
		],
	);
	assert.ok(failing.every((pair) => !(pair.theme === "light" && pair.foreground === "highlight")));
});

void test("an edge needs 3:1, not 4.5:1", () => {
	const tokens = css(GROUNDS, "\t--control-edge: oklch(0.9 0 0);");
	const { failing } = measure(tokens);
	assert.deepEqual(
		failing.map(({ theme, foreground, ground, minimum }) => [theme, foreground, ground, minimum]),
		[
			["dark", "control-edge", "background", 3],
			["dark", "control-edge", "card", 3],
			["dark", "control-edge", "popover", 3],
		],
	);
});

void test("the focus halo needs 3:1 against each ground", () => {
	const { failing } = measure(
		css(GROUNDS, "", TINTS.replace("var(--ring) 90%", "var(--ring) 35%")),
	);
	assert.deepEqual(
		failing.map(({ theme, foreground, ground, minimum }) => [theme, foreground, ground, minimum]),
		["background", "card", "popover"].map((ground) => ["dark", "focus-halo", ground, 3]),
	);
});

void test("words need 4.5:1 on each gray fill and on the started-here tint", () => {
	const fills = measure(
		css(GROUNDS, "\t--secondary: oklch(0.4 0 0);\n\t--sidebar-accent: oklch(0.4 0 0);"),
	);
	assert.deepEqual(
		fills.failing.map(({ theme, foreground, ground }) => [theme, foreground, ground]),
		["secondary", "sidebar-accent"].flatMap((ground) =>
			["foreground", "muted-foreground", "highlight"].map((tone) => ["dark", tone, ground]),
		),
	);
	// 4.56:1 on white, so only the tint takes it below the minimum.
	const tinted = measure(css(GROUNDS, "\t--highlight: oklch(0.565 0 0);"));
	assert.deepEqual(
		tinted.failing
			.filter(({ ground }) => !ground.startsWith("highlight-wash"))
			.map(({ foreground, ground }) => [foreground, ground]),
		["background", "card", "popover"].map((ground) => [
			"highlight",
			`the started-here tint over ${ground}`,
		]),
	);
});

void test("filled buttons keep readable text at rest and on hover", () => {
	const { failing } = measure(
		css(`${GROUNDS}
 --primary: oklch(0.2 0 0);
 --primary-foreground: oklch(1 0 0);
 --primary-hover: oklch(0.92 0 0);
 --destructive-foreground: oklch(1 0 0);
 --destructive-fill: var(--primary-hover);
 --destructive-hover: oklch(0.7 0 0);`),
	);
	assert.deepEqual(
		failing.map((pair) => pair.ground),
		[
			"primary-hover",
			"destructive-fill",
			"destructive-hover",
			"primary-hover",
			"destructive-fill",
			"destructive-hover",
		],
	);
});

void test("chart marks need 3:1 against each surface", () => {
	const { failing } = measure(css(GROUNDS, "\t--chart-4: var(--card);"));
	assert.deepEqual(
		failing.map(({ theme, foreground, ground, minimum }) => [theme, foreground, ground, minimum]),
		["background", "card", "popover"].map((ground) => ["dark", "chart-4", ground, 3]),
	);
});

void test("a status needs 4.5:1 on its own badge", () => {
	const { failing } = measure(css(GROUNDS, "\t--warning: oklch(0.55 0 0);"));
	assert.deepEqual(
		failing.map(({ theme, foreground, ground }) => [theme, foreground, ground]),
		["background", "card", "popover", "accent", "muted"].map((ground) => [
			"dark",
			"warning",
			`its badge over ${ground}`,
		]),
	);
});

void test("a wash is measured over its ground and needs a value in both themes", () => {
	const tint = TINTS.replace("5%", "100%");
	const { failing } = measure(css(GROUNDS, "", tint));
	assert.ok(
		failing.some(
			(pair) =>
				pair.theme === "dark" &&
				pair.foreground === "highlight" &&
				pair.ground === "highlight-wash over card" &&
				pair.ratio < 1.01,
		),
	);
	const { unmeasured } = measure(css(GROUNDS, "", ""));
	assert.ok(unmeasured.includes("dark foreground on success-wash over card"));
});

void test("pressed tints check their text on every ground in both themes", () => {
	const darkTints = TINTS.replace("var(--destructive) 15%", "var(--destructive) 100%");
	const { pairs, failing } = measure(css(GROUNDS, "", darkTints));
	const grounds = ["background", "card", "popover"];
	for (const foreground of ["success", "destructive"]) {
		for (const tint of [`${foreground}-pressed`, `${foreground}-pressed-hover`]) {
			const checked = pairs.filter((pair) => pair.ground.startsWith(`${tint} over `));
			assert.deepEqual(
				checked.map((pair) => [pair.theme, pair.foreground, pair.ground, pair.minimum]),
				["light", "dark"].flatMap((theme) =>
					grounds.map((ground) => [theme, foreground, `${tint} over ${ground}`, 4.5]),
				),
			);
		}
	}
	assert.deepEqual(
		failing.map(({ theme, ground }) => [theme, ground]),
		grounds.map((ground) => ["dark", `destructive-pressed-hover over ${ground}`]),
	);
});

void test("a value it cannot read fails, and a value with alpha is skipped", () => {
	const hex = measure(css(GROUNDS, "\t--muted-foreground: #333;"));
	assert.ok(hex.unmeasured.includes("dark muted-foreground on background"));
	const alpha = measure(
		css(`${GROUNDS}\n\t--scrim: oklch(0 0 0 / 25%);\n\t--scrim-foreground: oklch(1 0 0);`),
	);
	assert.deepEqual(alpha.unmeasured, []);
	assert.ok(alpha.pairs.every((pair) => pair.ground !== "scrim"));
});

void test("the repository's tokens meet the contrast requirements", async () => {
	const tokens = await readFile(
		path.resolve(import.meta.dirname, "..", "webapp/src/styles/theme-tokens.css"),
		"utf8",
	);
	const { pairs, failing, unmeasured } = measure(tokens);
	assert.ok(pairs.length > 0);
	assert.deepEqual({ failing, unmeasured }, { failing: [], unmeasured: [] });
});

const emailWith = (style: string) => `<p style="${style}">&#160;<a href="#add">x</a></p>`;

void test("an email color that is not a light token value is stale", () => {
	const tokens = css(GROUNDS);
	assert.deepEqual(staleEmailColors(tokens, emailWith("color: #161616; margin: 0;")), []);
	assert.deepEqual(staleEmailColors(tokens, emailWith("color:#120E0C")), ["#120e0c"]);
	assert.deepEqual(staleEmailColors(tokens, emailWith("border: #000 solid 1px")), ["#000"]);
});
