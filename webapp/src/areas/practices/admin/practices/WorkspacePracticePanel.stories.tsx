import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";
import { currentDefinition } from "@/areas/practices/admin/practices/practice-definition-fields";

import { mockDefinitionOptions } from "@/areas/practices/admin/practice-editor/fixtures";
import {
	catalogOrigin,
	inheritedFeedbackMode,
	mockPractices,
	practiceScript,
} from "@/areas/practices/admin/practices/fixtures";
import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { expectSettledVisible, settledDrawerPanel } from "@/stories/overlay";
import { expectNoPanelOverflow } from "@/stories/reflow";
import { levelsOpenedBy } from "@/test/detail-stack";
import { precedes } from "@/test/dom";

import { WorkspacePracticePanel, type WorkspacePracticeState } from "./WorkspacePracticePanel";

const [practice] = mockPractices;
if (!practice) {
	throw new Error("The shared practice fixtures no longer hold a practice to show");
}

type ReadyState = Extract<WorkspacePracticeState, { status: "ready" }>;

const { name } = currentDefinition(practice);

const ready = (over: Partial<ReadyState> = {}): ReadyState => ({
	status: "ready",
	practice,
	definitionOptions: mockDefinitionOptions,
	groupName: "Review-ready work",
	...over,
});

const scripted = ready({
	practice: {
		...practice,
		currentVersion: {
			...practice.currentVersion,
			definition: { ...currentDefinition(practice), script: practiceScript() },
		},
	},
});

const editInHephaestus = {
	repositoryName: "acme/practices",
	confirming: false,
	pending: false,
	onConfirmingChange: fn(),
	onConfirm: fn(),
};

const moveToRepository = {
	repository: {
		repositoryItemId: "7",
		nameWithOwner: "acme/practices",
		defaultBranch: "main",
		directory: ".hephaestus/practices",
	},
	onOpen: fn(),
	onCancel: fn(),
	onConfirm: fn(),
};

const meta = preview.meta({
	component: WorkspacePracticePanel,
	parameters: { layout: "fullscreen" },
	decorators: [withPageBehind],
	args: {
		workspaceSlug: "demo",
		state: ready(),
		path: { behind: [{ label: "Practice setup", depth: 0 }], onClose: fn() },
		onResetToCatalog: fn(),
		editInHephaestus,
		moveToRepository,
		onStop: fn(),
		onResume: fn(),
		statePending: false,
	},
	argTypes: {
		state: { control: false },
		path: { control: false },
		editInHephaestus: { control: false },
		moveToRepository: { control: false },
	},
	render: (args) => (
		<InLevelStack entry={{ kind: "practice", id: practice.slug }} path={args.path}>
			{(level) => <WorkspacePracticePanel {...args} {...level} />}
		</InLevelStack>
	),
	tags: ["autodocs"],
});

export const Default = meta.story({
	play: async ({ args }) => {
		const edit = await screen.findByRole("link", { name: "Edit practice" });
		await expectSettledVisible(edit);
		// Editing is another level on top of this one, so leaving the editor lands back on the panel
		// it was opened from rather than on the bare tree.
		await expect(levelsOpenedBy(edit).at(-1)).toBe(`practice-edit:${practice.slug}`);
		// Level 2 is the panel's own title; criteria headings render below it at level 4.
		await expect(screen.getByRole("heading", { name, level: 2 })).toBeVisible();
		await expect(screen.getByText("Version 1")).toBeVisible();
		// The path says where the level sits, and its crumb closes back down to the page.
		const path = screen.getByRole("list", { name: "Path" });
		await expect(path).toHaveTextContent(/Practice setup.*Practice/u);
		await userEvent.click(within(path).getByRole("button", { name: "Practice setup" }));
		await expect(args.path.onClose).toHaveBeenCalledWith(0);
	},
});

