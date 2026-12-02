import { screen, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import {
	Dialog,
	DialogContent,
	DialogDescription,
	DialogHeader,
	DialogTitle,
	DialogTrigger,
} from "@/components/ui/dialog";
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover";
import { expectSettledVisible } from "@/stories/overlay";

// Test-only, hidden from Storybook (`!dev`): these stories assert that an overlay is visible once it
// opens. A popup fades from its `data-starting-style` frame, which is transparent by design, so each
// story waits for that frame to clear. A story that tests the fade itself takes its time with
// `withAnimationTime`.
const meta = preview.meta({
	tags: ["!dev"],
	parameters: { chromatic: { disableSnapshot: true } },
});

const message = "Turning off silent mode sends the held feedback.";

export const DialogVisibleWhenItOpens = meta.story({
	render: () => (
		<Dialog>
			<DialogTrigger>Turn off silent mode</DialogTrigger>
			<DialogContent>
				<DialogHeader>
					<DialogTitle>Turn off silent mode?</DialogTitle>
					<DialogDescription>{message}</DialogDescription>
				</DialogHeader>
			</DialogContent>
		</Dialog>
	),
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Turn off silent mode" }));
		await expectSettledVisible(screen.getByText(message));
	},
});

export const PopoverVisibleWhenItOpens = meta.story({
	render: () => (
		<Popover>
			<PopoverTrigger>About silent mode</PopoverTrigger>
			<PopoverContent aria-label="About silent mode">{message}</PopoverContent>
		</Popover>
	),
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "About silent mode" }));
		await expectSettledVisible(screen.getByText(message));
	},
});
