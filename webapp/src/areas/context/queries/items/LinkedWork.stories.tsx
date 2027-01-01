import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { issue, merge, pull } from "@/stories/integrations/examples";
import { expectNoPageOverflow } from "@/stories/reflow";
import { LinkedWork } from "./LinkedWork";

const meta = preview.meta({
	component: LinkedWork,
	args: {
		links: [
			{ label: "Closed by", reference: pull, link: <a href="#1801" /> },
			{ label: "Closed by", reference: merge, link: <a href="#1802" /> },
		],
	},
});

/** A matching number does not make the destinations interchangeable. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("link")[0]?.closest("[data-agent-hidden]")).not.toBeNull();
		await expect(canvas.getByRole("link", { name: /Closed by.*#18/u })).toHaveAttribute(
			"href",
			"#1801",
		);
		await expect(canvas.getByRole("link", { name: /Closed by.*!18/u })).toHaveAttribute(
			"href",
			"#1802",
		);
	},
});

export const Closes = meta.story({
	args: { links: [{ label: "Closes", reference: issue, link: <a href="#4101" /> }] },
});

export const Empty = meta.story({
	args: { links: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading")).toBeNull();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		for (const link of canvas.getAllByRole("link")) {
			await expect(link.getBoundingClientRect().height).toBeLessThan(110);
		}
		await expectNoPageOverflow();
	},
});