export const FromTheCatalog = meta.story({
	args: {
		state: ready({ practice: { ...practice, catalogOrigin: catalogOrigin(practice.slug) } }),
	},
	play: async () => {
		// What the badge in the catalog list can only label is spelled out here, in the page it opens.
		await expectSettledVisible(await screen.findByText(/does not edit your copy/u));
		await expect(
			screen.queryByRole("button", { name: "Reset to catalog" }),
		).not.toBeInTheDocument();
	},
});

export const EditedHere = meta.story({
	args: {
		state: ready({
			practice: {
				...practice,
				catalogOrigin: catalogOrigin(practice.slug, "EDITED_HERE", ["CRITERIA"]),
			},
		}),
	},
	play: async ({ args }) => {
		const reset = await screen.findByRole("button", { name: "Reset to catalog" });
		await expectSettledVisible(reset);
		await userEvent.click(reset);
		await expect(args.onResetToCatalog).toHaveBeenCalledOnce();
	},
});

export const UpdateWaiting = meta.story({
	args: {
		state: ready({
			practice: { ...practice, catalogOrigin: catalogOrigin(practice.slug, "UPDATE_WAITING") },
		}),
	},
	play: async () => {
		// The note says where the update is decided, and the link there carries that page's title.
		const updates = await screen.findByRole("link", { name: "Catalog updates" });
		await expectSettledVisible(updates);
		await expect(updates).toHaveAttribute(
			"href",
			expect.stringMatching(/\/admin\/practices\/releases$/u),
		);
		await expect(screen.getByRole("button", { name: "Reset to catalog" })).toBeVisible();
	},
});

const inRepository = ready({
	practice: {
		...practice,
		editedIn: "REPOSITORY",
		catalogOrigin: catalogOrigin(practice.slug, "UPDATE_WAITING"),
		currentVersion: {
			...practice.currentVersion,
			sourceCommit: "4f2a9c1e8b7d6a5f4e3d2c1b0a9f8e7d6c5b4a39",
		},
	},
});

/**
 * Its folder in the practice repository holds the definition and group, so the panel offers no edit
 * and no reset. A waiting catalog update still links to Catalog updates, where it can be declined.
 */
export const EditedInRepository = meta.story({
	args: { state: inRepository },
	play: async ({ args }) => {
		await expectSettledVisible(await screen.findByText("Edited in acme/practices"));
		await expect(screen.getByText("4f2a9c1")).toBeVisible();
		await expect(screen.queryByRole("link", { name: "Edit practice" })).not.toBeInTheDocument();
		await expect(
			screen.queryByRole("button", { name: "Reset to catalog" }),
		).not.toBeInTheDocument();
		await expect(screen.getByRole("link", { name: "Catalog updates" })).toBeVisible();
		// Review outcomes are reading, not editing, so they stay.
		await expect(screen.getByRole("link", { name: "See review outcomes" })).toBeVisible();

		await userEvent.click(screen.getByRole("button", { name: "Edit in Hephaestus" }));
		await expect(args.editInHephaestus.onConfirmingChange).toHaveBeenCalledWith(true);
	},
});

export const ConfirmingEditInHephaestus = meta.story({
	args: { state: inRepository, editInHephaestus: { ...editInHephaestus, confirming: true } },
	play: async ({ args }) => {
		const dialog = await screen.findByRole("alertdialog", {
			name: `Edit “${name}” in Hephaestus?`,
		});
		await expectSettledVisible(dialog);
		await userEvent.click(within(dialog).getByRole("button", { name: "Edit in Hephaestus" }));
		await expect(args.editInHephaestus.onConfirm).toHaveBeenCalledOnce();
	},
});

/** The dialog stays open, busy, while the request and the reload run. */
export const MakingItEditable = meta.story({
	args: {
		state: inRepository,
		editInHephaestus: { ...editInHephaestus, confirming: true, pending: true },
	},
	play: async () => {
		const dialog = await screen.findByRole("alertdialog");
		await expectSettledVisible(dialog);
		await expect(
			within(dialog).getByRole("button", { name: "Making it editable…" }),
		).toHaveAttribute("aria-disabled", "true");
	},
});

