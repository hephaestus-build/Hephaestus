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

/** Open the dialog and popover to compare their first visible frames. */
const meta = preview.meta({
	parameters: { chromatic: { disableSnapshot: true } },
});

const message = "Hephaestus checks restored messages before it can send them.";

export const DialogVisibleWhenItOpens = meta.story({
	render: () => (
		<Dialog>
			<DialogTrigger>Check recovery</DialogTrigger>
			<DialogContent>
				<DialogHeader>
					<DialogTitle>Check recovery?</DialogTitle>
					<DialogDescription>{message}</DialogDescription>
				</DialogHeader>
			</DialogContent>
		</Dialog>
	),
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Check recovery" }));
		await expectSettledVisible(screen.getByText(message));
	},
});

export const PopoverVisibleWhenItOpens = meta.story({
	render: () => (
		<Popover>
			<PopoverTrigger>About recovery</PopoverTrigger>
			<PopoverContent aria-label="About recovery">{message}</PopoverContent>
		</Popover>
	),
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "About recovery" }));
		await expectSettledVisible(screen.getByText(message));
	},
});
