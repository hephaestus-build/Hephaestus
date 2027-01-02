import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, minutesBefore } from "@/stories/story-clock";

import { type ConnectionEntry, WorkspaceConnectionEntries } from "./WorkspaceConnectionEntries";

function entry(path: string, changes: Partial<ConnectionEntry> = {}): ConnectionEntry {
	return {
		nativeId: path,
		name: path.split("/").at(-1) ?? path,
		path,
		url: `https://gitlab.example.com/${path}`,
		state: "reading",
		updatedAt: minutesBefore(6),
		can: ["pause"],
		...changes,
	};
}

const api = entry("acme/platform/api", { historySince: new Date(2024, 2, 3) });
const web = entry("acme/platform/web", {
	state: "importing",
	progress: 40,
	updatedAt: undefined,
});
const docs = entry("acme/platform/docs", { state: "paused", can: ["resume", "end"] });
const legacy = entry("acme/platform/legacy", {
	state: "failed",
	reason: "GitLab refused the token for this project.",
	updatedAt: daysBefore(3),
	can: ["pause"],
});

const ENDING = {
	removes: [
		"merge requests",
		"issues",
		"practice results and feedback about this work",
		"answers in people’s conversations that can repeat this work",
	],
	keeps: [
		"The work stays in GitLab.",
		"Comments that Hephaestus already wrote stay in GitLab, and Hephaestus can’t remove them later.",
		"To delete nothing, leave the project paused.",
	],
	undo: "If you add it again later, the practice results, feedback and answers do not come back.",
};

/**
 * What one connection reads. The level of a connection shows it for repositories, projects,
 * channels and collections alike, with the tool's own noun.
 */
const meta = preview.meta({
	component: WorkspaceConnectionEntries,
	parameters: { layout: "padded" },
	args: {
		noun: { one: "project", many: "projects" },
		tool: "GitLab",
		state: { status: "ready" },
		entries: [api, web, docs, legacy],
		add: (
			<Button variant="outline" size="sm">
				Add projects
			</Button>
		),
		onPause: fn(),
		onResume: fn(),
		onEndingChange: fn(),
		onEnd: fn(),
	},
});

/** Each state a entry can have, and the steps that the server allows for it. */
export const Default = meta.story({
	play: async ({ canvas, args }) => {
		const region = within(canvas.getByRole("region", { name: "Projects" }));
		await expect(region.getAllByRole("listitem")).toHaveLength(4);
		await expect(region.getByText("GitLab refused the token for this project.")).toBeVisible();
		await expect(
			region.getByRole("progressbar", { name: "Import of acme/platform/web" }),
		).toBeVisible();
		await expect(region.queryByRole("searchbox")).toBeNull();
		const rows = region.getAllByRole("listitem");
		await expect(rows[0]).toHaveTextContent(/Last synced .+ · History since 3 March 2024/u);
		await expect(rows[2]).not.toHaveTextContent("History since");
		await userEvent.click(region.getByRole("button", { name: "Pause acme/platform/api" }));
		await expect(args.onPause).toHaveBeenCalledWith(api);
		await userEvent.click(region.getByRole("button", { name: "Resume acme/platform/docs" }));
		await expect(args.onResume).toHaveBeenCalledWith(docs);
		await userEvent.click(region.getByRole("button", { name: "Remove… acme/platform/docs" }));
		await expect(args.onEndingChange).toHaveBeenCalledWith(docs);
	},
});

/** GitLab can include each new project of the group by itself. */
export const NewOnesIncluded = meta.story({
	args: { newEntries: { included: true, pending: false, onChange: fn() } },
	play: async ({ canvas, args }) => {
		const toggle = canvas.getByRole("switch", { name: "Include new projects" });
		await expect(toggle).toBeChecked();
		await userEvent.click(toggle);
		await expect(args.newEntries?.onChange).toHaveBeenCalledWith(false);
	},
});

/** A GitHub installation chooses its repositories in GitHub, so nothing is added or removed here. */
export const ChosenInTheTool = meta.story({
	args: {
		noun: { one: "repository", many: "repositories" },
		tool: "GitHub",
		chosenInTool: { manageUrl: "https://github.com/settings/installations/42" },
		entries: [
			entry("acme/api", { url: "https://github.com/acme/api", can: [] }),
			entry("acme/web", { url: "https://github.com/acme/web", can: [] }),
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /^Manage in GitHub/u })).toHaveAttribute(
			"href",
			"https://github.com/settings/installations/42",
		);
		await expect(canvas.queryByRole("button", { name: /^(?:Pause|Resume|Remove)/u })).toBeNull();
	},
});

