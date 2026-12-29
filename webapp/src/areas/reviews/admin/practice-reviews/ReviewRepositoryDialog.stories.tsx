import { useState } from "react";
import { expect, fn, screen, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";

import { expectSettledVisible } from "@/stories/overlay";

import { ReviewRepositoryDialog, type ReviewRepositoryDialogProps } from "./ReviewRepositoryDialog";

function Example(args: ReviewRepositoryDialogProps) {
	const [chosen, setChosen] = useState(args.chosen);
	return (
		<DialogExample initialOpen={args.open} onClose={args.onClose}>
			{({ open, onClose }) => (
				<ReviewRepositoryDialog
					{...args}
					chosen={chosen}
					onChoose={(value) => {
						setChosen(value);
						args.onChoose(value);
					}}
					open={open}
					onClose={onClose}
				/>
			)}
		</DialogExample>
	);
}

const meta = preview.meta({
	parameters: { docs: isolatedDocs },
	component: ReviewRepositoryDialog,
	render: Example,
	args: {
		chosen: null,
		history: null,
		onChoose: fn(),
		workspaceSlug: "aet",
		open: true,
		repositories: {
			status: "ready",
			options: [
				{ itemId: "300", name: "ls1intum/hephaestus" },
				{ itemId: "301", name: "ls1intum/artemis" },
			],
		},
		pending: false,
		onSubmit: fn(),
		onClose: fn(),
	},
	argTypes: { repositories: { control: false } },
});

const openDialog = async () => {
	const dialog = await screen.findByRole("dialog", { name: "Review repository" });
	await expectSettledVisible(dialog);
	return within(dialog);
};

/** Nothing starts without a repository and a budget, and the form says what the budget limits. */
export const Default = meta.story({
	play: async ({ args, userEvent }) => {
		const dialog = await openDialog();
		await userEvent.click(dialog.getByRole("button", { name: "Review repository" }));
		await expect(dialog.getByText("Choose a repository.")).toBeVisible();
		await expect(dialog.getByText(/^Enter an amount in US dollars/u)).toBeVisible();
		await expect(args.onSubmit).not.toHaveBeenCalled();

		await userEvent.click(dialog.getByRole("combobox", { name: /^Repository/u }));
		await userEvent.click(await screen.findByRole("option", { name: "ls1intum/artemis" }));
		await expect(args.onChoose).toHaveBeenCalledWith("301");
		await userEvent.type(dialog.getByRole("textbox", { name: "Budget (USD)" }), "12.50");
		await expect(
			dialog.getByText(
				"The review stops when it has spent $12.50. Its report keeps what it recorded until then.",
			),
		).toBeVisible();
		await userEvent.click(dialog.getByRole("button", { name: "Review repository" }));
		await expect(args.onSubmit).toHaveBeenCalledOnce();
		await expect(args.onSubmit).toHaveBeenCalledWith({
			repositoryItemId: "301",
			budgetUsd: "12.50",
		});
	},
});

export const Loading = meta.story({
	args: { repositories: { status: "loading" } },
	play: async () => {
		const dialog = await openDialog();
		await expect(dialog.getByText("Loading repositories…")).toBeVisible();
		await expect(dialog.getByRole("button", { name: "Review repository" })).toBeDisabled();
	},
});

export const NoRepositories = meta.story({
	args: { repositories: { status: "ready", options: [] } },
	play: async () => {
		const dialog = await openDialog();
		await expect(dialog.getByRole("link", { name: "Integrations" })).toBeVisible();
		await expect(dialog.getByRole("button", { name: "Review repository" })).toBeDisabled();
	},
});

export const RepositoriesFailed = meta.story({
	args: {
		repositories: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() },
	},
	play: async () => {
		const dialog = await openDialog();
		await expect(dialog.getByText("We could not load repositories")).toBeVisible();
		await expect(dialog.getByRole("button", { name: "Retry" })).toBeEnabled();
	},
});

export const Requesting = meta.story({
	args: { pending: true },
	play: async ({ args, userEvent }) => {
		const dialog = await openDialog();
		await expect(dialog.getByRole("button", { name: "Requesting review…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await userEvent.keyboard("{Escape}");
		await expect(args.onClose).not.toHaveBeenCalled();
	},
});

export const Refused = meta.story({
	args: { error: "A repository review is already active in this workspace." },
	play: async () => {
		const dialog = await openDialog();
		await expect(dialog.getByText("We could not start the review")).toBeVisible();
		await expect(
			dialog.getByText("A repository review is already active in this workspace."),
		).toBeVisible();
	},
});

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
});

const previous = {
	createdAt: new Date(2026, 8, 15),
	files: 1234,
	status: "COMPLETE",
	cost: { priced: true, costUsd: "8.20", includesUpperBound: false },
} as const;

export const LoadingLastReview = meta.story({
	args: { chosen: "300", history: "loading" },
	play: async ({ args, userEvent }) => {
		const dialog = await openDialog();
		await expect(dialog.getByText(/^Loading the last review…/u)).toBeVisible();
		await userEvent.type(dialog.getByRole("textbox", { name: "Budget (USD)" }), "10");
		await userEvent.click(dialog.getByRole("button", { name: "Review repository" }));
		await expect(args.onSubmit).toHaveBeenCalledWith({ repositoryItemId: "300", budgetUsd: "10" });
	},
});

export const LastReviewFailedToLoad = meta.story({
	args: { chosen: "300", history: "error" },
	play: async () => {
		const dialog = await openDialog();
		await expect(dialog.getByText(/^We could not load the last review\./u)).toBeVisible();
		await expect(dialog.getByRole("button", { name: "Review repository" })).toBeEnabled();
	},
});

export const NoEarlierReview = meta.story({
	args: { chosen: "300", history: null },
	play: async () => {
		const dialog = await openDialog();
		await expect(dialog.getByText("No review of this repository has ended yet.")).toBeVisible();
		await expect(
			dialog.getByText("The file count is known only after the review starts."),
		).toBeVisible();
	},
});

export const Reviewed = meta.story({
	args: { chosen: "300", history: previous },
	play: async () => {
		const dialog = await openDialog();
		await expect(
			dialog.getByText(/15 September 2026 · 1,234 files listed · Cost: \$8\.20\.$/u),
		).toBeVisible();
		await expect(dialog.getByText(/^A new review reads all matching files again/u)).toBeVisible();
	},
});

export const IncompleteReview = meta.story({
	args: {
		chosen: "300",
		history: {
			...previous,
			status: "PARTIAL",
			cost: { ...previous.cost, includesUpperBound: true },
		},
	},
	play: async () => {
		const dialog = await openDialog();
		await expect(dialog.getByText(/Cost: up to \$8\.20\.$/u)).toBeVisible();
		await expect(
			dialog.getByText(/^Some files may lack results for one or more practices\. A new review/u),
		).toBeVisible();
	},
});

export const UnknownCost = meta.story({
	args: {
		chosen: "300",
		history: { ...previous, cost: { priced: false, costUsd: null, includesUpperBound: false } },
	},
	play: async () => {
		const dialog = await openDialog();
		await expect(dialog.getByText(/Cost: not known, some usage has no price/u)).toBeVisible();
	},
});

export const MissingCountsAndUsage = meta.story({
	args: { chosen: "300", history: { ...previous, status: "FAILED", files: null, cost: null } },
	play: async () => {
		const dialog = await openDialog();
		await expect(
			dialog.getByText(/File count unknown · Cost: no usage recorded\.$/u),
		).toBeVisible();
		await expect(
			dialog.getByText(/^Some files may lack results for one or more practices\. A new review/u),
		).toBeVisible();
	},
});
