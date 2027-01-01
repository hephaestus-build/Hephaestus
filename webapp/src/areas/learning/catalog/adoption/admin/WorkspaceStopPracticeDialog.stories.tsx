import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";

import { expectSettledVisible } from "@/stories/overlay";

import { currentDefinition } from "@/domain/learning/practice-definition";
import { mockPractice } from "./fixtures";
import { WorkspaceStopPracticeDialog } from "./WorkspaceStopPracticeDialog";

const { name } = currentDefinition(mockPractice);

const meta = preview.meta({
	component: WorkspaceStopPracticeDialog,
	render: (args) => (
		<DialogExample onOpenChange={args.onOpenChange}>
			{({ open, onOpenChange }) => (
				<WorkspaceStopPracticeDialog
					{...args}
					practice={open ? args.practice : null}
					onOpenChange={onOpenChange}
				/>
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs },
	args: { practice: mockPractice, pending: false, onOpenChange: fn(), onConfirm: fn() },
});

async function openDialog() {
	const dialog = await screen.findByRole("alertdialog", { name: `Stop practice “${name}”?` });
	await expectSettledVisible(dialog);
	return dialog;
}

export const Confirm = meta.story({
	play: async ({ args }) => {
		const dialog = await openDialog();
		// The one thing that a resume does not bring back.
		await expect(dialog).toHaveAccessibleDescription(
			/Feedback that still waits is not sent, even after you resume the practice\./u,
		);
		await userEvent.click(within(dialog).getByRole("button", { name: "Stop practice" }));
		await expect(args.onConfirm).toHaveBeenCalledWith(mockPractice);
		// Confirming does not close the dialog: it stays until the practice is stopped.
		await expect(args.onOpenChange).not.toHaveBeenCalled();
	},
});

export const Cancel = meta.story({
	play: async ({ args }) => {
		const dialog = await openDialog();
		await userEvent.click(within(dialog).getByRole("button", { name: "Cancel" }));
		await expect(args.onOpenChange).toHaveBeenCalledWith(false);
		await expect(args.onConfirm).not.toHaveBeenCalled();
	},
});

/** While the request runs, the action keeps focus, starts nothing, and nothing closes the dialog. */
export const Stopping = meta.story({
	args: { pending: true },
	play: async ({ args }) => {
		const dialog = await openDialog();
		const stopping = within(dialog).getByRole("button", { name: "Stopping…" });
		await expect(stopping).toHaveAttribute("aria-disabled", "true");
		await expect(within(dialog).getByRole("button", { name: "Cancel" })).toBeDisabled();
		stopping.focus();
		await userEvent.keyboard("{Enter}{Escape}");
		await expect(args.onConfirm).not.toHaveBeenCalled();
		await expect(args.onOpenChange).not.toHaveBeenCalled();
	},
});

/** A refusal stays in the dialog, in the server's words, and the admin can try again. */
export const Refused = meta.story({
	args: { error: "Another request is changing this data. Reload and try again." },
	play: async ({ args }) => {
		const dialog = await openDialog();
		const alert = within(dialog).getByRole("alert");
		await expect(alert).toHaveTextContent("We could not stop the practice");
		await expect(alert).toHaveTextContent("Another request is changing this data.");
		await userEvent.click(within(dialog).getByRole("button", { name: "Stop practice" }));
		await expect(args.onConfirm).toHaveBeenCalledOnce();
	},
});
