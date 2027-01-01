import { expect, fn, screen, userEvent } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { DialogExample } from "@/stories/DialogExample";
import { expectDismissed, expectSettledVisible } from "@/stories/overlay";

import { DeleteLearningEntryDialog } from "./DeleteLearningEntryDialog";
import { entryByKey } from "./learning-fixtures";

/** A practice of the workspace's own that members see. */
const ownPractice = entryByKey("ask-early");

const meta = preview.meta({
	component: DeleteLearningEntryDialog,
	render: (args) => (
		<DialogExample onClose={args.onClose}>
			{({ open, onClose }) => (
				<DeleteLearningEntryDialog {...args} entry={open ? args.entry : null} onClose={onClose} />
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: { entry: ownPractice, onConfirm: fn(), onClose: fn() },
	argTypes: { entry: { control: false } },
});

/** The dialog says what goes, closes at once on Delete, and hands the entry to the page. */
export const Default = meta.story({
	play: async ({ args }) => {
		const dialog = await screen.findByRole("alertdialog", {
			name: "Delete “Ask early when you are stuck”?",
		});
		await expectSettledVisible(dialog);
		await expect(dialog).toHaveTextContent(
			"Its text is deleted, with its draft and every version. Members no longer see it on Learning. You cannot undo this.",
		);
		await userEvent.click(screen.getByRole("button", { name: "Delete practice" }));
		await expect(args.onConfirm).toHaveBeenCalledWith(ownPractice);
		await expectDismissed("alertdialog");
	},
});

/** Cancel deletes nothing. */
export const Cancel = meta.story({
	play: async ({ args }) => {
		await expectSettledVisible(await screen.findByRole("alertdialog"));
		await userEvent.click(screen.getByRole("button", { name: "Cancel" }));
		await expectDismissed("alertdialog");
		await expect(args.onConfirm).not.toHaveBeenCalled();
		await expect(args.onClose).toHaveBeenCalled();
	},
});

/** A competency goes without its practices, and a text of the catalog can be taken again. */
export const CompetencyFromTheCatalog = meta.story({
	args: { entry: entryByKey("limiting-work-to-one-thing") },
	play: async () => {
		const dialog = await screen.findByRole("alertdialog", {
			name: "Delete “Limiting work to one thing”?",
		});
		await expect(dialog).toHaveTextContent(
			"Its 4 practices stay. A practice with no other competency then stands under Other. You cannot undo this, but you can take it from the catalog again.",
		);
		await expect(screen.getByRole("button", { name: "Delete competency" })).toBeVisible();
	},
});

/** An entry that was never published has only its draft, and members never saw it. */
export const NeverPublished = meta.story({
	args: { entry: entryByKey("pair-on-risky-changes") },
	play: async () => {
		const dialog = await screen.findByRole("alertdialog");
		await expect(dialog).toHaveTextContent("Its draft is deleted. You cannot undo this.");
		await expect(dialog).not.toHaveTextContent("Members");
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
