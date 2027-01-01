import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

import { expect } from "storybook/test";

import { referenceExample } from "@/integrations/gitlab/foundations/reference-fixtures";
import { ItemReference } from "@/integrations/items/ItemReference";

const cited = referenceExample("evidence").to;
const removed = typeof cited === "object" ? { ...cited, availability: "REMOVED" } : cited;

/** Check a review comment against the lines it refers to in the diff. */
const meta = preview.meta({
	component: ItemReference,
	args: referenceExample("evidence"),
	parameters: { layout: "padded" },
	render: (args) => <ItemReference {...args} />,
});
export const Default = meta.story();
export const Light = meta.story({ globals: { theme: "light" } });
export const Dark = meta.story({ globals: { theme: "dark" } });
export const Phone = meta.story({ globals: { viewport: { value: "reflow" } } });

/** The merge request is gone from GitLab. One sentence stands in place of the lines. */
export const Removed = meta.story({
	args: { to: removed },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Excerpt unavailable")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});
/** The reader may not open the cited work. One sentence stands in its place, and it names no work. */
export const NotOpenToTheReader = meta.story({
	args: { to: { availability: "UNAVAILABLE" }, facts: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Work unavailable")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

export const LineComment = meta.story({
	render: () => <GuideSample id="GL-183" />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("@remy")).toBeVisible();
		await expect(canvas.getByText("Remy Ives")).toBeVisible();
		await expect(canvas.getByText("+41")).toBeVisible();
		const comment = canvas.getByText(/A space before/u);
		await expect(comment).toBeVisible();
		await expect(canvas.getByRole("img", { name: "New line 41" })).toBeVisible();
		await expect(canvas.getByText(/tokenize\(query\)/u)).toAppearBefore(comment);
		await expect(comment).toAppearBefore(canvas.getByText("}"));
	},
});
export const LineCommentPhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-183" register="compact" />,
});
