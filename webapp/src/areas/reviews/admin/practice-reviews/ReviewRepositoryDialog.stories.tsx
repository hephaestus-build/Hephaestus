import { expect, fn, screen, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";
import { exampleReference } from "@/stories/integrations/test-data";

import { expectSettledVisible } from "@/stories/overlay";

import { ReviewRepositoryDialog } from "./ReviewRepositoryDialog";

const meta = preview.meta({
	parameters: { docs: isolatedDocs },
	component: ReviewRepositoryDialog,
	render: (args) => (
		<DialogExample initialOpen={args.open} onClose={args.onClose}>
			{({ open, onClose }) => <ReviewRepositoryDialog {...args} open={open} onClose={onClose} />}
		</DialogExample>
	),
	args: {
		workspaceSlug: "aet",
		open: true,
		repositories: {
			status: "ready",
			options: [
				{
					itemId: "300",
					reference: exampleReference({
						id: "300",
						provider: "GITHUB",
						kind: "scm.repository",
						path: "ls1intum/hephaestus",
					}),
				},
				{
					itemId: "301",
					reference: exampleReference({
						id: "301",
						provider: "GITLAB",
						kind: "scm.repository",
						path: "ls1intum/artemis",
						host: "git.example.com",
					}),
				},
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

		const picker = dialog.getByRole("combobox", { name: /^Repository/u });
		await userEvent.click(picker);
		await userEvent.click(
			await screen.findByRole("option", { name: /ls1intum\/artemis.*git\.example\.com/u }),
		);
		await expect(within(picker).getByText("git.example.com")).toBeVisible();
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

export const RepositoriesUnavailable = meta.story({
	args: {
		repositories: {
			status: "ready",
			options: [{ itemId: "300", reference: { availability: "UNAVAILABLE" } }],
		},
	},
	play: async () => {
		const dialog = await openDialog();
		await expect(
			dialog.getByText("No monitored repository is available for review."),
		).toBeVisible();
		await expect(dialog.getByRole("button", { name: "Review repository" })).toBeDisabled();
		await expect(dialog.queryByRole("link", { name: "Integrations" })).toBeNull();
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
