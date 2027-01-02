import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { DATA_HANDLING_TIERS } from "./data-handling-defs";
import { DataHandlingBadge } from "./DataHandlingBadge";

const meta = preview.meta({
	component: DataHandlingBadge,
	parameters: { layout: "centered" },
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
