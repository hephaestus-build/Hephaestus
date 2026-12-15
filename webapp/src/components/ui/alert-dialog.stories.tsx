import { Trash2Icon } from "lucide-react";
import { type ComponentProps, useState } from "react";
import { expect, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import {
	AlertDialog,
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

function DiscardDraft(props: ComponentProps<typeof AlertDialogContent>) {
	const [open, setOpen] = useState(false);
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
		<AlertDialog open={open} onOpenChange={setOpen}>
			<AlertDialogTrigger render={<Button variant="destructive-outline" />}>
				Discard draft
			</AlertDialogTrigger>
			<AlertDialogContent {...props}>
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
						onClick={() => {
							setOpen(false);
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

const meta = preview.meta({
	component: AlertDialogContent,
	tags: ["autodocs"],
	parameters: {
		layout: "centered",
		docs: {
			description: {
				component: `Use an alert dialog before someone loses work or changes access. For a reversible change, offer Undo. For a form, use Dialog.

### Anatomy
AlertDialog owns the open state. Trigger opens Content over a backdrop. Header groups optional Media with the Title and Description that name and describe the decision. Footer puts Cancel first so keyboard focus starts on the safe choice. Action is a button. The caller closes the dialog when the action succeeds.

**Do** pair “Keep editing” with “Discard” and say what will be lost. **Don't** ask “Are you sure?” with “Yes” and “No”.

[UI SDK Alert Dialog](https://ui-sdk.dev/docs/react/components/alert-dialog) · [WAI-ARIA alert dialog pattern](https://www.w3.org/WAI/ARIA/apg/patterns/alertdialog/)`,
			},
		},
	},
	args: { size: "default" },
	render: (args) => <DiscardDraft {...args} />,
});

export const Default = meta.story();

export const Keyboard = meta.story({
	play: async ({ canvas, userEvent }) => {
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
		await expect(screen.queryByRole("alertdialog")).toBeNull();
	},
});

export const Compact = meta.story({
	args: { size: "sm" },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Discard draft" }));
		await expect(await screen.findByRole("alertdialog")).toHaveAttribute("data-size", "sm");
	},
});

export const Confirm = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Discard draft" }));
		await userEvent.click(await screen.findByRole("button", { name: "Discard" }));
		await expect(await canvas.findByRole("status")).toHaveTextContent("Draft discarded.");
		await userEvent.click(canvas.getByRole("button", { name: "Start another draft" }));
		await expect(canvas.getByRole("button", { name: "Discard draft" })).toBeVisible();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Discard draft" }));
		await expect(await screen.findByRole("alertdialog")).toBeVisible();
	},
});
export const Reflow = meta.story({ ...Dark.input, globals: { viewport: { value: "reflow" } } });
