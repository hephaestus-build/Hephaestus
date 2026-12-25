import { expect, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { HephaestusLogo, HephaestusWordmark } from "./HephaestusLogo";

const meta = preview.meta({
	component: HephaestusLogo,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
});

export const LightAndDark = meta.story({
	render: () => (
		<div className="grid overflow-hidden rounded-2xl border sm:grid-cols-2">
			<div className="flex min-h-48 items-center bg-background p-10 text-foreground">
				<HephaestusLogo markClassName="size-12" wordmarkClassName="text-3xl" />
			</div>
			{/* The palette comes from a wrapper, not the theme global, so one page shows both. */}
			<div className="dark flex min-h-48 items-center bg-background p-10 text-foreground">
				<HephaestusLogo markClassName="size-12" wordmarkClassName="text-3xl" />
			</div>
		</div>
	),
	play: async ({ canvasElement }) => {
		const marks = canvasElement.querySelectorAll("img");
		await expect(marks).toHaveLength(2);
		for (const mark of marks) {
			await waitFor(async () => expect(mark.naturalWidth).toBeGreaterThan(0));
		}
	},
});

export const Wordmark = meta.story({
	render: () => <HephaestusWordmark className="text-4xl font-semibold tracking-tight" />,
});
