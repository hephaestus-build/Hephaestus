import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { REVISIT } from "./fixtures";
import { TeamRevisit } from "./TeamRevisit";

const meta = preview.meta({
	component: TeamRevisit,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		revisit: REVISIT,
		anchorLink: () => <a href="#version-2" />,
		decisionLink: <a href="#decision" />,
	},
});

/** A change the decision named shows in the new version; what stays uncertain is said, not resolved. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Change shown")).toBeVisible();
		await expect(canvas.getByText(/still unverified/u)).toBeVisible();
		await expect(canvas.queryByText(/resolved/iu)).toBeNull();
		await expect(canvas.getByRole("link", { name: "Open the decision" })).toBeVisible();
	},
});

export const StillUncertain = meta.story({
	args: { revisit: { ...REVISIT, conclusion: "STILL_UNCERTAIN" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Still uncertain")).toBeVisible();
	},
});

export const TradeOff = meta.story({
	args: { revisit: { ...REVISIT, conclusion: "TRADE_OFF" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Trade-off")).toBeVisible();
	},
});

export const FullyEvidenced = meta.story({
	args: { revisit: { ...REVISIT, conclusion: "FULLY_EVIDENCED" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Fully evidenced")).toBeVisible();
	},
});
