import { useRef, useState } from "react";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";

import type { PracticeGroup } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import {
	expectPendingKeepsFocus,
	openConfirmByKeyboard,
	standInRequest,
} from "@/stories/confirm-by-keyboard";
import { expectDismissed } from "@/stories/overlay";

import { practiceGroup } from "./fixtures";
import { WorkspaceDeletePracticeGroupDialog } from "./WorkspaceDeletePracticeGroupDialog";

const reviewReady = practiceGroup();
const communication = practiceGroup({ id: "2", slug: "communication", name: "Communication" });

/** Confirms deleting a practice group on the workspace's practices page. */
const meta = preview.meta({
	component: WorkspaceDeletePracticeGroupDialog,
	render: (args) => (
		<DialogExample onOpenChange={args.onOpenChange}>
			{({ open, onOpenChange }) => (
				<WorkspaceDeletePracticeGroupDialog
					{...args}
					group={open ? args.group : null}
					onOpenChange={onOpenChange}
				/>
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs },
	args: {
		group: reviewReady,
		pending: false,
		onOpenChange: fn(),
		onConfirm: fn(),
		finalFocus: undefined,
	},
});

export const Default = meta.story({
	play: async ({ args }) => {
		const dialog = await screen.findByRole("alertdialog", {
			name: "Delete group “Submitting review-ready work”?",
		});
		await userEvent.click(within(dialog).getByRole("button", { name: "Delete group" }));
		await expect(args.onConfirm).toHaveBeenCalledWith(reviewReady);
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

/** The page's part: each group's menu opens the dialog, and a deleted group leaves the list. */
function DeleteThatEnds({ onConfirm }: { onConfirm: (group: PracticeGroup) => void }) {
	const [state, setState] = useState({
		groups: [communication, reviewReady],
		deleting: null as PracticeGroup | null,
		pending: false,
		deleted: false,
	});
	const heading = useRef<HTMLHeadingElement>(null);
	return (
		<>
			<h1 ref={heading} tabIndex={-1}>
				Practice setup
			</h1>
			<ul className="space-y-2">
				{state.groups.map((group) => (
					<li key={group.slug}>
						<Button
							variant="outline"
							onClick={() =>
								setState((current) => ({ ...current, deleting: group, deleted: false }))
							}
						>
							Delete {group.name}…
						</Button>
					</li>
				))}
			</ul>
			<WorkspaceDeletePracticeGroupDialog
				group={state.deleting}
				pending={state.pending}
				finalFocus={() => (state.deleted ? heading.current : null)}
				onOpenChange={(open) => {
					if (!open) {
						setState((current) => ({ ...current, deleting: null }));
					}
				}}
				onConfirm={(group) => {
					onConfirm(group);
					setState((current) => ({ ...current, pending: true }));
					void standInRequest().then(() => {
						setState((current) => ({
							groups: current.groups.filter((g) => g.slug !== group.slug),
							deleting: null,
							pending: false,
							deleted: true,
						}));
					});
				}}
			/>
		</>
	);
}

/**
 * Deleting from the keyboard. Escape closes only the confirmation and returns focus to its opener.
 * A confirmed delete keeps focus on the action while it runs. Then the group leaves, the dialog
 * closes, and focus goes to the heading of the page, because the control that opened it is gone.
 */
export const DeleteByKeyboard = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => <DeleteThatEnds onConfirm={args.onConfirm} />,
	play: async ({ args, canvas }) => {
		const dialog = await openConfirmByKeyboard(
			canvas.getByRole("button", { name: "Delete Submitting review-ready work…" }),
			"Delete group “Submitting review-ready work”?",
		);
		await userEvent.tab();
		await expect(within(dialog).getByRole("button", { name: "Delete group" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onConfirm).toHaveBeenCalledWith(reviewReady);
		await expectPendingKeepsFocus(dialog, "Deleting…");

		await expectDismissed("alertdialog");
		await waitFor(async () =>
			expect(canvas.getByRole("heading", { name: "Practice setup" })).toHaveFocus(),
		);
	},
});
