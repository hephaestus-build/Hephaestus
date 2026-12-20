import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { DATA_HANDLING_TIERS } from "@/components/practice-vocabulary/data-handling-defs";
import { DataHandlingMark } from "./DataHandlingMark";

const meta = preview.meta({
	component: DataHandlingMark,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { tier: "CLOUD", label: "sr-only" },
});

export const BesideAModel = meta.story({
	render: (args) => (
		<span className="flex items-center gap-2 text-sm">
			gpt-5-nano
			<DataHandlingMark {...args} />
		</span>
	),
	play: async ({ canvas }) => {
		const name = canvas.getByText("Cloud");
		await expect(name).toHaveClass("sr-only");
	},
});

export const EveryTier = meta.story({
	args: { label: "visible" },
	render: (args) => (
		<ul className="grid gap-2 text-sm">
			{DATA_HANDLING_TIERS.map((tier) => (
				<li key={tier}>
					<DataHandlingMark {...args} tier={tier} />
				</li>
			))}
		</ul>
	),
	play: async ({ canvas }) => {
		for (const label of ["In-house", "Cloud", "Not declared"]) {
			await expect(canvas.getByText(label)).toBeVisible();
		}
	},
});