/** An editable practice never shows the confirmation, even when a level asked for it. */
export const EditableNeverConfirms = meta.story({
	args: { editInHephaestus: { ...editInHephaestus, confirming: true } },
	play: async () => {
		await expectSettledVisible(await screen.findByRole("link", { name: "Edit practice" }));
		await expect(screen.queryByRole("alertdialog")).toBeNull();
	},
});

/** A practice edited in Hephaestus offers the reverse: Move to repository asks first, in a dialog. */
export const OffersMoveToRepository = meta.story({
	play: async ({ args }) => {
		await expectSettledVisible(await screen.findByText("Edited in Hephaestus"));
		await expect(
			screen.getByText(/Move it to acme\/practices to change its definition/u),
		).toBeVisible();
		await userEvent.click(screen.getByRole("button", { name: "Move to repository" }));
		await expect(args.moveToRepository.onOpen).toHaveBeenCalledTimes(1);
		await expect(screen.queryByRole("alertdialog")).toBeNull();
	},
});

/**
 * Without a practice repository the action stays on screen, unavailable, because an admin can set
 * one: the reason links to the setting.
 */
export const NoPracticeRepository = meta.story({
	args: { moveToRepository: { ...moveToRepository, repository: null } },
	play: async () => {
		const move = await screen.findByRole("button", { name: "Move to repository" });
		await expectSettledVisible(move);
		await expect(move).toHaveAttribute("aria-disabled", "true");
		await expect(move).toHaveAccessibleDescription(
			"To change it in a repository instead, first set the practice repository.",
		);
		await expect(screen.getByRole("link", { name: "practice repository" })).toHaveAttribute(
			"href",
			"/w/demo/admin/practices#practice-repository",
		);
	},
});

/** While the setting loads, the panel offers nothing that may not be there. */
export const PracticeRepositoryUnknown = meta.story({
	args: { moveToRepository: { ...moveToRepository, repository: undefined } },
	play: async () => {
		await expectSettledVisible(await screen.findByRole("link", { name: "Edit practice" }));
		await expect(screen.queryByText("Edited in Hephaestus")).toBeNull();
		await expect(screen.queryByRole("button", { name: "Move to repository" })).toBeNull();
	},
});

export const ConfirmingMoveToRepository = meta.story({
	args: { moveToRepository: { ...moveToRepository, request: { phase: "confirming" } } },
	play: async ({ args }) => {
		const dialog = await screen.findByRole("alertdialog", {
			name: `Move “${name}” to the practice repository?`,
		});
		await expectSettledVisible(dialog);
		await expect(within(dialog).getByText(`.hephaestus/practices/${practice.slug}/`)).toBeVisible();
		await userEvent.click(within(dialog).getByRole("button", { name: "Move to repository" }));
		await expect(args.moveToRepository.onConfirm).toHaveBeenCalledTimes(1);
	},
});

/** A practice edited in the repository already never shows Move to repository or its dialog. */
export const EditedInRepositoryNeverMoves = meta.story({
	args: {
		state: inRepository,
		moveToRepository: { ...moveToRepository, request: { phase: "confirming" } },
	},
	play: async () => {
		await expectSettledVisible(await screen.findByText("Edited in acme/practices"));
		await expect(screen.queryByRole("button", { name: "Move to repository" })).toBeNull();
		await expect(screen.queryByRole("alertdialog")).toBeNull();
	},
});

/** A practice in use offers Stop, whether it is edited here or in the practice repository. */
export const OffersStop = meta.story({
	args: { state: inRepository },
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args }) => {
		const stop = await screen.findByRole("button", { name: "Stop practice" });
		await expectSettledVisible(stop);
		await userEvent.click(stop);
		await expect(args.onStop).toHaveBeenCalledWith(
			expect.objectContaining({ slug: practice.slug }),
		);
	},
});

