import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { HephaestusSays } from "./HephaestusSays";

const meta = preview.meta({
	component: HephaestusSays,
	parameters: { layout: "padded" },
	args: {
		intro:
			"I am Hephaestus. I review your work as it happens and give you feedback on the engineering practices of this workspace. Ask me about any of it.",
		narration: "Two things first.",
	},
});

/** The bubble keeps its width while the narration line changes length under it. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const bubble = canvas.getByText(/I am Hephaestus/u).closest("[data-slot=bubble]");
		const column = bubble?.parentElement;
		await expect(bubble?.getBoundingClientRect().width).toBe(column?.getBoundingClientRect().width);
	},
});
