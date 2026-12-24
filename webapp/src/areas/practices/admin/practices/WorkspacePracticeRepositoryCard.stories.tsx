import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { PracticeRepositorySync } from "@/api/types.gen";
import { expectSettledVisible } from "@/stories/overlay";
import { expectNoOverflowingElement } from "@/stories/reflow";
import { hoursBefore } from "@/stories/story-clock";
import { expectGenuinelyDisabled } from "@/test/controls";

import { WorkspacePracticeRepositoryCard } from "./WorkspacePracticeRepositoryCard";

const repository = {
	repositoryItemId: "7",
	nameWithOwner: "acme/practices",
	defaultBranch: "main",
	directory: ".hephaestus/practices",
};

const setting = {
	repositories: {
		status: "ready" as const,
		options: [
			{ itemId: "7", name: "acme/practices" },
			{ itemId: "8", name: "acme/handbook" },
		],
	},
	onOpen: fn(),
	onCancel: fn(),
	onSave: fn(),
	onUnset: fn(),
};

const sync = {
	onSync: fn(),
	practiceSlugs: new Set([
		"explain-the-change",
		"small-commits",
		"name-the-risk",
		"link-the-issue",
		"review-the-tests",
		"keep-a-changelog",
		"split-large-changes",
	]),
};

const COMMIT = "4f2a9c1e8b7d6a5f4e3d2c1b0a9f8e7d6c5b4a39";

/** One folder of each status, so the report shows every one, and one status from a newer server. */
const mixedReport: PracticeRepositorySync = {
	commit: COMMIT,
	syncedAt: hoursBefore(2),
	problems: [],
	practices: [
		{ slug: "explain-the-change", status: "CREATED", problems: [], untried: true },
		{ slug: "small-commits", status: "TAKEN_OVER", problems: [], untried: false },
		{ slug: "name-the-risk", status: "UPDATED", problems: [], untried: true },
		{ slug: "link-the-issue", status: "UNCHANGED", problems: [], untried: false },
		{ slug: "review-the-tests", status: "EDITED_IN_HEPHAESTUS", problems: [], untried: false },
		{
			slug: "describe-the-ui",
			status: "INVALID",
			problems: [
				{
					file: "practice.md",
					line: 3,
					column: 7,
					code: "KEY_MISSING",
					message: "Name a kind of work.",
				},
				{ file: "notes.txt", code: "UNKNOWN_FILE", message: "Remove this file." },
			],
			untried: false,
		},
		{ slug: "keep-a-changelog", status: "RETIRED", problems: [], untried: false },
		{
			slug: "split-large-changes",
			status: "RETIRE_REFUSED",
			problems: [
				{
					file: "practice.md",
					code: "DEFINITION_INVALID",
					message:
						"The folder is gone, but the current version cannot be retired: it reads a source that no longer exists. Restore the folder, or choose Edit in Hephaestus.",
				},
			],
			untried: false,
		},
		{ slug: "pair-on-hard-parts", status: "CHANGED_DURING_SYNC", problems: [], untried: false },
		{ slug: "future-practice", status: "MERGED_LATER", problems: [], untried: false },
	],
};

const meta = preview.meta({
	component: WorkspacePracticeRepositoryCard,
	tags: ["autodocs"],
	args: { workspaceSlug: "acme", state: { status: "set", repository }, setting, sync },
	argTypes: {
		state: { control: false },
		setting: { control: false },
		sync: { control: false },
	},
});

