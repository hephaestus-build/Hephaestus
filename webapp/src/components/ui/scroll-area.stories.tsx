import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { ScrollArea } from "@/components/ui/scroll-area";

/** A native scrolling region follows the browser's keyboard behavior. */
const meta = preview.meta({
	component: ScrollArea,
	tags: ["autodocs"],
	parameters: { layout: "centered" },
	args: { viewportClassName: "max-h-24" },
	render: (args) => (
		<div className="grid gap-2">
			<Button variant="outline">Before the log</Button>
			<ScrollArea {...args}>
				<ol className="space-y-2">
					<li>Review started</li>
					<li>Read the changed files</li>
					<li>Checked the sign-in flow</li>
					<li>Recorded an observation</li>
					<li>Prepared feedback</li>
					<li>
						<a href="?view=result" className="underline">
							Open the review result
						</a>
					</li>
				</ol>
			</ScrollArea>
			<Button variant="outline">After the log</Button>
		</div>
	),
});

/** Tabbing to a link below the fold brings it into view. */
export const Overflowing = meta.story({
	play: async ({ canvas, userEvent }) => {
		const list = canvas.getByRole("list");
		const topBeforeFocus = list.getBoundingClientRect().top;
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "Before the log" })).toHaveFocus();
		await userEvent.tab();
		await expect(canvas.getByRole("link", { name: "Open the review result" })).toHaveFocus();
		await expect(list.getBoundingClientRect().top).toBeLessThan(topBeforeFocus);
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "After the log" })).toHaveFocus();
	},
});

export const Fits = meta.story({
	args: { viewportClassName: "max-h-96" },
	play: async ({ canvas, userEvent }) => {
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "Before the log" })).toHaveFocus();
		await userEvent.tab();
		await expect(canvas.getByRole("link", { name: "Open the review result" })).toHaveFocus();
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "After the log" })).toHaveFocus();
	},
});
