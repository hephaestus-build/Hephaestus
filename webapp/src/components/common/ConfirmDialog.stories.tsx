import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview, { modalDocs } from "#.storybook/preview";

import { expectControlOnScreen, expectDialogFitsViewport } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { ConfirmDialog, type ConfirmDialogProps } from "./ConfirmDialog";

interface Row {
	id: number;
	displayName: string;
}

const row: Row = { id: 7, displayName: "GPT-5" };

// Typed spies, so a play can read the order in which they were called.
const onConfirm = fn<(subject: Row) => void>();
const onClose = fn<() => void>();

/** The caller owns `subject`: `onClose` clears it, as every caller does, while the spies still fire. */
function ClosingConfirm(props: ConfirmDialogProps<Row>) {
	return (
		<Stateful initial={props.subject}>
			{(subject, setSubject) => (
				<ConfirmDialog
					{...props}
					subject={subject}
					onClose={() => {
						props.onClose();
						setSubject(null);
					}}
				/>
			)}
		</Stateful>
	);
}

const meta = preview.type<{ args: ConfirmDialogProps<Row> }>().meta({
	component: ConfirmDialog<Row>,
	parameters: { docs: modalDocs, layout: "centered" },
	tags: ["autodocs"],
	args: {
		subject: row,
		title: (subject: Row) => `Delete “${subject.displayName}”?`,
		description:
			"This deletes the model. If a workspace still uses it, the delete fails. You cannot undo this.",
		confirmLabel: "Delete",
		onConfirm,
		onClose,
	},
});

export const Default = meta.story();

/** Block content the person confirms, such as the exact text a command posts, sits under the description. */
export const WithDetails = meta.story({
	args: {
		details: (subject: Row) => (
			<ul className="list-disc pl-5 text-sm">
				<li>{subject.displayName} answers no more questions.</li>
				<li>Its usage history stays.</li>
			</ul>
		),
	},
	play: async () => {
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(dialog.getByRole("list")).toHaveTextContent("GPT-5 answers no more questions.");
		// The description stays one paragraph: the list is not inside it.
		await expect(dialog.getByRole("list").closest("p")).toBeNull();
	},
});

export const CustomVerbs = meta.story({
	args: {
		title: (subject: Row) => `Turn off “${subject.displayName}”?`,
		description: (subject: Row) =>
			`This immediately stops requests through every model on ${subject.displayName}.`,
		confirmLabel: "Turn off connection",
		cancelLabel: "Keep active",
	},
});

export const LongName = meta.story({
	args: {
		subject: { id: 8, displayName: "gpt-5-turbo-preview-2026-07-01-eu-central-fallback" },
	},
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectDialogFitsViewport();
		await expectControlOnScreen(screen.getByRole("button", { name: /^cancel$/iu }));
		await expectControlOnScreen(screen.getByRole("button", { name: /^delete$/iu }));
	},
});

/** Confirming hands the subject to `onConfirm`, then calls `onClose`, and the dialog closes. */
export const Confirming = meta.story({
	render: (args) => <ClosingConfirm {...args} />,
	play: async () => {
		const dialog = within(await screen.findByRole("alertdialog"));
		await userEvent.click(dialog.getByRole("button", { name: "Delete" }));

		await expect(onConfirm).toHaveBeenCalledOnce();
		await expect(onConfirm).toHaveBeenCalledWith(row);
		await expect(onClose).toHaveBeenCalledOnce();
		await expect(onConfirm.mock.invocationCallOrder.at(-1)).toBeLessThan(
			onClose.mock.invocationCallOrder.at(-1) ?? 0,
		);
		await waitFor(async () => {
			await expect(screen.queryByRole("alertdialog")).toBeNull();
		});
	},
});

/** Cancelling closes the dialog and confirms nothing. */
export const Cancelling = meta.story({
	render: (args) => <ClosingConfirm {...args} />,
	play: async () => {
		const dialog = within(await screen.findByRole("alertdialog"));
		await userEvent.click(dialog.getByRole("button", { name: "Cancel" }));

		await expect(onClose).toHaveBeenCalledOnce();
		await expect(onConfirm).not.toHaveBeenCalled();
		await waitFor(async () => {
			await expect(screen.queryByRole("alertdialog")).toBeNull();
		});
	},
});

/** The confirm waits, focusable, while what the person confirms still loads. Cancel works at once. */
export const DetailsPending = meta.story({
	args: { details: () => <p className="text-sm">Counting…</p>, detailsPending: true },
	play: async () => {
		const dialog = await screen.findByRole("alertdialog");
		const confirm = within(dialog).getByRole("button", { name: "Delete" });
		await expect(confirm).toHaveAttribute("aria-disabled", "true");
		confirm.focus();
		await userEvent.keyboard("{Enter}");
		await expect(onConfirm).not.toHaveBeenCalled();
	},
});
