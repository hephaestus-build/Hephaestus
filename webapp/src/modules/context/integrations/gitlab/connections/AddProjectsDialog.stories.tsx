import { expect, fn, screen, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { renderDialog } from "@/stories/DialogExample";
import { expectSettledVisible } from "@/stories/overlay";
import { pending } from "@/test/async";

import { AddProjectsDialog } from "./AddProjectsDialog";

const meta = preview.meta({
	component: AddProjectsDialog,
	render: renderDialog(AddProjectsDialog),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		open: true,
		candidates: {
			status: "ready",
			items: [
				{ nativeId: "31", name: "acme/api" },
				{ nativeId: "32", name: "acme/web" },
			],
		},
		onOpenChange: fn(),
		onInclude: fn(async (nativeIds: readonly string[]) =>
			nativeIds.map((nativeId) => ({ nativeId })),
		),
	},
});

export const Default = meta.story({
	play: async ({ args, userEvent }) => {
		const dialog = within(await screen.findByRole("dialog"));
		await expectSettledVisible(dialog.getByRole("option", { name: "acme/api" }));
		await expect(dialog.getByRole("button", { name: "Add projects" })).toBeDisabled();
		await userEvent.click(dialog.getByRole("option", { name: "acme/api" }));
		await userEvent.type(dialog.getByRole("searchbox"), "web");
		await expect(dialog.getByText(/1 selected outside this search/u)).toBeVisible();
		await userEvent.click(dialog.getByRole("option", { name: "acme/web" }));
		await userEvent.click(dialog.getByRole("button", { name: "Add 2 projects" }));
		await expect(args.onInclude).toHaveBeenCalledWith(["31", "32"]);
		await expect(args.onOpenChange).toHaveBeenCalledWith(false);
	},
});

export const Loading = meta.story({ args: { candidates: { status: "loading" } } });

const failed = {
	status: "error",
	error: { status: 503, title: "Service Unavailable" },
	pending: false,
	onRetry: fn(),
} as const;
export const LoadFailed = meta.story({
	args: { candidates: failed },
	play: async ({ userEvent, args }) => {
		const dialog = within(await screen.findByRole("dialog"));
		await expectSettledVisible(dialog.getByText("Couldn’t load projects from GitLab"));
		await userEvent.click(dialog.getByRole("button", { name: "Retry" }));
		await expect(
			args.candidates.status === "error" && args.candidates.onRetry,
		).toHaveBeenCalledOnce();
	},
});
export const Retrying = meta.story({ args: { candidates: { ...failed, pending: true } } });

export const NothingToAdd = meta.story({
	args: { candidates: { status: "ready", items: [] } },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expectSettledVisible(dialog.getByText("No projects to add"));
	},
});

export const NoMatches = meta.story({
	play: async ({ userEvent }) => {
		const dialog = within(await screen.findByRole("dialog"));
		await userEvent.type(dialog.getByRole("searchbox"), "handbook");
		await expectSettledVisible(dialog.getByText("No matching projects"));
	},
});

export const Adding = meta.story({
	args: { onInclude: fn(async () => pending()) },
	play: async ({ userEvent, args }) => {
		const dialog = within(await screen.findByRole("dialog"));
		await userEvent.click(dialog.getByRole("option", { name: "acme/api" }));
		await userEvent.click(dialog.getByRole("button", { name: "Add 1 project" }));
		await expect(args.onInclude).toHaveBeenCalledWith(["31"]);
		await expect(dialog.getByRole("button", { name: "Cancel" })).toBeDisabled();
	},
});

export const Refused = meta.story({
	args: {
		onInclude: fn(async () => [
			{ nativeId: "31", refusal: "The token cannot read this project." },
			{ nativeId: "32" },
		]),
	},
	play: async ({ userEvent, args }) => {
		const dialog = within(await screen.findByRole("dialog"));
		await userEvent.click(dialog.getByRole("option", { name: "acme/api" }));
		await userEvent.click(dialog.getByRole("option", { name: "acme/web" }));
		await userEvent.click(dialog.getByRole("button", { name: "Add 2 projects" }));
		await expect(args.onInclude).toHaveBeenCalledWith(["31", "32"]);
		await expectSettledVisible(
			await dialog.findByText("acme/api: The token cannot read this project."),
		);
		await expect(dialog.getByRole("button", { name: "Add 1 project" })).toBeEnabled();
	},
});

export const AddFailed = meta.story({
	args: {
		onInclude: fn(async () => {
			throw Object.assign(new Error("Service unavailable"), {
				status: 503,
				detail: "GitLab did not answer.",
			});
		}),
	},
	play: async ({ userEvent, args }) => {
		const dialog = within(await screen.findByRole("dialog"));
		await userEvent.click(dialog.getByRole("option", { name: "acme/api" }));
		await userEvent.click(dialog.getByRole("button", { name: "Add 1 project" }));
		await expect(args.onInclude).toHaveBeenCalledWith(["31"]);
		await expectSettledVisible(await dialog.findByText("GitLab did not answer."));
		await expect(dialog.getByRole("button", { name: "Add 1 project" })).toBeEnabled();
	},
});