/** Two connections read one repository. Only one of them writes its reviews, and an admin can move that. */
export const ReviewedElsewhere = meta.story({
	args: {
		noun: { one: "repository", many: "repositories" },
		entries: [
			entry("acme/api", {
				reason: "Another connection reviews the work in this repository.",
				can: ["act", "end"],
			}),
		],
		onAct: fn(),
	},
	play: async ({ canvas, args }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Review from this connection acme/api" }),
		);
		await expect(args.onAct).toHaveBeenCalled();
	},
});

/** A channel waits for its activation, and keeps a history of its consent. */
export const Channels = meta.story({
	args: {
		noun: { one: "channel", many: "channels" },
		tool: "Slack",
		entries: [
			entry("#announcements", {
				path: undefined,
				name: "#announcements",
				url: undefined,
				state: "waiting",
				note: { text: "Not activated" },
				updatedAt: undefined,
				can: ["activate", "end"],
			}),
			entry("#standup", {
				path: undefined,
				name: "#standup",
				url: undefined,
				note: { text: "Couldn’t post notice", destructive: true },
				can: ["pause", "end"],
			}),
		],
		onActivate: fn(),
		onViewHistory: fn(),
	},
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Activate… #announcements" }));
		await expect(args.onActivate).toHaveBeenCalled();
		await userEvent.click(canvas.getByRole("button", { name: "History #standup" }));
		await expect(args.onViewHistory).toHaveBeenCalled();
		await expect(canvas.getByText("Couldn’t post notice")).toBeVisible();
	},
});

/** From eight entries on, a search narrows the list. */
export const ManyEntries = meta.story({
	args: {
		entries: Array.from({ length: 24 }, (_, index) => entry(`acme/platform/service-${index + 1}`)),
	},
	play: async ({ canvas }) => {
		const search = canvas.getByRole("searchbox", { name: "Search projects" });
		await userEvent.type(search, "service-12");
		await expect(canvas.getAllByRole("listitem")).toHaveLength(1);
		await userEvent.clear(search);
		await userEvent.type(search, "nothing");
		await expect(canvas.getByRole("status")).toHaveTextContent("No matching projects");
	},
});

export const Empty = meta.story({
	args: { entries: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No projects yet")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Add projects" })).toBeVisible();
	},
});

/** A new installation that has no repository yet: the choice is made in GitHub. */
export const EmptyChosenInTheTool = meta.story({
	args: {
		noun: { one: "repository", many: "repositories" },
		tool: "GitHub",
		chosenInTool: { manageUrl: "https://github.com/settings/installations/42" },
		entries: [],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Choose the repositories in GitHub.")).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" }, entries: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("listitem")).toBeNull();
	},
});

export const LoadFailed = meta.story({
	args: {
		state: { status: "error", error: new Error("503"), pending: false, onRetry: fn() },
		entries: [],
	},
	play: async ({ canvas, args }) => {
		await expect(canvas.getByText("Couldn’t load the projects")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.state.status === "error" && args.state.onRetry).toHaveBeenCalled();
	},
});