/** A stopped practice says what Stopped means, keeps its settings in view, and offers the resume. */
export const Stopped = meta.story({
	args: { state: ready({ practice: { ...practice, state: "STOPPED" } }) },
	play: async ({ args }) => {
		await expectSettledVisible(await screen.findByText("Stopped"));
		await expect(screen.getByText(/starts no new review of this practice/u)).toBeVisible();
		await expect(screen.getByRole("link", { name: "Edit practice" })).toBeVisible();
		await expect(screen.queryByRole("button", { name: "Stop practice" })).toBeNull();
		await userEvent.click(screen.getByRole("button", { name: "Resume practice" }));
		await expect(args.onResume).toHaveBeenCalledWith(
			expect.objectContaining({ slug: practice.slug }),
		);
	},
});

export const Resuming = meta.story({
	args: { state: ready({ practice: { ...practice, state: "STOPPED" } }), statePending: true },
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args }) => {
		const resume = await screen.findByRole("button", { name: "Resume practice" });
		await expectSettledVisible(resume);
		await expect(resume).toHaveAttribute("aria-disabled", "true");
		resume.focus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onResume).not.toHaveBeenCalled();
	},
});

export const InheritedFeedbackMode = meta.story({
	args: {
		state: ready({
			practice: { ...practice, feedbackMode: inheritedFeedbackMode("ON_REQUEST", "GROUP") },
		}),
	},
	play: async () => {
		// An inherited value says where it came from, so the reader knows where to go to change it.
		await expectSettledVisible(await screen.findByText(/Follows Review-ready work/u));
	},
});

export const Unassigned = meta.story({
	args: {
		state: ready({ practice: { ...practice, groupSlug: null }, groupName: undefined }),
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async () => {
		// A skeleton holding the shape the definition will take, so nothing jumps when it lands.
		// It is `aria-hidden`, so the proof is the DOM, not a role.
		const panel = await settledDrawerPanel();
		await expect(panel.querySelectorAll('[data-slot="skeleton"]').length).toBeGreaterThan(0);
		await expect(within(panel).queryByRole("status")).not.toBeInTheDocument();
		// The drawer is named by what is loading while its title's shape stands in.
		await expect(screen.getByRole("heading", { level: 2 })).toHaveTextContent("Loading practice");
	},
});

export const FailedToLoad = meta.story({
	args: { state: { status: "error", pending: false, error: new Error("offline"), onRetry: fn() } },
	play: async ({ args }) => {
		const retry = await screen.findByRole("button", { name: "Retry" });
		await expectSettledVisible(retry);
		await userEvent.click(retry);
		const { state } = args;
		await expect(state.status === "error" && state.onRetry).toHaveBeenCalledOnce();
	},
});

export const NarrowViewport = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPanelOverflow(await settledDrawerPanel());
	},
});

export const DarkMode = meta.story({
	globals: { theme: "dark" },
});

async function openScript() {
	const trigger = await screen.findByRole("button", { name: "Practice script" });
	await expectSettledVisible(trigger);
	await userEvent.click(trigger);
	return trigger;
}

export const NoScript = meta.story({
	play: async () => {
		await expectSettledVisible(await screen.findByRole("link", { name: "Edit practice" }));
		await expect(screen.queryByText(/practice script/iu)).not.toBeInTheDocument();
	},
});

export const PracticeScriptSource = meta.story({
	args: { state: scripted },
	play: async () => {
		await openScript();
		const source = await screen.findByText(/export default definePracticeScript/u);
		await expectSettledVisible(source);
		await expect(source.closest("pre")).toHaveAttribute("tabindex", "0");
	},
});

export const DisclosureOrder = meta.story({
	args: { state: scripted },
	play: async () => {
		const decides = await screen.findByRole("button", { name: "How it decides" });
		await expectSettledVisible(decides);
		const settings = screen.getByRole("region", { name: "Review settings" });
		const script = screen.getByRole("button", { name: "Practice script" });
		await expect(precedes(settings, decides) && precedes(decides, script)).toBe(true);
	},
});
