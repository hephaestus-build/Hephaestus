import { type ReactNode, useState } from "react";
import { fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectControlOnScreen, expectDialogFitsViewport } from "@/stories/reflow";

import { ConfirmDialog, type ConfirmDialogProps } from "./ConfirmDialog";

interface Row {
	id: number;
	displayName: string;
}

const row: Row = { id: 7, displayName: "GPT-5" };

function ConfirmHarness(props: ConfirmDialogProps<Row>) {
	const [subject, setSubject] = useState<Row | null>(props.subject);
	const [deleted, setDeleted] = useState<Row | null>(null);
	return (
		<>
			<ConfirmDialog
				{...props}
				subject={subject}
				onConfirm={(confirmed) => {
					props.onConfirm(confirmed);
					setDeleted(confirmed);
				}}
				onClose={() => {
					props.onClose();
					setSubject(null);
				}}
			/>
			{deleted != null && <p>Deleted “{deleted.displayName}”</p>}
		</>
	);
}

const meta = preview.type<{ args: ConfirmDialogProps<Row> }>().meta({
	component: ConfirmDialog as (props: ConfirmDialogProps<Row>) => ReactNode,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: {
		subject: row,
		title: (subject: Row) => `Delete “${subject.displayName}”?`,
		description:
			"This deletes the model. If a workspace still uses it, the delete fails. You cannot undo this.",
		confirmLabel: "Delete",
		onConfirm: fn(),
		onClose: fn(),
	},
});

export const Default = meta.story();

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

export const Confirming = meta.story({
	render: (args) => <ConfirmHarness {...args} />,
	play: async ({ canvas }) => {
		const dialog = within(await screen.findByRole("alertdialog"));
		await userEvent.click(dialog.getByRole("button", { name: "Delete" }));

		canvas.getByText("Deleted “GPT-5”");
	},
});