/** An outage after the list was read: the rows stay, and the page says that they can be old. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			status: "ready",
			refreshFailure: { error: new Error("503"), pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Couldn’t refresh projects")).toBeVisible();
		await expect(canvas.getAllByRole("listitem")).toHaveLength(4);
	},
});

/** One pause is in flight. */
export const Pausing = meta.story({
	args: { pendingId: api.nativeId },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Pause acme/platform/api" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** Before a removal, the server names what goes and what stays. */
export const RemovalDialog = meta.story({
	args: { ending: { nativeId: docs.nativeId, state: { status: "ready", ...ENDING } } },
	play: async ({ args }) => {
		const dialog = within(
			await screen.findByRole("alertdialog", { name: "Remove acme/platform/docs?" }),
		);
		await expect(dialog.getByText("Merge requests")).toBeVisible();
		await expect(dialog.getByText(ENDING.undo)).toBeVisible();
		await userEvent.click(dialog.getByRole("button", { name: "Remove" }));
		await expect(args.onEnd).toHaveBeenCalledWith(docs);
	},
});

/** The dialog is open before its facts arrive. Remove waits for them. */
export const RemovalDialogLoading = meta.story({
	args: { ending: { nativeId: docs.nativeId, state: { status: "loading" } } },
	play: async () => {
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(dialog.getByRole("button", { name: "Remove" })).toBeDisabled();
		await expect(dialog.getByRole("button", { name: "Cancel" })).toBeEnabled();
	},
});

export const RemovalDialogLoadFailed = meta.story({
	args: {
		ending: {
			nativeId: docs.nativeId,
			state: { status: "error", error: new Error("503"), pending: false, onRetry: fn() },
		},
	},
	play: async () => {
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(dialog.getByText("Couldn’t load the list of data to delete")).toBeVisible();
		await expect(dialog.getByRole("button", { name: "Remove" })).toBeDisabled();
	},
});

/** The removal is in flight: the dialog stays, and neither button answers. */
export const Removing = meta.story({
	args: {
		pendingId: docs.nativeId,
		ending: { nativeId: docs.nativeId, state: { status: "ready", ...ENDING } },
	},
	play: async () => {
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(dialog.getByRole("button", { name: "Removing…" })).toBeVisible();
		await expect(dialog.getByRole("button", { name: "Cancel" })).toBeDisabled();
	},
});

/**
 * On a phone, the two actions of a paused project stand below its text. One action stays beside
 * the text, so the button does not move when its spinner starts.
 */
export const TwoActionsOnAPhone = meta.story({
	args: { pendingId: api.nativeId },
	globals: { viewport: { value: "mobile" } },
	play: async ({ canvas }) => {
		const [ofApi, ofDocs] = canvas.getAllByText(/^Last synced/u);
		await expect(
			canvas.getByRole("button", { name: "Resume acme/platform/docs" }).getBoundingClientRect().top,
		).toBeGreaterThanOrEqual(ofDocs?.getBoundingClientRect().bottom ?? Infinity);
		const pause = canvas.getByRole("button", { name: "Pause acme/platform/api" });
		await waitFor(async () => expect(pause.querySelector('[data-slot="spinner"]')).not.toBeNull(), {
			timeout: 3000,
		});
		await expect(pause.getBoundingClientRect().top).toBeLessThan(
			ofApi?.getBoundingClientRect().bottom ?? 0,
		);
	},
});

/** Slack channels on a phone. */
export const OnAPhone = meta.story({
	args: {
		noun: { one: "channel", many: "channels" },
		tool: "Slack",
		entries: [
			entry("#team-platform", { path: undefined, name: "#team-platform", url: undefined }),
			entry("#a-long-channel-name-for-the-research-group-of-the-platform-team", {
				path: undefined,
				name: "#a-long-channel-name-for-the-research-group-of-the-platform-team",
				url: undefined,
				state: "waiting",
				reason: "Waiting for a channel member to allow reading.",
				updatedAt: undefined,
				can: ["end"],
			}),
		],
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const ConfirmNewProjects = meta.story({
	args: {
		newEntries: {
			included: false,
			pending: false,
			onChange: fn(),
			confirm: {
				title: "Add new projects from the group?",
				description: "Members of the new projects join the workspace after the next sync.",
				action: "Add new projects",
			},
		},
	},
	play: async ({ canvas, args }) => {
		const toggle = canvas.getByRole("switch", { name: "Include new projects" });
		await userEvent.click(toggle);
		const dialog = within(
			await screen.findByRole("alertdialog", { name: "Add new projects from the group?" }),
		);
		await userEvent.click(dialog.getByRole("button", { name: "Cancel" }));
		await expect(args.newEntries?.onChange).not.toHaveBeenCalled();
		await expect(toggle).not.toBeChecked();
		await userEvent.click(toggle);
		await userEvent.click(await screen.findByRole("button", { name: "Add new projects" }));
		await expect(args.newEntries?.onChange).toHaveBeenCalledWith(true);
	},
});

export const SavingNewProjects = meta.story({
	args: { newEntries: { included: false, pending: true, onChange: fn() } },
});

export const RepositoryWithoutReadAccess = meta.story({
	args: {
		noun: { one: "repository", many: "repositories" },
		tool: "GitHub",
		add: undefined,
		entries: [{ name: "acme/api", nativeId: "3102", can: [] }],
	},
	play: async ({ canvas }) => {
		const row = canvas.getByRole("listitem");
		await expect(row).toHaveTextContent("acme/api");
		await expect(row).toHaveTextContent("3102");
		await expect(within(row).queryByRole("button")).toBeNull();
	},
});
