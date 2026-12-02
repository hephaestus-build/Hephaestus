import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { DATA_HANDLING_TIERS } from "./data-handling-defs";
import { DataHandlingBadge } from "./DataHandlingBadge";

/**
 * The badge every model table, picker and binding row shows for a model's declared data handling.
 * The two declared tiers share one neutral tone on purpose: neither is a warning, and the icon is
 * what tells them apart. Only *Not declared* escalates, because it is an admin to-do.
 */
const meta = preview.meta({
	component: DataHandlingBadge,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { tier: "CLOUD" },
});

export const Default = meta.story();

export const EveryTier = meta.story({
	render: (args) => (
		<div className="flex flex-wrap gap-2">
			{DATA_HANDLING_TIERS.map((tier) => (
				<DataHandlingBadge key={tier} {...args} tier={tier} />
			))}
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("In-house")).toBeVisible();
		await expect(canvas.getByText("Cloud")).toBeVisible();
		await expect(canvas.getByText("Not declared")).toBeVisible();
	},
});

export const Dark = meta.story({
	...EveryTier.input,
	globals: { theme: "dark" },
});
