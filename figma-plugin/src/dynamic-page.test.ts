// The manifest sets `"documentAccess": "dynamic-page"`, under which Figma throws on its synchronous APIs.
// The typings mark the synchronous methods as deprecated, so oxlint's `typescript/no-deprecated` already refuses them.
// The typings do not deprecate these properties: they are read-only (setters) or write-only (getters) only under
// dynamic-page, so no lint rule sees them. The names are those of Figma's own ESLint plugin.
import assert from "node:assert/strict";
import { readdir, readFile } from "node:fs/promises";
import path from "node:path";
import { test } from "node:test";

const READ_ONLY = [
	"currentPage",
	"backgroundStyleId",
	"effectStyleId",
	"fillStyleId",
	"gridStyleId",
	"strokeStyleId",
	"textStyleId",
	"reactions",
	"vectorNetwork",
];
const WRITE_ONLY = ["mainComponent"];
const assignment = String.raw`\s*=(?![=>])`;
const writes = new RegExp(String.raw`\.(?<property>${READ_ONLY.join("|")})${assignment}`, "gu");
const reads = new RegExp(
	String.raw`\.(?<property>${WRITE_ONLY.join("|")})\b(?!${assignment})`,
	"gu",
);

/** Each line of `source` that writes a read-only or reads a write-only property, as `line name`. */
function dynamicPageUses(source: string): string[] {
	return source
		.split("\n")
		.flatMap((text, index) =>
			[...text.matchAll(writes), ...text.matchAll(reads)].map(
				(match) => `${index + 1} ${match.groups?.property ?? ""}`,
			),
		);
}

await test("the plugin writes no property that dynamic-page makes read-only and reads none it makes write-only", async () => {
	const src = import.meta.dirname;
	const entries = await readdir(src);
	const files = entries.filter((file) => file.endsWith(".ts") && !file.endsWith(".test.ts"));
	assert.ok(files.includes("code.ts"));
	const found: string[] = [];
	for (const file of files) {
		const source = await readFile(path.join(src, file), "utf8");
		found.push(...dynamicPageUses(source).map((use) => `${file}:${use}`));
	}
	assert.deepEqual(found, []);
});

await test("the check finds a write to a read-only property and a read of a write-only one", () => {
	const probe = [
		"figma.currentPage = page;",
		'text.textStyleId = "S:1";',
		"const main = instance.mainComponent;",
		"figma.currentPage.selection = nodes;",
		"if (figma.currentPage === page) instance.mainComponent = component;",
	].join("\n");
	assert.deepEqual(dynamicPageUses(probe), ["1 currentPage", "2 textStyleId", "3 mainComponent"]);
});
