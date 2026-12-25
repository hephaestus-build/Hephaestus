import { expect, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { HephaestusFlame } from "./HephaestusFlame";

const meta = preview.meta({
	component: HephaestusFlame,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { className: "w-80" },
	// The tip burns above the square of the figure.
	decorators: [(Story) => <div className="px-16 pt-40 pb-4">{Story()}</div>],
});

/** The still picture first, and the living flame in its place when the page is idle. */
export const Default = meta.story({
	play: async ({ canvasElement, canvas }) => {
		const picture = canvasElement.querySelector("img");
		await waitFor(async () => expect(picture?.naturalWidth).toBeGreaterThan(0));
		await expect(canvas.queryByRole("img")).not.toBeInTheDocument();
	},
});

/** The page holds the movement. The flame stays in the moment that it has reached. */
export const Paused = meta.story({ args: { paused: true } });

/** The same picture stands on both grounds. */
export const OnDark = meta.story({
	render: (args) => (
		<div className="dark">
			<div className="rounded-2xl bg-background px-16 pt-40 pb-8">
				<HephaestusFlame {...args} />
			</div>
		</div>
	),
});
