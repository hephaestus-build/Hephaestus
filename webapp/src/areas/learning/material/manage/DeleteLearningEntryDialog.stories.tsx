import { useState } from "react";
import { expect, fn, screen, userEvent, waitFor } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { DialogExample } from "@/stories/DialogExample";
import { expectDismissed, expectSettledVisible } from "@/stories/overlay";
import { deferred } from "@/test/async";

import {
	DeleteLearningEntryDialog,
	type DeleteLearningEntryDialogProps,
} from "./DeleteLearningEntryDialog";
import { entryByKey } from "./learning-fixtures";

/** A practice of the workspace's own that members see. */
const ownPractice = entryByKey("ask-early");

type Failure = DeleteLearningEntryDialogProps["failure"];

/** The answer of the server that a play holds back, so the story shows the dialog while it waits. */
let answer = deferred<Failure>();

/** A host as the route will be: it keeps the entry until the server deleted it. */
function DeletingRoute(args: DeleteLearningEntryDialogProps) {
	const [request, setRequest] = useState({ pending: args.pending, failure: args.failure });
	return (
		<DialogExample onClose={args.onClose}>
			{({ open, onClose }) => (
				<DeleteLearningEntryDialog
					{...args}
					{...request}
					entry={open ? args.entry : null}
					onClose={onClose}
					onConfirm={(entry) => {
						args.onConfirm(entry);
						answer = deferred<Failure>();
						setRequest({ pending: true, failure: null });
						void answer.promise.then((failure) => {
							setRequest({ pending: false, failure });
							if (failure === null) {
								onClose();
							}
						});
					}}
				/>
			)}
		</DialogExample>
	);
}

const meta = preview.meta({
	component: DeleteLearningEntryDialog,
	render: (args) => <DeletingRoute {...args} />,
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		entry: ownPractice,
		pending: false,
		failure: null,
		onConfirm: fn(),
		onArchive: fn(),
		onClose: fn(),
	},
	argTypes: { entry: { control: false } },
});

const question = async () => screen.findByRole("alertdialog");
const button = (name: string) => screen.getByRole("button", { name });

/**
 * The dialog says what goes and that it does not come back. It stays open and busy while the server
 * deletes, and it closes when the practice is gone.
 */
