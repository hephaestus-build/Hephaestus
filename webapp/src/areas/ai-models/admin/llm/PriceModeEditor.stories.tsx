import { fn } from "storybook/test";
import preview from "#.storybook/preview";

import { PriceModeEditor } from "./PriceModeEditor";

const meta = preview.meta({
	component: PriceModeEditor,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		audience: "instance",
		idPrefix: "story-price",
		value: { pricingMode: "PRICED", per1mInputUsd: 3, per1mOutputUsd: 15 },
		onChange: fn(),
	},
	decorators: [
		(Story) => (
			<div className="max-w-md">
				<Story />
			</div>
		),
	],
});

export const InstancePriced = meta.story();

export const InstanceNoCharge = meta.story({
	args: { value: { pricingMode: "NO_CHARGE", note: "self-hosted, no cost" } },
});

export const InstanceUnpriced = meta.story({
	args: { value: { pricingMode: "UNPRICED" } },
});

export const WorkspaceNoCharge = meta.story({
	args: {
		audience: "workspace",
		value: { pricingMode: "NO_CHARGE", note: "self-hosted, no cost" },
	},
});

export const WorkspaceUnpriced = meta.story({
	args: { audience: "workspace", value: { pricingMode: "UNPRICED" } },
});

export const ValidationErrors = meta.story({
	args: {
		value: { pricingMode: "PRICED" },
		errors: {
			per1mInputUsd: "Required when the model has a price.",
			per1mOutputUsd: "Required when the model has a price.",
		},
	},
});
