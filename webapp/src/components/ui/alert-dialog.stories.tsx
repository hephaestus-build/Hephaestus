import { checkPattern } from "@ui-sdk/core/testing";
import { Trash2Icon } from "lucide-react";
import { type ComponentProps, useState } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import {
	AlertDialog,
	AlertDialogClose,
	AlertDialogAction,
	AlertDialogCancel,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogMedia,
	AlertDialogTitle,
	AlertDialogTrigger,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";

type AlertOptions = Pick<ComponentProps<typeof AlertDialogContent>, "size">;

function DiscardDraft({ size, ...props }: ComponentProps<typeof AlertDialog> & AlertOptions) {
	const [discarded, setDiscarded] = useState(false);
	if (discarded) {
		return (
			<p role="status">
				Draft discarded.{" "}
				<Button variant="outline" onClick={() => setDiscarded(false)}>
					Start another draft
				</Button>
			</p>
		);
	}
	return (
		<AlertDialog {...props}>
			<AlertDialogTrigger render={<Button variant="destructive-outline" />}>
				Discard draft
			</AlertDialogTrigger>
			<AlertDialogContent size={size}>
				<AlertDialogHeader>
					<AlertDialogMedia>
						<Trash2Icon aria-hidden="true" />
					</AlertDialogMedia>
					<AlertDialogTitle>Discard this draft?</AlertDialogTitle>
					<AlertDialogDescription>
						You will lose the changes you made since you last saved.
					</AlertDialogDescription>
				</AlertDialogHeader>
				<AlertDialogFooter>
					<AlertDialogCancel>Keep editing</AlertDialogCancel>
					<AlertDialogAction
						variant="destructive"
						data-agent-confirm="Discards unsaved changes."
						onClick={() => {
							setDiscarded(true);
						}}
					>
						Discard
					</AlertDialogAction>
				</AlertDialogFooter>
			</AlertDialogContent>
		</AlertDialog>
	);
}

const meta = preview.type<{ args: AlertOptions }>().meta({
	component: AlertDialog,
	subcomponents: {
		AlertDialogAction,
		AlertDialogCancel,
		AlertDialogClose,
		AlertDialogContent,
		AlertDialogDescription,
		AlertDialogFooter,
		AlertDialogHeader,
		AlertDialogMedia,
		AlertDialogTitle,
		AlertDialogTrigger,
	},
	argTypes: {
		size: { control: "inline-radio", options: ["default", "sm"] },
		dismissible: {
			control: "boolean",
			description: "Allow Escape to cancel. Keep editing and Discard remain available either way.",
		},
	},
	parameters: { layout: "centered" },
	args: { size: "default", dismissible: true, onOpenChange: fn() },
	render: (args) => <DiscardDraft {...args} />,
});

/** The open dialog follows the WAI-ARIA alertdialog pattern. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Discard draft" }));
		const dialog = await screen.findByRole("alertdialog");
		await waitFor(async () => expect(dialog.contains(document.activeElement)).toBe(true));
		await checkPattern(dialog, "alertdialog");
		await expect(dialog).toHaveAttribute("data-size", "default");
	},
});

/** Escape restores focus and reports why the dialog closed. */
export const Keyboard = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Discard draft" });
		await userEvent.tab();
		await expect(trigger).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		const dialog = await screen.findByRole("alertdialog", { name: "Discard this draft?" });
		await expect(dialog).toHaveAccessibleDescription(
			"You will lose the changes you made since you last saved.",
		);
		await expect(dialog).toHaveAttribute("data-open");
		const cancel = within(dialog).getByRole("button", { name: "Keep editing" });
		await waitFor(async () => expect(cancel).toHaveFocus());
		await userEvent.tab({ shift: true });
		await expect(within(dialog).getByRole("button", { name: "Discard" })).toHaveFocus();
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(trigger).toHaveFocus());
		await expect(args.onOpenChange).toHaveBeenLastCalledWith(
			false,
			expect.objectContaining({ reason: "escape-key" }),
		);
		await expect(screen.queryByRole("alertdialog")).toBeNull();
	},
});

/** The small layout keeps the two choices side by side. */
export const Compact = meta.story({
	args: { size: "sm" },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Discard draft" }));
		await expect(await screen.findByRole("alertdialog")).toHaveAttribute("data-size", "sm");
	},
});

/** The destructive button carries the confirmation text and discards the draft. */
export const Confirm = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Discard draft" }));
		const action = await screen.findByRole("button", { name: "Discard" });
		await expect(action).toHaveAttribute("data-agent-confirm", "Discards unsaved changes.");
		await userEvent.click(action);
		await expect(await canvas.findByRole("status")).toHaveTextContent("Draft discarded.");
		await userEvent.click(canvas.getByRole("button", { name: "Start another draft" }));
		await expect(canvas.getByRole("button", { name: "Discard draft" })).toBeVisible();
	},
});

/** The open dialog uses the dark theme. */
export const DarkMode = meta.story({
	globals: { theme: "dark" },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Discard draft" }));
		await expect(await screen.findByRole("alertdialog")).toBeVisible();
	},
});
/** The actions stay in reach at 320 px. */
export const Reflow = meta.story({ ...Default.input, globals: { viewport: { value: "reflow" } } });

/** Pressing outside leaves the decision open. Cancel dismisses it. */
export const OutsidePress = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Discard draft" });
		await userEvent.click(trigger);
		const dialog = await screen.findByRole("alertdialog");
		const backdrop = document.querySelector<HTMLElement>('[data-slot="alert-dialog-backdrop"]');
		if (!backdrop) {
			throw new Error("Missing alert dialog backdrop");
		}
		await expect(args.onOpenChange).toHaveBeenCalledOnce();
		await userEvent.click(backdrop);
		await expect(args.onOpenChange).toHaveBeenCalledOnce();
		await expect(dialog).toHaveAttribute("data-open");
		await userEvent.click(within(dialog).getByRole("button", { name: "Keep editing" }));
		await waitFor(async () => expect(screen.queryByRole("alertdialog")).toBeNull());
		await expect(trigger).toBeVisible();
	},
});

/** Cancel still works when the caller requires an explicit choice. */
export const ExplicitChoice = meta.story({
	args: { dismissible: false },
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Discard draft" });
		await userEvent.click(trigger);
		const dialog = await screen.findByRole("alertdialog");
		const cancel = within(dialog).getByRole("button", { name: "Keep editing" });
		await waitFor(async () => expect(cancel).toHaveFocus());
		await userEvent.keyboard("{Escape}");
		await expect(dialog).toHaveAttribute("data-open");
		await userEvent.keyboard("{Enter}");
		await waitFor(async () => expect(trigger).toHaveFocus());
		await expect(screen.queryByRole("alertdialog")).toBeNull();
	},
});
