import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { renderDialog } from "@/stories/DialogExample";

import { expectSettledVisible } from "@/stories/overlay";

import { definitionOf } from "@/mocks/fixtures/practice";

import { removedPackage } from "@/components/practice-vocabulary/practice-package-fixtures";
import { WorkspaceResetToCatalogDialog } from "./WorkspaceResetToCatalogDialog";

const current = definitionOf({ name: "Explain the change", criteria: "Our criteria" });
const offered = { ...current, criteria: "New catalog criteria", commentAtPlace: false };

const meta = preview.meta({
	component: WorkspaceResetToCatalogDialog,
	render: renderDialog(WorkspaceResetToCatalogDialog),
	parameters: { docs: isolatedDocs },
	args: {
		open: true,
		onOpenChange: fn(),
		name: "Explain the change",
		state: { status: "ready", comparison: { kind: "practice", current, offered } },
		pending: false,
		stale: false,
		onConfirm: fn(),
	},
});

export const PracticeDifferences = meta.story({
	play: async ({ args }) => {
		const dialog = await screen.findByRole("alertdialog", {
			name: "Reset “Explain the change” to the catalog?",
		});
		await expectSettledVisible(dialog);
		const changes = within(dialog).getByRole("group", { name: "What the reset changes" });
		await expect(within(changes).getByRole("heading", { name: "Review criteria" })).toBeVisible();
		await expect(within(changes).getByText("Our criteria")).toBeVisible();
		await expect(within(changes).getByText("New catalog criteria")).toBeVisible();
		await expect(
			within(changes).getByRole("heading", { name: "Comment at a place" }),
		).toBeVisible();
		await expect(within(changes).queryByRole("heading", { name: "Name" })).toBeNull();
		await expect(within(dialog).getByText(/saved as a new version/u)).toBeVisible();
		await userEvent.click(within(dialog).getByRole("button", { name: "Reset to catalog" }));
		await expect(args.onConfirm).toHaveBeenCalledOnce();
	},
});

export const GroupDifferences = meta.story({
	args: {
		name: "Review-ready work",
		state: {
			status: "ready",
			comparison: {
				kind: "group",
				current: { name: "Review-ready work", description: "Ours", icon: null, color: null },
				offered: {
					name: "Review-ready work",
					description: "Make each change easy to review.",
					icon: "Package",
					color: "sky",
				},
			},
		},
	},
	play: async () => {
		const dialog = await screen.findByRole("alertdialog");
		await expectSettledVisible(dialog);
		await expect(within(dialog).getByRole("heading", { name: "Description" })).toBeVisible();
		await expect(within(dialog).getByText("Make each change easy to review.")).toBeVisible();
		await expect(within(dialog).getByText(/practices stay where they are/u)).toBeVisible();
	},
});

export const OnlyThePackageDiffers = meta.story({
	args: {
		state: {
			status: "ready",
			comparison: { kind: "practice", current, offered: current, packageChanges: removedPackage },
		},
	},
	play: async () => {
		const dialog = await screen.findByRole("alertdialog");
		await expectSettledVisible(dialog);
		await expect(
			within(dialog).getByText("Resetting removes the workflow package from this practice"),
		).toBeVisible();
		await expect(within(dialog).getByText("workflow.ts")).toBeVisible();
		await expect(within(dialog).queryByText("Nothing differs from the catalog.")).toBeNull();
		await expect(within(dialog).getByRole("button", { name: "Reset to catalog" })).toBeEnabled();
	},
});

export const NoDifferences = meta.story({
	args: {
		state: { status: "ready", comparison: { kind: "practice", current, offered: current } },
	},
	play: async () => {
		const dialog = await screen.findByRole("alertdialog");
		await expectSettledVisible(dialog);
		await expect(within(dialog).getByText("Nothing differs from the catalog.")).toBeVisible();
		await expect(within(dialog).getByRole("button", { name: "Reset to catalog" })).toBeDisabled();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async () => {
		const dialog = await screen.findByRole("alertdialog");
		await expectSettledVisible(dialog);
		await expect(
			within(dialog).queryByRole("group", { name: "What the reset changes" }),
		).toBeNull();
		await expect(within(dialog).getByRole("button", { name: "Reset to catalog" })).toBeDisabled();
	},
});

export const LoadError = meta.story({
	args: { state: { status: "error", pending: false, error: new Error("down"), onRetry: fn() } },
	play: async () => {
		const dialog = await screen.findByRole("alertdialog");
		await expectSettledVisible(dialog);
		await expect(within(dialog).getByText("We could not load the catalog’s version")).toBeVisible();
		await expect(within(dialog).getByRole("button", { name: "Reset to catalog" })).toBeDisabled();
	},
});

export const Resetting = meta.story({
	args: { pending: true },
	play: async () => {
		const dialog = await screen.findByRole("alertdialog");
		await expectSettledVisible(dialog);
		await expect(within(dialog).getByRole("button", { name: "Resetting…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(within(dialog).getByRole("button", { name: "Keep yours" })).toBeDisabled();
	},
});

export const ChangedWhileOpen = meta.story({
	args: { stale: true },
	play: async () => {
		const dialog = await screen.findByRole("alertdialog");
		await expectSettledVisible(dialog);
		await expect(within(dialog).getByRole("alert")).toHaveTextContent(/Nothing was reset/u);
	},
});

export const WorkflowReset = meta.story({
	args: {
		state: {
			status: "ready",
			comparison: {
				kind: "practice",
				current,
				offered: current,
				workflow: { current: "Explain · Version 2", offered: "Standard" },
				needsExpectation: true,
				tag: "v3",
			},
		},
	},
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("alertdialog"));
		const reset = dialog.getByRole("button", { name: "Reset to catalog" });
		await expect(reset).toBeDisabled();
		await expect(dialog.getByRole("group", { name: "Workflow" })).toBeVisible();
		await userEvent.click(dialog.getByRole("radio", { name: "No" }));
		await userEvent.type(
			dialog.getByRole("textbox", { name: /Reason for/u }),
			"The catalog adds a rule.",
		);
		await userEvent.click(reset);
		await expect(args.onConfirm).toHaveBeenCalledWith({
			expectation: "NEW",
			reason: "The catalog adds a rule.",
		});
	},
});
