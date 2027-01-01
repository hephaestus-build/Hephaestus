import { useState } from "react";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";

import type { Practice } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import {
	expectPendingKeepsFocus,
	openConfirmByKeyboard,
	standInRequest,
} from "@/stories/confirm-by-keyboard";
import { expectDismissed } from "@/stories/overlay";

import { definitionOf, mockPracticeOf } from "@/mocks/fixtures/practice";

import { currentDefinition } from "@/domain/learning/practice-definition";
import { mockPractice } from "./fixtures";
import { WorkspaceDeletePracticeDialog } from "./WorkspaceDeletePracticeDialog";

const first = mockPractice;
const second = mockPracticeOf({
	id: "2",
	slug: "test-coverage",
	position: 1,
	definition: definitionOf({ name: "Test Coverage" }),
});
const firstName = currentDefinition(first).name;
const secondName = currentDefinition(second).name;

/** Confirms deleting a practice on the workspace's practices page, and says how to stop one instead. */
const meta = preview.meta({
	component: WorkspaceDeletePracticeDialog,
	render: (args) => (
		<DialogExample onOpenChange={args.onOpenChange}>
			{({ open, onOpenChange }) => (
				<WorkspaceDeletePracticeDialog
					{...args}
					practice={open ? args.practice : null}
					onOpenChange={onOpenChange}
				/>
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs },
	args: { practice: second, pending: false, onOpenChange: fn(), onConfirm: fn() },
});

export const Default = meta.story({
	play: async ({ args }) => {
		const dialog = await screen.findByRole("alertdialog", {
			name: `Delete practice “${secondName}”?`,
		});
		await expect(dialog).toHaveAccessibleDescription(
			"This deletes the practice. You cannot undo this. If it was ever reviewed or tried, Hephaestus refuses. Use Stop instead.",
		);
		await userEvent.click(within(dialog).getByRole("button", { name: "Delete practice" }));
		await expect(args.onConfirm).toHaveBeenCalledWith(second);
	},
});

/** While the delete runs, the action says so. It stays focusable and starts nothing. */
export const Deleting = meta.story({
	args: { pending: true },
	play: async ({ args }) => {
		const deleting = await screen.findByRole("button", { name: "Deleting…" });
		await expect(deleting).toHaveAttribute("aria-disabled", "true");
		deleting.focus();
		await expect(deleting).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onConfirm).not.toHaveBeenCalled();
	},
});

/** The page's part: each practice's menu opens the dialog, and a deleted practice leaves the list. */
function DeleteThatEnds({ onConfirm }: { onConfirm: (practice: Practice) => void }) {
	const [state, setState] = useState({
		practices: [first, second],
		deleting: null as Practice | null,
		pending: false,
	});
	return (
		<>
			<ul className="space-y-2">
				{state.practices.map((practice) => (
					<li key={practice.slug}>
						<Button
							variant="outline"
							onClick={() => setState((current) => ({ ...current, deleting: practice }))}
						>
							Delete {currentDefinition(practice).name}…
						</Button>
					</li>
				))}
			</ul>
			<WorkspaceDeletePracticeDialog
				practice={state.deleting}
				pending={state.pending}
				onOpenChange={(open) => {
					if (!open) {
						setState((current) => ({ ...current, deleting: null }));
					}
				}}
				onConfirm={(practice) => {
					onConfirm(practice);
					setState((current) => ({ ...current, pending: true }));
					void standInRequest().then(() => {
						setState((current) => ({
							practices: current.practices.filter((p) => p.slug !== practice.slug),
							deleting: null,
							pending: false,
						}));
					});
				}}
			/>
		</>
	);
}

/**
 * Deleting from the keyboard. Escape closes only the confirmation and returns focus to its opener.
 * A confirmed delete keeps focus on the action while it runs. Then the practice leaves, the dialog
 * closes, and UI SDK returns focus to the neighbouring practice, not to the page.
 */
export const DeleteByKeyboard = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => <DeleteThatEnds onConfirm={args.onConfirm} />,
	play: async ({ args, canvas }) => {
		const dialog = await openConfirmByKeyboard(
			canvas.getByRole("button", { name: `Delete ${secondName}…` }),
			`Delete practice “${secondName}”?`,
		);
		await userEvent.tab();
		await expect(within(dialog).getByRole("button", { name: "Delete practice" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onConfirm).toHaveBeenCalledWith(second);
		await expectPendingKeepsFocus(dialog, "Deleting…");

		await expectDismissed("alertdialog");
		await waitFor(async () =>
			expect(canvas.getByRole("button", { name: `Delete ${firstName}…` })).toHaveFocus(),
		);
	},
});
