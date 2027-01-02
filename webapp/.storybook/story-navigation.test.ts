import { readdirSync, readFileSync } from "node:fs";
import path from "node:path";
import { toId, storyNameFromExport } from "storybook/internal/csf";
import { parseSync } from "vite-plus";
import { expect, it } from "vitest";

import { recipes, workflows } from "@/stories/recipes";
import { reviewIds } from "@/stories/review-ids";
import { reviewPages } from "@/stories/review-pages";
import { productAreas } from "@/stories/story-groups";

import { componentIndex, indexedImports, reviewIndex, sharedStories } from "./shared-stories";

const products = productStories();

function productStories() {
	const tree = "modules";
	const directory = path.resolve(import.meta.dirname, "../src", tree);
	return readdirSync(directory, { recursive: true, encoding: "utf8" })
		.filter((file) => /\.stories\.tsx?$/u.test(file))
		.map((file) => ({ directory, file: file.replaceAll("\\", "/") }));
}

it("gives each product area one place in the guide", () => {
	const names = productAreas.map((area) => area.id);
	expect(new Set(names)).toStrictEqual(new Set(products.map(({ file }) => file.split("/")[0])));
	expect(new Set(names).size).toBe(names.length);
});

function destinations() {
	const docs = new Set([...sharedStories().titles.values()].map((title) => toId(title, "docs")));
	const stories = new Set<string>();
	for (const { directory, file } of products) {
		const title = `modules/${file.replace(/\.stories\.tsx?$/u, "")}`;
		docs.add(toId(title, "docs"));
		const source = readFileSync(path.join(directory, file), "utf8");
		for (const statement of parseSync(file, source).module.staticExports) {
			for (const { exportName } of statement.entries) {
				if (exportName.name !== null) {
					stories.add(toId(title, storyNameFromExport(exportName.name)));
				}
			}
		}
	}
	return { stories, docs };
}

it("links each workflow step to an exported story and each example to its docs", () => {
	const { stories, docs } = destinations();
	const examples = productAreas.map(
		({ id, example }) => `modules-${id}-${example.toLowerCase()}--docs`,
	);
	for (const { links } of recipes) {
		for (const { href } of links) {
			examples.push(href.replace("./?path=/docs/", ""));
		}
	}
	expect(examples.filter((id) => !docs.has(id))).toStrictEqual([]);
	const steps = workflows.flatMap(({ tasks }) =>
		tasks.flatMap(([, links]) => links.map(([, id]) => `modules-${id}`)),
	);
	expect(steps.filter((id) => !stories.has(id))).toStrictEqual([]);
});

it("connects a page to a shared pattern and the pattern to its primitive", () => {
	const { graph } = componentIndex(sharedStories().titles);
	const settings = "patterns/Page structure/SettingsSections";
	expect(graph["modules/organizations/workspaces/WorkspaceSettingsPage"]).toContain(settings);
	expect(graph[settings]).toContain("ui/Navigation/section-index");
	expect(graph["modules/organizations/workspaces/WorkspaceSettingsPage"]).not.toContain(
		"ui/Navigation/section-index",
	);
});

it("writes each title of the import graph once and loses no import", () => {
	const { graph } = componentIndex(sharedStories().titles);
	const { titles, imports } = indexedImports(graph);
	expect(new Set(titles).size).toBe(titles.length);
	const read = Object.fromEntries(
		titles.map((title, index) => [title, imports[index]?.map((position) => titles[position])]),
	);
	expect(read).toStrictEqual(graph);
	// The preview holds this text, so its size is the cost of the graph in the chunk of the usage panel.
	expect(JSON.stringify({ titles, imports }).length).toBeLessThan(JSON.stringify(graph).length / 2);
});

it("keeps tool pages with the integration and links to them from Work", () => {
	const { titles } = sharedStories();
	expect(titles.get("integrations/github/components/WorkPage")).toBe(
		"integrations/GitHub/Components/WorkPage",
	);
	expect(titles.get("integrations/github/components/Reference")).toBe(
		"integrations/GitHub/Components/Reference",
	);
	expect(titles.get("integrations/slack/items/thread/ThreadPage")).toBe(
		"integrations/Slack/Items/Thread/ThreadPage",
	);
});

it("keeps review IDs unique", () => {
	const ids = Object.values(reviewIds);
	expect(new Set(ids).size).toBe(ids.length);
});

const reviewed = [...sharedStories().titles.values()].filter((title) =>
	/^(?:ui|patterns)\//u.test(title),
);
it.each(reviewed)("gives %s a review ID", (title) => {
	const component = path.posix.basename(title);
	expect(reviewIds[component]).toMatch(/^(?:PT|UI)-\d+$/u);
});

it("gives each page one place in the Review guide", () => {
	const placed: string[] = reviewPages.flatMap(({ pages }) => pages.map(([file]) => file));
	expect(new Set(placed).size).toBe(placed.length);
	const tagged = reviewIndex(sharedStories().titles).pages.map(({ file }) => file);
	expect(tagged.filter((file) => !placed.includes(file))).toStrictEqual([]);
	expect(placed.filter((file) => !tagged.includes(file))).toStrictEqual([]);
});

it("writes each list of tags as an array, so the Review guide can read the page tag", () => {
	const src = path.resolve(import.meta.dirname, "../src");
	const stories = readdirSync(src, { recursive: true, encoding: "utf8" }).filter((file) =>
		/\.stories\.tsx?$/u.test(file),
	);
	const computed = stories.filter((file) =>
		/\btags(?:\s*:\s*[^[\s]|\s*[,}])/u.test(readFileSync(path.join(src, file), "utf8")),
	);
	expect(computed).toStrictEqual([]);
});
