import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";

import { StickyBar } from "./StickyBar";

const meta = preview.meta({
	component: StickyBar,
	args: {
		children: (
			<Button variant="outline" className="w-full">
				Jump to a section
			</Button>
		),
	},
	render: (args) => (
		<div className="mx-auto max-w-prose p-4">
			<StickyBar {...args} />
			<div className="space-y-4 pt-6">
				{Array.from({ length: 30 }, (_, index) => (
					<p key={index}>
						Feedback on your work names the practice, shows the lines it is about and says what you
						can try next.
					</p>
				))}
			</div>
		</div>
	),
});

/** The text fades out below the bar. Scroll the page to see it. */
export const Scrolled = meta.story({
	play: async ({ canvas }) => {
		window.scrollTo(0, 210);
		const bar = canvas.getByRole("button", { name: "Jump to a section" });
		await expect(bar.getBoundingClientRect().top).toBeLessThan(16);
	},
});
