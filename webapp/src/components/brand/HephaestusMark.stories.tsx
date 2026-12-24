import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { HephaestusMark } from "./HephaestusMark";

const meta = preview.meta({
	component: HephaestusMark,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { size: 32 },
	argTypes: { size: { control: { type: "range", min: 12, max: 96, step: 2 } } },
});

/** Beside its name, the mark is decoration. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("img")).not.toBeInTheDocument();
	},
});

/** From the smallest size to the largest, on both grounds. */
export const Sizes = meta.story({
	render: () => (
		<div className="grid overflow-hidden rounded-2xl border">
			{/* The palette comes from a wrapper, not the theme global, so one page shows both. */}
			{["", "dark"].map((theme) => (
				<div key={theme} className={theme}>
					<div className="flex items-end gap-6 bg-background p-8">
						{[14, 16, 20, 24, 32, 40, 48, 64].map((size) => (
							<HephaestusMark key={size} size={size} />
						))}
					</div>
				</div>
			))}
		</div>
	),
});

/** The mark stands alone, so it has a name. */
export const Informative = meta.story({
	args: { label: "Ask Hephaestus" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "Ask Hephaestus" })).toBeVisible();
	},
});

/** It moves twice when the work starts and then rests. With reduced motion it is still. */
export const WorkStates = meta.story({
	args: { size: 48 },
	render: ({ size }) => (
		<div className="flex gap-4">
			<HephaestusMark size={size} state="rest" label="Rest" />
			<HephaestusMark size={size} state="working" label="Working" />
			<HephaestusMark size={size} state="quiet" label="Quiet" />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "Rest" })).toHaveStyle({ opacity: "1" });
		await expect(canvas.getByRole("img", { name: "Working" })).toHaveStyle({ opacity: "1" });
		await expect(canvas.getByRole("img", { name: "Quiet" })).toHaveStyle({ opacity: "0.55" });
	},
});