export const Default = meta.story({
	play: async ({ args }) => {
		const dialog = await screen.findByRole("alertdialog", {
			name: "Delete “Ask early when you are stuck”?",
		});
		await expectSettledVisible(dialog);
		await expect(dialog).toHaveTextContent(
			"Its text is deleted, with its draft and every version. Members no longer see it on Learning. You cannot undo this. To hide it from members and keep its text, archive it.",
		);

		await userEvent.click(button("Delete practice"));
		await expect(args.onConfirm).toHaveBeenCalledWith(ownPractice);
		await expect(await screen.findByRole("button", { name: "Deleting…" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await expect(button("Cancel")).toBeDisabled();
		await userEvent.keyboard("{Escape}");
		await expect(dialog).toBeVisible();

		answer.resolve(null);
		await expectDismissed("alertdialog");
	},
});

/** Cancel deletes nothing. */
export const Cancel = meta.story({
	play: async ({ args }) => {
		await expectSettledVisible(await question());
		await userEvent.click(button("Cancel"));
		await expectDismissed("alertdialog");
		await expect(args.onConfirm).not.toHaveBeenCalled();
		await expect(args.onClose).toHaveBeenCalled();
	},
});

/** The milder way: the practice leaves Learning, and its text stays. */
export const ArchiveInPlaceOfDelete = meta.story({
	play: async ({ args }) => {
		await expectSettledVisible(await question());
		await userEvent.click(button("Archive"));
		await expect(args.onArchive).toHaveBeenCalledWith(ownPractice);
		await expect(args.onConfirm).not.toHaveBeenCalled();
		await expectDismissed("alertdialog");
	},
});

/**
 * A question named the practice after the page was read, so the server refuses. The dialog stays
 * and says so. Delete goes, and Archive is the next step.
 */
export const InUse = meta.story({
	play: async () => {
		const dialog = await question();
		await expectSettledVisible(dialog);
		await userEvent.click(button("Delete practice"));
		answer.resolve("IN_USE");

		await expect(await screen.findByText("This practice cannot be deleted")).toBeVisible();
		await expect(dialog).toHaveTextContent("A question, a Check or a Finding names it now.");
		await expect(screen.queryByRole("button", { name: /^Delet/u })).toBeNull();
		await waitFor(async () => {
			await expect(button("Close")).toHaveFocus();
		});
		await expect(button("Archive")).toHaveAttribute("data-variant", "default");
	},
});

/** An archived practice that is in use stays as it is. The dialog offers only to close. */
export const InUseAndArchived = meta.story({
	args: { entry: { ...ownPractice, state: "ARCHIVED" }, failure: "IN_USE" },
	play: async () => {
		const dialog = await question();
		await expect(dialog).toHaveTextContent("It stays archived, so members do not see it.");
		await expect(screen.queryByRole("button", { name: "Archive" })).toBeNull();
		await expect(screen.queryByRole("button", { name: "Delete practice" })).toBeNull();
		await expect(button("Close")).toBeEnabled();
	},
});

/**
 * Another admin published a text while the dialog was open, so the server refuses. Nothing is
 * deleted, and Delete goes: the admin looks at the practice before a second try.
 */
export const ChangedAfterTheQuestion = meta.story({
	play: async () => {
		const dialog = await question();
		await expectSettledVisible(dialog);
		await userEvent.click(button("Delete practice"));
		answer.resolve("CHANGED");

		await expect(await screen.findByText("This practice changed after you asked")).toBeVisible();
		await expect(dialog).toHaveTextContent("Nothing is deleted.");
		await expect(screen.queryByRole("button", { name: /^Delet/u })).toBeNull();
		await waitFor(async () => {
			await expect(button("Close")).toHaveFocus();
		});
		await expect(button("Archive")).toHaveAttribute("data-variant", "outline");
	},
});

/** The delete failed for another reason. The dialog stays, and Delete tries again. */
export const DeleteFailed = meta.story({
	play: async () => {
		const dialog = await question();
		await expectSettledVisible(dialog);
		await userEvent.click(button("Delete practice"));
		answer.resolve({ error: { status: 500 } });

		await expect(await screen.findByText("We could not delete this practice")).toBeVisible();
		await expect(dialog).toBeVisible();
		await expect(button("Delete practice")).toBeEnabled();
		await expect(button("Cancel")).toBeEnabled();
	},
});

/**
 * A competency goes without its practices and without the goals of members, and a text of the
 * catalog can be taken again.
 */
export const CompetencyFromTheCatalog = meta.story({
	args: { entry: entryByKey("limiting-work-to-one-thing") },
	play: async () => {
		const dialog = await screen.findByRole("alertdialog", {
			name: "Delete “Limiting work to one thing”?",
		});
		await expect(dialog).toHaveTextContent(
			"Its 4 practices stay. A practice with no other competency then stands under Other. Members keep their goals for this competency, with the name that they chose. You cannot undo this, but you can take it from the catalog again.",
		);
		await expect(button("Delete competency")).toBeVisible();
	},
});

/** An entry that was never published has only its draft. Members never saw it, so Archive is no way. */
export const NeverPublished = meta.story({
	args: { entry: entryByKey("pair-on-risky-changes") },
	play: async () => {
		const dialog = await question();
		await expect(dialog).toHaveTextContent("Its draft is deleted. You cannot undo this.");
		await expect(dialog).not.toHaveTextContent("Members");
		await expect(screen.queryByRole("button", { name: "Archive" })).toBeNull();
	},
});

const longName =
	"Explaining the reasons for a decision so that a teammate who joins next quarter can still follow it without asking";

/** A long name wraps in the title. */
export const LongName = meta.story({
	args: { entry: { ...ownPractice, name: longName } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectSettledVisible(
			await screen.findByRole("alertdialog", { name: `Delete “${longName}”?` }),
		);
	},
});