/** Anyone who can merge into the default branch changes what reviews judge, so the card says so. */
export const RepositorySet = meta.story({
	play: async ({ args, canvas }) => {
		const card = canvas.getByRole("region", { name: "Practice repository" });
		await expect(card).toHaveTextContent(/Repository\s*acme\/practices/u);
		await expect(card).toHaveTextContent(/Default branch\s*main/u);
		await expect(card).toHaveTextContent(/Directory\s*\.hephaestus\/practices/u);
		await expect(card).toHaveTextContent(
			"Anyone who can merge into main changes what reviews judge. Protect that branch: require a review before a merge.",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Change" }));
		await expect(args.setting.onOpen).toHaveBeenCalledWith("change");
		await userEvent.click(canvas.getByRole("button", { name: "Unset" }));
		await expect(args.setting.onOpen).toHaveBeenCalledWith("unset");
	},
});

/** A repository that nothing has synced yet says so, and Sync now reads it. */
export const NeverSynced = meta.story({
	play: async ({ args, canvas }) => {
		const card = canvas.getByRole("region", { name: "Practice repository" });
		await expect(card).toHaveTextContent(/Last sync\s*Not synced yet/u);
		await expect(canvas.queryByRole("button", { name: "Report by folder" })).toBeNull();
		const syncNow = canvas.getByRole("button", { name: "Sync now" });
		await expect(syncNow).toHaveAttribute(
			"data-agent-confirm",
			"Applies the practice folders on the default branch to this workspace's practices.",
		);
		await userEvent.click(syncNow);
		await expect(args.sync.onSync).toHaveBeenCalledTimes(1);
	},
});

/**
 * The summary counts each status in the registry's words. The report lists each folder under its
 * status, which it explains once, with each problem of a folder that changed nothing.
 */
export const Synced = meta.story({
	args: { state: { status: "set", repository: { ...repository, lastSync: mixedReport } } },
	play: async ({ canvas }) => {
		const card = canvas.getByRole("region", { name: "Practice repository" });
		// The tooltip's exact local time is in the text between the two.
		await expect(card).toHaveTextContent(/Last sync\s*about 2 hours ago.*, at commit 4f2a9c1/u);
		await expect(
			canvas.getByText(
				"1 created, 1 taken over, 1 updated, 1 unchanged, 1 edited in Hephaestus, 1 invalid, 1 retired, 1 not retired, 1 changed during sync and 1 with another status. 2 in use without a trial.",
			),
		).toBeVisible();
		const toggle = canvas.getByRole("button", { name: "Report by folder" });
		await expect(toggle).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(toggle);
		await expect(toggle).toHaveAttribute("aria-expanded", "true");

		const statuses = canvas
			.getAllByRole("heading", { level: 3 })
			.map((heading) => heading.textContent);
		await expect(statuses).toStrictEqual([
			"Created 1",
			"Taken over 1",
			"Updated 1",
			"Unchanged 1",
			"Edited in Hephaestus 1",
			"Invalid 1",
			"Retired 1",
			"Not retired 1",
			"Changed during sync 1",
			"Unknown 1",
		]);
		// Each status explains itself once, under its heading.
		await expect(canvas.getByText(/starts with feedback mode Off/u)).toBeVisible();
		// Only the created and the updated practice have a version that no trial ran.
		const untried = canvas
			.getAllByText("In use without a trial")
			.map((badge) => badge.closest("li")?.querySelector("code")?.textContent);
		await expect(untried).toStrictEqual(["explain-the-change", "name-the-risk"]);
		// A practice of the workspace opens its level; a folder that became none is plain text.
		await expect(canvas.getByRole("link", { name: "explain-the-change" })).toHaveAttribute(
			"href",
			expect.stringContaining("detail=practice:explain-the-change"),
		);
		await expect(canvas.queryByRole("link", { name: "describe-the-ui" })).toBeNull();
		const problems = within(
			canvas.getByRole("list", { name: "Problems in describe-the-ui" }),
		).getAllByRole("listitem");
		await expect(problems.map((problem) => problem.textContent)).toStrictEqual([
			"practice.md, line 3, column 7: Name a kind of work.",
			"notes.txt: Remove this file.",
		]);
		await expect(
			canvas.getByRole("list", { name: "Problems in split-large-changes" }),
		).toHaveTextContent(/cannot be retired/u);
		// A status from a newer server is listed with no meaning claimed for it.
		await expect(canvas.getByRole("heading", { name: "Unknown 1" })).toBeVisible();
		await expect(canvas.getByText(/does not recognize this value/u)).toBeVisible();
		await expect(canvas.getByText("future-practice")).toBeVisible();
	},
});

/** A directory with no practice folder, such as one that holds only a README, says so. */
export const SyncFoundNoFolders = meta.story({
	args: {
		state: {
			status: "set",
			repository: {
				...repository,
				lastSync: { commit: COMMIT, syncedAt: hoursBefore(2), practices: [], problems: [] },
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("The directory held no practice folders at that commit."),
		).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Report by folder" })).toBeNull();
		await expect(canvas.queryByRole("note")).toBeNull();
	},
});

/** A directory that cannot be read means that nothing changed, so that problem stands out alone. */
export const SyncChangedNothing = meta.story({
	args: {
		state: {
			status: "set",
			repository: {
				...repository,
				lastSync: {
					commit: COMMIT,
					syncedAt: hoursBefore(2),
					practices: [],
					problems: [
						{
							file: ".hephaestus/practices",
							code: "DIRECTORY_MISSING",
							message:
								"The default branch has no directory .hephaestus/practices. Commit the practice folders there, or change the directory.",
						},
					],
				},
			},
		},
	},
	play: async ({ canvas }) => {
		const note = canvas.getByRole("note");
		await expect(note).toHaveTextContent("The last sync changed nothing");
		await expect(
			within(note).getByRole("list", { name: "Problems in the directory" }),
		).toHaveTextContent(
			".hephaestus/practices: The default branch has no directory .hephaestus/practices.",
		);
		await expect(canvas.queryByRole("button", { name: "Report by folder" })).toBeNull();
	},
});

/** The sync runs on the card, which stays usable meanwhile. */
export const Syncing = meta.story({
	args: { sync: { ...sync, request: { phase: "pending" } } },
	play: async ({ args, canvas }) => {
		const syncing = canvas.getByRole("button", { name: "Syncing…" });
		await expect(syncing).toHaveAttribute("aria-disabled", "true");
		await userEvent.click(syncing);
		await expect(args.sync.onSync).not.toHaveBeenCalled();
		await expect(canvas.getByRole("button", { name: "Change" })).toBeEnabled();
		await expect(canvas.getByRole("button", { name: "Unset" })).toBeEnabled();
	},
});

/** A refusal stays on the card in the server's words until the next sync. */
export const SyncRefused = meta.story({
	args: {
		state: { status: "set", repository: { ...repository, lastSync: mixedReport } },
		sync: {
			...sync,
			request: {
				phase: "refused",
				reason: "Another sync finished while the folders were read. Sync again.",
			},
		},
	},
	play: async ({ args, canvas }) => {
		const alert = canvas.getByRole("alert");
		await expect(alert).toHaveTextContent("We could not sync the practice repository");
		await expect(alert).toHaveTextContent(
			"Another sync finished while the folders were read. Sync again.",
		);
		// The last report stays, since the refused sync changed nothing.
		await expect(canvas.getByRole("button", { name: "Report by folder" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Sync now" }));
		await expect(args.sync.onSync).toHaveBeenCalledTimes(1);
	},
});

/** Without a usable answer, the sync can have run, so the card does not call it refused. */
export const SyncOutcomeUnknown = meta.story({
	args: { sync: { ...sync, request: { phase: "unknown" } } },
	play: async ({ args, canvas }) => {
		const alert = canvas.getByRole("alert");
		await expect(alert).toHaveTextContent("We do not know if the sync ran");
		await expect(alert).toHaveTextContent("Check Last sync, or sync again");
		await userEvent.click(canvas.getByRole("button", { name: "Sync now" }));
		await expect(args.sync.onSync).toHaveBeenCalledTimes(1);
	},
});

/** A repository that the workspace stopped monitoring has no name, and a new one no branch yet. */
export const NoLongerMonitored = meta.story({
	args: {
		state: {
			status: "set",
			repository: { repositoryItemId: "7", directory: ".hephaestus/practices" },
		},
	},
	play: async ({ canvas }) => {
		const card = canvas.getByRole("region", { name: "Practice repository" });
		await expect(card).toHaveTextContent(/a repository that the workspace no longer monitors/u);
		await expect(card).toHaveTextContent(/Default branch\s*Not known yet/u);
		await expect(card).toHaveTextContent(/Anyone who can merge into its default branch/u);
	},
});

/** A workspace that never uses it sees one quiet row. */
export const NotSet = meta.story({
	args: { state: { status: "empty" } },
	play: async ({ args, canvas }) => {
		const card = canvas.getByRole("region", { name: "Practice repository" });
		await expect(card).toHaveTextContent(/Practice repository\s*Not set/u);
		await expect(
			within(card).getByRole("link", { name: /Keep practices in a repository/u }),
		).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Unset" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Set practice repository" }));
		await expect(args.setting.onOpen).toHaveBeenCalledWith("set");
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Practice repository" })).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

export const FailedToLoad = meta.story({
	args: {
		state: {
			pending: false,
			status: "error",
			error: { status: 503, title: "Service Unavailable" },
			onRetry: fn(),
		},
	},
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText("We could not load the practice repository")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		const { state } = args;
		await expect(state.status === "error" && state.onRetry).toHaveBeenCalledTimes(1);
	},
});

/** Setting one sends the chosen repository and, only when the reader names one, the directory. */
export const Setting = meta.story({
	args: {
		state: { status: "empty" },
		setting: { ...setting, request: { action: "set", phase: "confirming" } },
	},
	play: async ({ args }) => {
		const dialog = await screen.findByRole("dialog", { name: "Set practice repository" });
		await expectSettledVisible(dialog);
		await expect(within(dialog).getByText("Protect its default branch")).toBeVisible();
		// No setting is replaced, so nothing moves back to Hephaestus.
		await expect(within(dialog).queryByText(/move back/u)).toBeNull();
		await expect(
			within(dialog).getByRole("button", { name: "Set practice repository" }),
		).toHaveAttribute(
			"data-agent-confirm",
			"Sets the repository where this workspace's practices are edited.",
		);

		await userEvent.click(within(dialog).getByRole("button", { name: "Set practice repository" }));
		await expect(within(dialog).getByText("Choose a repository.")).toBeVisible();
		await expect(
			within(dialog).getByRole("combobox", { name: "Repository" }),
		).toHaveAccessibleDescription("Choose a repository.");
		await expect(args.setting.onSave).not.toHaveBeenCalled();

		await userEvent.click(within(dialog).getByRole("combobox", { name: "Repository" }));
		await userEvent.click(await screen.findByRole("option", { name: "acme/handbook" }));
		await userEvent.click(within(dialog).getByRole("button", { name: "Set practice repository" }));
		await expect(args.setting.onSave).toHaveBeenCalledTimes(1);
		await expect(args.setting.onSave).toHaveBeenCalledWith({ repositoryItemId: "8" });
	},
});

export const SettingADirectory = meta.story({
	args: Setting.input.args,
	play: async ({ args }) => {
		const dialog = await screen.findByRole("dialog", { name: "Set practice repository" });
		await expectSettledVisible(dialog);
		const directory = within(dialog).getByRole("textbox", { name: "Directory" });
		await expect(directory).toHaveAttribute("placeholder", ".hephaestus/practices");
		await userEvent.click(within(dialog).getByRole("combobox", { name: "Repository" }));
		await userEvent.click(await screen.findByRole("option", { name: "acme/practices" }));
		await userEvent.click(directory);
		await userEvent.paste("  practices  ");
		await userEvent.click(within(dialog).getByRole("button", { name: "Set practice repository" }));
		await expect(args.setting.onSave).toHaveBeenCalledWith({
			repositoryItemId: "7",
			directory: "practices",
		});
	},
});

/** Changing starts from the saved setting and says what a change does to practices edited there. */
export const Changing = meta.story({
	args: { setting: { ...setting, request: { action: "change", phase: "confirming" } } },
	play: async ({ args }) => {
		const dialog = await screen.findByRole("dialog", { name: "Change practice repository" });
		await expectSettledVisible(dialog);
		await expect(
			within(dialog).getByRole("button", { name: "Change practice repository" }),
		).toHaveAttribute(
			"data-agent-confirm",
			"Changes the repository where this workspace's practices are edited.",
		);
		await expect(within(dialog).getByRole("combobox", { name: "Repository" })).toHaveTextContent(
			"acme/practices",
		);
		await expect(within(dialog).getByRole("textbox", { name: "Directory" })).toHaveValue(
			".hephaestus/practices",
		);
		await expect(dialog).toHaveTextContent(
			/Every practice edited there becomes editable in Hephaestus again/u,
		);
		// The saved setting is not a change, and the unavailable button says so to a keyboard reader.
		const save = within(dialog).getByRole("button", { name: "Change practice repository" });
		await expect(save).toHaveAttribute("aria-disabled", "true");
		await expect(save).toHaveAccessibleDescription("Choose another repository or directory first.");
		await userEvent.click(save);
		await expect(args.setting.onSave).not.toHaveBeenCalled();

		await userEvent.click(within(dialog).getByRole("combobox", { name: "Repository" }));
		await userEvent.click(await screen.findByRole("option", { name: "acme/handbook" }));
		await userEvent.click(save);
		await expect(args.setting.onSave).toHaveBeenCalledWith({
			repositoryItemId: "8",
			directory: ".hephaestus/practices",
		});
	},
});

/** The server's rule for a directory is checked before sending, and marks the field. */
export const DirectoryNotValid = meta.story({
	args: Setting.input.args,
	play: async ({ args }) => {
		const dialog = await screen.findByRole("dialog", { name: "Set practice repository" });
		await expectSettledVisible(dialog);
		await userEvent.click(within(dialog).getByRole("combobox", { name: "Repository" }));
		await userEvent.click(await screen.findByRole("option", { name: "acme/practices" }));
		const directory = within(dialog).getByRole("textbox", { name: "Directory" });
		await userEvent.click(directory);
		await userEvent.paste(".hephaestus/practices/");
		await userEvent.click(within(dialog).getByRole("button", { name: "Set practice repository" }));
		await expect(args.setting.onSave).not.toHaveBeenCalled();
		await expect(directory).toHaveAttribute("aria-invalid", "true");
		await expect(directory).toHaveAccessibleDescription(/with no slash at either end/u);

		await userEvent.clear(directory);
		await userEvent.click(directory);
		await userEvent.paste("practices/../secrets");
		await userEvent.click(within(dialog).getByRole("button", { name: "Set practice repository" }));
		await expect(args.setting.onSave).not.toHaveBeenCalled();
		await expect(directory).toHaveAttribute("aria-invalid", "true");
	},
});

/** A 400 about the directory shows at that field, in the server's words, not as a general error. */
export const DirectoryRefused = meta.story({
	args: {
		state: { status: "empty" },
		setting: {
			...setting,
			request: {
				action: "set",
				phase: "refused",
				reason: "Some fields need changes. Check your entries and try again.",
				directoryError:
					"The directory is a path relative to the repository root, without ., .. or .git segments.",
			},
		},
	},
	play: async () => {
		const dialog = await screen.findByRole("dialog");
		await expectSettledVisible(dialog);
		const directory = within(dialog).getByRole("textbox", { name: "Directory" });
		await expect(directory).toHaveAttribute("aria-invalid", "true");
		await expect(directory).toHaveAccessibleDescription(
			/The directory is a path relative to the repository root/u,
		);
		await expect(within(dialog).queryByText(/Some fields need changes/u)).toBeNull();
		// Editing the directory clears the server's mark: it was about the value it refused.
		await userEvent.type(directory, "practices");
		await expect(directory).toBeValid();
	},
});

/** The request runs with the dialog open, so nothing hides the outcome. */
export const Saving = meta.story({
	args: { setting: { ...setting, request: { action: "change", phase: "pending" } } },
	play: async () => {
		const dialog = await screen.findByRole("dialog");
		await expectSettledVisible(dialog);
		await expect(within(dialog).getByRole("button", { name: "Saving…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(within(dialog).getByRole("button", { name: "Cancel" })).toBeDisabled();
		await expect(within(dialog).getByRole("textbox", { name: "Directory" })).toBeDisabled();
	},
});

/** A refusal, such as a repository the workspace does not monitor, stays in the dialog. */
export const SaveRefused = meta.story({
	args: {
		state: { status: "empty" },
		setting: {
			...setting,
			request: {
				action: "set",
				phase: "refused",
				reason: "The workspace does not monitor this repository.",
			},
		},
	},
	play: async ({ args }) => {
		const dialog = await screen.findByRole("dialog");
		await expectSettledVisible(dialog);
		// The notes on what a change does are notes, not alerts; only the refusal is announced.
		await expect(within(dialog).getAllByRole("note")).toHaveLength(1);
		const alert = within(dialog).getByRole("alert");
		await expect(alert).toHaveTextContent("We could not save the practice repository");
		await expect(alert).toHaveTextContent("The workspace does not monitor this repository.");
		await userEvent.click(within(dialog).getByRole("button", { name: "Cancel" }));
		await expect(args.setting.onCancel).toHaveBeenCalledTimes(1);
	},
});

export const RepositoriesLoading = meta.story({
	args: {
		state: { status: "empty" },
		setting: {
			...setting,
			repositories: { status: "loading" },
			request: { action: "set", phase: "confirming" },
		},
	},
	play: async () => {
		const dialog = await screen.findByRole("dialog");
		await expectSettledVisible(dialog);
		const choice = within(dialog).getByRole("combobox", { name: "Repository" });
		await expect(choice).toHaveTextContent("Loading repositories…");
		await expectGenuinelyDisabled(choice);
	},
});

export const RepositoriesFailedToLoad = meta.story({
	args: {
		state: { status: "empty" },
		setting: {
			...setting,
			repositories: { pending: false, status: "error", error: { status: 503 }, onRetry: fn() },
			request: { action: "set", phase: "confirming" },
		},
	},
	play: async ({ args }) => {
		const dialog = await screen.findByRole("dialog");
		await expectSettledVisible(dialog);
		await expect(within(dialog).getByText("We could not load repositories")).toBeVisible();
		// With no control to name, the field's title is not a label pointing at one.
		await expect(within(dialog).getByText("Repository").tagName).not.toBe("LABEL");
		await userEvent.click(within(dialog).getByRole("button", { name: "Retry" }));
		const { repositories } = args.setting;
		await expect(repositories.status === "error" && repositories.onRetry).toHaveBeenCalledTimes(1);
	},
});

export const NoMonitoredRepositories = meta.story({
	args: {
		state: { status: "empty" },
		setting: {
			...setting,
			repositories: { status: "ready", options: [] },
			request: { action: "set", phase: "confirming" },
		},
	},
	play: async () => {
		const dialog = await screen.findByRole("dialog");
		await expectSettledVisible(dialog);
		await expect(within(dialog).getByText(/monitors no repositories yet/u)).toBeVisible();
		await expect(within(dialog).getByRole("link", { name: "Integrations" })).toHaveAttribute(
			"href",
			"/w/acme/admin/integrations",
		);
	},
});

/** Unsetting deletes nothing, and the dialog says where the practices edited there go. */
export const Unsetting = meta.story({
	args: { setting: { ...setting, request: { action: "unset", phase: "confirming" } } },
	play: async ({ args }) => {
		const dialog = await screen.findByRole("alertdialog", {
			name: "Unset the practice repository?",
		});
		await expectSettledVisible(dialog);
		await expect(dialog).toHaveTextContent(
			/Every practice edited in acme\/practices becomes editable in Hephaestus again/u,
		);
		await expect(dialog).toHaveTextContent(/Nothing is deleted/u);
		await userEvent.click(within(dialog).getByRole("button", { name: "Unset" }));
		await expect(args.setting.onUnset).toHaveBeenCalledTimes(1);
		await expect(args.setting.onCancel).not.toHaveBeenCalled();
	},
});

export const UnsetPending = meta.story({
	args: { setting: { ...setting, request: { action: "unset", phase: "pending" } } },
	play: async () => {
		const dialog = await screen.findByRole("alertdialog");
		await expectSettledVisible(dialog);
		await expect(within(dialog).getByRole("button", { name: "Unsetting…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(within(dialog).getByRole("button", { name: "Cancel" })).toBeDisabled();
	},
});

export const UnsetRefused = meta.story({
	args: {
		setting: {
			...setting,
			request: {
				action: "unset",
				phase: "refused",
				reason: "The practice repository changed meanwhile.",
			},
		},
	},
	play: async () => {
		const dialog = await screen.findByRole("alertdialog");
		await expectSettledVisible(dialog);
		const alert = within(dialog).getByRole("alert");
		await expect(alert).toHaveTextContent("We could not unset the practice repository");
		await expect(alert).toHaveTextContent("The practice repository changed meanwhile.");
	},
});

export const NarrowViewport = meta.story({
	args: Synced.input.args,
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, canvasElement }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Report by folder" }));
		await expect(canvas.getByRole("heading", { name: "Not retired 1" })).toBeVisible();
		await expectNoOverflowingElement(canvasElement);
	},
});
