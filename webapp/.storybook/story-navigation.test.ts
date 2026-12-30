import { readdirSync, readFileSync } from "node:fs";
import path from "node:path";
import { toId, storyNameFromExport } from "storybook/internal/csf";
import { parseSync } from "vite-plus";
import { expect, it } from "vitest";

import { recipes, workflows } from "@/stories/recipes";
import { reviewIds } from "@/stories/review-ids";
import { productAreas } from "@/stories/story-groups";

import { componentIndex, sharedStories } from "./shared-stories";

const areas = path.resolve(import.meta.dirname, "../src/areas");
const products = readdirSync(areas, { recursive: true, encoding: "utf8" })
	.filter((file) => /\.stories\.tsx?$/u.test(file))
	.map((file) => file.replaceAll("\\", "/"));

it("gives each product area one place in the guide", () => {
	const names = productAreas.map((area) => area.id);
	expect(new Set(names)).toStrictEqual(new Set(products.map((file) => file.split("/")[0])));
	expect(new Set(names).size).toBe(names.length);
});

function destinations() {
	const docs = new Set([...sharedStories().titles.values()].map((title) => toId(title, "docs")));
	const stories = new Set<string>();
	for (const file of products) {
		const title = `product/${file.replace(/\.stories\.tsx?$/u, "")}`;
		docs.add(toId(title, "docs"));
		const source = readFileSync(path.join(areas, file), "utf8");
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
		({ id, example }) => `product-${id}-${example.toLowerCase()}--docs`,
	);
	for (const { links } of recipes) {
		for (const { href } of links) {
			examples.push(href.replace("./?path=/docs/", ""));
		}
	}
	expect(examples.filter((id) => !docs.has(id))).toStrictEqual([]);
	const steps = workflows.flatMap(({ tasks }) =>
		tasks.flatMap(([, links]) => links.map(([, id]) => `product-${id}`)),
	);
	expect(steps.filter((id) => !stories.has(id))).toStrictEqual([]);
});

it("connects a page to a shared pattern and the pattern to its primitive", () => {
	const { graph } = componentIndex(sharedStories().titles);
	const settings = "patterns/Page structure/SettingsSections";
	expect(graph["product/workspaces/admin/settings/WorkspaceSettingsPage"]).toContain(settings);
	expect(graph[settings]).toContain("ui/Navigation/section-index");
	expect(graph["product/workspaces/admin/settings/WorkspaceSettingsPage"]).not.toContain(
		"ui/Navigation/section-index",
	);
});

it("files the item pages under Work and keeps the tool components in Integrations", () => {
	const { titles } = sharedStories();
	expect(titles.get("integrations/github/components/WorkPage")).toBe(
		"product/work/GitHub/WorkPage",
	);
	expect(titles.get("integrations/github/components/WorkContent")).toBe(
		"integrations/GitHub/Components/WorkContent",
	);
	expect(titles.get("integrations/slack/items/thread/ThreadPage")).toBe(
		"product/work/Slack/ThreadPage",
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
