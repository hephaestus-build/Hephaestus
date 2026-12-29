import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { MODEL_PURPOSES } from "@/components/practice-vocabulary/model-purpose-defs";
import { ModelKindMark } from "./ModelKindMark";

const meta = preview.meta({
	component: ModelKindMark,
	parameters: { layout: "centered" },
	args: { purpose: "PRACTICE_REVIEW", size: "sm", label: "visible" },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Practice reviews")).toBeVisible();
		await expect(
			canvas.getByText("Practice reviews").getBoundingClientRect().width,
		).toBeGreaterThan(1);
	},
});

export const EveryKind = meta.story({
	render: (args) => (
		<div className="grid gap-6 sm:grid-cols-2">
			{(["sm", "md"] as const).map((size) => (
				<ul key={size} aria-label={`Size ${size}`} className="grid gap-3 text-sm">
					{MODEL_PURPOSES.map((purpose) => (
						<li key={purpose}>
							<ModelKindMark {...args} purpose={purpose} size={size} />
						</li>
					))}
				</ul>
			))}
		</div>
	),
	play: async ({ canvas }) => {
		for (const size of ["sm", "md"]) {
			const list = canvas.getByRole("list", { name: `Size ${size}` });
			await expect(list).toHaveTextContent("Practice reviewsAsk Hephaestus");
		}
	},
});

export const NameForScreenReaders = meta.story({
	args: { purpose: "CONVERSATION", label: "sr-only" },
	play: async ({ canvas }) => {
		const name = canvas.getByText("Ask Hephaestus");
		await expect(name.getBoundingClientRect().width).toBeLessThanOrEqual(1);
		await expect(canvas.getByText("Ask Hephaestus").closest("[aria-hidden]")).toBeNull();
	},
});

export const Dark = meta.story({
	...EveryKind.input,
	globals: { theme: "dark" },
});
