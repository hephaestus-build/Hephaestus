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

/** Without a `label`, the mark is decoration and stays out of the accessibility tree. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("img")).not.toBeInTheDocument();
	},
});

/** The sizes from 14 to 64 pixels, on the light and the dark theme. */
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

/** With a `label`, the mark is an image with that name. Use it where the mark stands alone. */
export const Labelled = meta.story({
	args: { label: "Ask Hephaestus" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "Ask Hephaestus" })).toBeVisible();
	},
});

/**
 * `rest`, `working` and `quiet`. On `working`, the mark moves twice and then rests. `quiet` dims it.
 * With reduced motion it does not move.
 */
export const States = meta.story({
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
