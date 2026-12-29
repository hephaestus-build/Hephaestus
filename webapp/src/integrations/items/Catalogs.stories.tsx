import type { StoryContext } from "@storybook/react-vite";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { groups as figma } from "@/integrations/figma/foundations/catalogue";
import { groups as github } from "@/integrations/github/foundations/catalog";
import { groups as gitlab } from "@/integrations/gitlab/foundations/Lifecycle/groups";
import { groups as outline } from "@/integrations/outline/foundations/groups";
import { groups as slack } from "@/integrations/slack/foundations/Lifecycle/catalog";
import { narrowColumns } from "@/stories/integrations/columns";
import { ProviderCatalog } from "@/stories/integrations/ProviderCatalog";
import { nextFrame } from "@/test/async";

const meta = preview.meta({
	parameters: { layout: "fullscreen", chromatic: { disableSnapshot: true } },
	tags: ["!autodocs"],
});

function checkHeight(frame: HTMLElement, width: number, compare: boolean, problems: Set<string>) {
	for (const tile of frame.querySelectorAll<HTMLElement>("[data-wide]")) {
		if (tile.offsetHeight > (compare ? 6000 : 3000)) {
			problems.add(
				`${width} · ${tile.querySelector("h3")?.textContent ?? "Example"} is ${tile.offsetHeight} px tall`,
			);
		}
	}
}
/** Check native widths and the two-theme comparison, including samples below the fold. */
async function checkPages({ canvasElement, canvas }: StoryContext) {
	const frame = canvasElement.querySelector("[data-source]")?.parentElement;
	if (!(frame instanceof HTMLElement)) {
		throw new Error("Missing catalog");
	}
	const toggle = canvas.getByRole("button", { name: "Compare themes" });
	const problems = new Set<string>();
	const headings = frame.querySelectorAll("[data-catalog-group] > header > h2");
	const expected = ["Components", "Items", "Citations", "Examples"];
	if (
		["GITLAB", "SLACK", "FIGMA"].includes(
			canvasElement.querySelector<HTMLElement>("[data-source]")?.dataset.source ?? "",
		)
	) {
		expected.unshift("Foundations");
	}
	await expect([...headings].map((h) => h.textContent)).toStrictEqual(expected);
	try {
		for (const compare of [false, true]) {
			if (compare) {
				toggle.click();
				await nextFrame();
			}
			for (const width of [1280, 1440, 390]) {
				frame.style.width = `${width}px`;
				await document.fonts.ready;
				for (const failure of narrowColumns(frame)) {
					problems.add(`${width} · ${failure}`);
				}
				if (frame.scrollWidth > frame.clientWidth + 1) {
					problems.add(`${width} · horizontal overflow`);
				}
				checkHeight(frame, width, compare, problems);
			}
		}
	} finally {
		frame.style.removeProperty("width");
		if (toggle.getAttribute("aria-pressed") === "true") {
			toggle.click();
		}
	}
	await expect([...problems]).toStrictEqual([]);
}
export const GitHub = meta.story({
	render: () => (
		<div>
			<ProviderCatalog tool="GITHUB" groups={github} />
		</div>
	),
	play: checkPages,
});
export const GitLab = meta.story({
	render: () => (
		<div>
			<ProviderCatalog tool="GITLAB" groups={gitlab} />
		</div>
	),
	play: checkPages,
});
export const Slack = meta.story({
	render: () => (
		<div>
			<ProviderCatalog tool="SLACK" groups={slack} />
		</div>
	),
	play: checkPages,
});
export const Outline = meta.story({
	render: () => (
		<div>
			<ProviderCatalog tool="OUTLINE" groups={outline} />
		</div>
	),
	play: checkPages,
});
export const Figma = meta.story({
	render: () => (
		<div>
			<ProviderCatalog tool="FIGMA" groups={figma} />
		</div>
	),
	play: checkPages,
});
