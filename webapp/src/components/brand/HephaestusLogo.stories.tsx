import { expect, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import type { StoryContext } from "@storybook/react-vite";
import { HephaestusLogo, type HephaestusLogoProps, HephaestusWordmark } from "./HephaestusLogo";

const meta = preview.meta({
	component: HephaestusLogo,
	parameters: { layout: "centered" },
	args: { markClassName: "size-12", wordmarkClassName: "text-3xl" },
});

async function expectMarksLoaded(
	{ canvasElement }: StoryContext<HephaestusLogoProps>,
	count: number,
) {
	const marks = canvasElement.querySelectorAll("img");
	await expect(marks).toHaveLength(count);
	for (const mark of marks) {
		await waitFor(async () => expect(mark.naturalWidth).toBeGreaterThan(0));
	}
}

/** The mark and the wordmark. Use it as the product lockup in the app. */
export const Default = meta.story({
	play: async (context) => {
		await expectMarksLoaded(context, 1);
		const wordmark = context.canvas.getByText("Hephaestus");
		await expect(wordmark).toBeVisible();
		const family = "Hephaestus Wordmark";
		await expect(getComputedStyle(wordmark).fontFamily).toContain(family);
		await expect(getComputedStyle(document.body).fontFamily).not.toContain(family);
		const faces = await wordmark.ownerDocument.fonts.load(`600 16px "${family}"`, "Hephaestus");
		await expect(faces).toHaveLength(1);
		const letters = document.createRange();
		letters.selectNodeContents(wordmark);
		await expect(letters.getBoundingClientRect().width).toBeCloseTo(
			wordmark.getBoundingClientRect().width,
			0,
		);
	},
});

/** The light and the dark theme. */
export const Themes = meta.story({
	render: (args) => (
		<div className="grid overflow-hidden rounded-2xl border sm:grid-cols-2">
			<div className="flex min-h-48 items-center bg-background p-10 text-foreground">
				<HephaestusLogo {...args} />
			</div>
			{/* The palette comes from a wrapper, not the theme global, so one page shows both. */}
			<div className="dark flex min-h-48 items-center bg-background p-10 text-foreground">
				<HephaestusLogo {...args} />
			</div>
		</div>
	),
	play: async (context) => expectMarksLoaded(context, 2),
});

/** The wordmark without the mark. */
export const Wordmark = meta.story({
	render: () => <HephaestusWordmark className="text-4xl" />,
});
