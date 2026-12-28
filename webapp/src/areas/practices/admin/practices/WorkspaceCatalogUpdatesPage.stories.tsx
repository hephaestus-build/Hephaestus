import type { StoryContext } from "@storybook/react-vite";
import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { releaseBase, releaseProposal } from "./fixtures";
import { WorkspaceCatalogUpdatesPage } from "./WorkspaceCatalogUpdatesPage";

// The comparison of one update is `PracticeReleaseReview.stories.tsx`; this file pins the page
// around it: its name and way back in every state, and the list of waiting updates.

const proposal = releaseProposal();
const renamed = { ...releaseBase, name: "Short commits" };
const second = releaseProposal({
	practiceSlug: "small-commits",
	etag: "second-offer",
	base: renamed,
	current: renamed,
	offered: { ...renamed, name: "Small commits" },
	fields: [
		{
			field: "NAME",
			changedLocally: false,
			suggestion: "OFFERED",
			offeredChanged: true,
			conflict: false,
		},
	],
});

const meta = preview.meta({
	component: WorkspaceCatalogUpdatesPage,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	tags: ["page"],
	args: {
		workspaceSlug: "acme",
		state: { status: "ready", proposals: [proposal, second] },
		pending: null,
		decision: { onAccept: fn(), onPreview: fn() },
		includeDeclined: false,
		onShowAgain: fn(),
		onDecline: fn(),
	},
});

/** Every state keeps the page's name, which its tab and the Practice setup button also carry. */
async function expectHeaderAndWayBack(canvas: StoryContext["canvas"]) {
	const title = canvas.getByRole("heading", { name: "Catalog updates", level: 1 });
	const back = canvas.getByRole("link", { name: "Back to workspace practices" });
	await expect(title).toBeVisible();
	await expect(back.getBoundingClientRect().bottom).toBeLessThanOrEqual(
		title.getBoundingClientRect().top,
	);
	await expect(back).toHaveAttribute("href", "/w/acme/practices?view=workspace");
}

export const Waiting = meta.story({
	play: async ({ canvas, args }) => {
		await expectHeaderAndWayBack(canvas);
		const list = within(canvas.getByRole("navigation", { name: "Catalog updates" }));
		const first = list.getByRole("radio", { name: /Explain the change/u, checked: true });
		await userEvent.click(first);
		await userEvent.keyboard("{ArrowDown}");
		const next = list.getByRole("radio", {
			name: /Small commits.*1 changed field/u,
			checked: true,
		});
		await expect(next).toHaveFocus();
		await expect(first).not.toBeChecked();
		await userEvent.click(canvas.getByRole("button", { name: "Decline this update" }));
		await expect(args.onDecline).toHaveBeenCalledWith(second);
	},
});

async function expectLockedUpdate(canvas: StoryContext["canvas"]) {
	for (const name of ["Accept selected fields", "Decline this update"]) {
		const button = canvas.getByRole("button", { name });
		await expect(button).toBeDisabled();
		await expect(button).not.toHaveAttribute("aria-busy", "true");
	}
	for (const choice of canvas.getAllByRole("radio")) {
		await expect(choice).toHaveAttribute("aria-disabled", "true");
	}
}

/** The inbox advances before the other practice reads finish. The next practice can have the same ETag. */
export const NextUpdateWhileSaving = meta.story({
	args: {
		state: { status: "ready", proposals: [{ ...second, etag: proposal.etag }] },
		pending: { action: "accept", practiceSlug: proposal.practiceSlug, etag: proposal.etag },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Small commits" })).toBeVisible();
		await expectLockedUpdate(canvas);
	},
});

/** A new proposal for the same practice must not inherit the previous revision's decision. */
export const NewRevisionWhileSaving = meta.story({
	args: {
		state: { status: "ready", proposals: [{ ...second, etag: "newer-offer" }] },
		pending: { action: "decline", practiceSlug: second.practiceSlug, etag: second.etag },
	},
	play: async ({ canvas }) => {
		await expectLockedUpdate(canvas);
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", proposals: [] } },
	play: async ({ canvas }) => {
		await expectHeaderAndWayBack(canvas);
		await expect(canvas.getByText("No updates to review")).toBeVisible();
		await expect(canvas.queryByRole("navigation", { name: "Catalog updates" })).toBeNull();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expectHeaderAndWayBack(canvas);
		await expect(canvas.queryByRole("navigation", { name: "Catalog updates" })).toBeNull();
		await expect(canvas.queryByText("No updates to review")).toBeNull();
	},
});

const retry = fn();

export const LoadFailed = meta.story({
	args: {
		state: {
			status: "error",
			pending: false,
			error: { status: 503, detail: "The catalog is not reachable right now." },
			onRetry: retry,
		},
	},
	play: async ({ canvas }) => {
		await expectHeaderAndWayBack(canvas);
		const alert = within(canvas.getByRole("alert"));
		await expect(alert.getByText("We could not load catalog updates")).toBeVisible();
		await userEvent.click(alert.getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});

export const AvailableAgain = meta.story({
	args: {
		state: { status: "ready", proposals: [releaseProposal({ pending: false })] },
		includeDeclined: true,
	},
	play: async ({ canvas, args }) => {
		await expect(canvas.getByText("Available again")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Decline this update" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Show pending updates" }));
		await expect(args.onShowAgain).toHaveBeenCalledWith(false);
	},
});

/** The picker keeps the selected change in view on a phone. */
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const trigger = canvas.getByRole("combobox", { name: "Update to review" });
		await userEvent.click(trigger);
		await userEvent.click(await screen.findByRole("option", { name: "Small commits" }));
		await expect(canvas.getByRole("heading", { name: "Small commits" })).toBeVisible();
		await expect(trigger).toHaveFocus();
		await expectNoPageOverflow();
	},
});
