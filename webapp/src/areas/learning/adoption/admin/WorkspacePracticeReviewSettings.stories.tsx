import { expect, fireEvent, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { ModelAssignment, PracticeReviewScopePreview } from "@/api/types.gen";
import { RefGroup } from "@/integrations/items/RefGroup";
import { accounts } from "@/stories/integrations/examples";
import { expectNoPageOverflow } from "@/stories/reflow";
import { pending } from "@/test/async";
import { expectGenuinelyDisabled } from "@/test/controls";
import { repository, reviewSettings } from "./review/fixtures";
import { WorkspacePracticeReviewSettings } from "./WorkspacePracticeReviewSettings";

const settings = reviewSettings();
const readyBinding: ModelAssignment = {
	dataHandlingTier: "IN_HOUSE",
	purpose: "PRACTICE_REVIEW",
	enabled: true,
	ready: true,
	instanceModelId: 1,
	servedTiers: ["IN_HOUSE", "CLOUD", "UNDECLARED"],
};
const model = {
	status: "ready" as const,
	binding: readyBinding,
};
const workspace = {
	enabled: true,
	startsFromActivity: true,
	startsOnRequest: true,
	pending: false,
	onUpdate: fn(),
};
const policy = {
	settings,
	pending: false,
	onUpdate: fn(),
};
const scope = {
	preview: fn(async () => ({
		current: settings.scopeSummary,
		proposed: settings.scopeSummary,
		widens: true,
	})),
	repositories: {
		status: "ready" as const,
		options: [
			repository("101", "acme/widgets", "GITHUB"),
			repository("102", "acme/gadgets", "GITHUB"),
		],
	},
	people: {
		status: "ready" as const,
		options: [
			{ value: "7", label: "Ada Lovelace", description: "@ada" },
			{ value: "8", label: "Grace Hopper", description: "@grace, not signed in yet" },
		],
	},
};
const selectedSettings = reviewSettings({
	reviewScope: {
		repositories: "SELECTED",
		people: "SELECTED",
		selectedRepositories: [{ repositoryItemId: "101", baseBranches: ["main"] }],
		accountIds: ["7"],
	},
	scopeSummary: {
		...settings.scopeSummary,
		selectedRepositories: 1,
		selectedPeople: 1,
	},
});

const meta = preview.meta({
	component: WorkspacePracticeReviewSettings,
	parameters: { layout: "padded", chromatic: { viewports: [1440] } },
	args: { workspaceSlug: "acme", model, workspace, policy, scope },
	decorators: [
		(Story) => (
			<div className="mx-auto w-full max-w-3xl">
				<Story />
			</div>
		),
	],
});

export const Configured = meta.story({
	parameters: {
		chromatic: { viewports: [320, 1440] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expectGenuinelyDisabled(canvas.getByRole("button", { name: "Review changes" }));
		await expect(
			canvas.getByRole("switch", { name: "Start requested reviews" }),
		).toHaveAccessibleDescription(
			/\/hephaestus review.*a GitHub pull request or a GitLab merge request.*FigJam board reviews/u,
		);
		await expect(
			canvas.getByText(
				/Slack threads.*monitored channels.*Outline documents.*selected collections/u,
			),
		).toBeVisible();
		// Sending feedback lives in the Feedback mode tab.
		await expect(canvas.queryByRole("switch", { name: "Send feedback" })).not.toBeInTheDocument();
		await expectNoPageOverflow();
	},
});

export const NarrowScope = meta.story({
	globals: { theme: "dark", viewport: { value: "reflow" } },
	decorators: [
		(Story) => (
			<div className="max-w-72">
				<Story />
			</div>
		),
	],
	play: async ({ canvas }) => {
		const label = document.createRange();
		label.selectNodeContents(canvas.getByText("Repositories"));
		await expect(label.getClientRects()).toHaveLength(1);
		await expect(canvas.getByText("3 selected · 3 monitored repositories")).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const NoModelSelected = meta.story({
	args: { model: { ...model, binding: undefined }, workspace: { ...workspace, enabled: false } },
	play: async ({ canvas, args }) => {
		const startReviews = canvas.getByRole("switch", { name: "Start practice reviews" });
		await expect(startReviews).toHaveAccessibleDescription(
			/While Post on the work is on, feedback also appears as comments on the work\. Everyone who can see the work can read them\./u,
		);
		await userEvent.click(startReviews);
		await expect(args.workspace.onUpdate).toHaveBeenCalledWith({ practicesEnabled: true });
	},
});

export const SelectedModelTurnedOff = meta.story({
	args: {
		model: { ...model, binding: { ...readyBinding, enabled: false } },
		workspace: { ...workspace, enabled: false },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The review model is unavailable")).toBeVisible();
		await expect(canvas.getByRole("switch", { name: "Start practice reviews" })).toBeEnabled();
	},
});

/**
 * The organization turned Reviews off. The switch keeps the value of the workspace and says which
 * level is off.
 */
export const OffForTheOrganization = meta.story({
	args: { workspace: { ...workspace, offForOrganization: true } },
	play: async ({ canvas, args }) => {
		const startReviews = canvas.getByRole("switch", { name: "Start practice reviews" });
		await expect(startReviews).toBeChecked();
		await expect(startReviews).toHaveAccessibleDescription(
			/^Off for the organization An organization admin turned Reviews off, so no review starts in this workspace\. This switch keeps its value\./u,
		);
		await expect(canvas.getAllByText("Off for the organization")).toHaveLength(1);
		await userEvent.click(startReviews);
		await expect(args.workspace.onUpdate).toHaveBeenCalledWith({ practicesEnabled: false });
	},
});

export const SelectedScope = meta.story({
	args: { policy: { ...policy, settings: selectedSettings } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("1 selected · 3 monitored repositories")).toBeVisible();
		await expect(canvas.getByText("1 of 8 eligible people")).toBeVisible();
	},
});

export const ConnectedAccounts = meta.story({
	args: {
		policy: { ...policy, settings: selectedSettings },
		scope: {
			...scope,
			people: {
				status: "ready",
				options: [
					{
						value: "7",
						label: "Ari Rowan",
						description: "@ari-r, @arowan",
						descriptionContent: <RefGroup items={accounts} level="placed" interactive={false} />,
					},
				],
			},
		},
	},
	play: async ({ canvas }) => {
		const token = canvas.getByTitle("Ari Rowan");
		await expect(token).toHaveTextContent(/ari-r.*arowan/u);
		await userEvent.click(canvas.getByRole("combobox", { name: "Choose people" }));
		const option = await screen.findByRole("option", { name: /Ari Rowan/u });
		await expect(option).toHaveTextContent(/ari-r.*arowan/u);
		await expect(within(option).queryByRole("link")).toBeNull();
	},
});

export const SelectedNamesakes = meta.story({
	args: {
		policy: {
			...policy,
			settings: {
				...selectedSettings,
				reviewScope: { ...selectedSettings.reviewScope, accountIds: ["7", "8"] },
				scopeSummary: { ...selectedSettings.scopeSummary, selectedPeople: 2 },
			},
		},
		scope: {
			...scope,
			people: {
				status: "ready",
				options: [
					{ value: "7", label: "Robin Ward", description: "robin · GitLab · east.example.org" },
					{ value: "8", label: "Robin Ward", description: "robin · GitLab · west.example.org" },
				],
			},
		},
	},
	play: async ({ canvas, userEvent: interaction }) => {
		const east = canvas.getByRole("button", { name: /Remove Robin Ward .*east\.example\.org/u });
		await interaction.click(
			canvas.getByRole("button", { name: /Remove Robin Ward .*west\.example\.org/u }),
		);
		await expect(east).toBeVisible();
		await expect(canvas.getByText("1 of 8 eligible people")).toBeVisible();
	},
});

export const SelectedNobody = meta.story({
	args: {
		policy: {
			...policy,
			settings: reviewSettings({
				reviewScope: {
					repositories: "SELECTED",
					people: "SELECTED",
					selectedRepositories: [],
					accountIds: [],
				},
			}),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("0 selected · 3 monitored repositories")).toBeVisible();
		await expect(canvas.getByText("0 of 8 eligible people")).toBeVisible();
		await expect(canvas.getByText("No people are selected")).toBeVisible();
		await expect(canvas.getByText("No repositories are selected")).toBeVisible();
	},
});

const longRepository =
	"acme/identity-and-access-management-service-for-international-workspace-administration";
const longBranch =
	"feature/replace-legacy-workspace-membership-reconciliation-with-provider-scoped-identities";

export const LongRepositoryAndBranchAtReflow = meta.story({
	args: {
		policy: {
			...policy,
			settings: reviewSettings({
				reviewScope: {
					repositories: "SELECTED",
					people: "SELECTED",
					selectedRepositories: [{ repositoryItemId: "103", baseBranches: [longBranch] }],
					accountIds: ["7"],
				},
			}),
		},
		scope: {
			...scope,
			repositories: {
				status: "ready",
				options: [repository("103", longRepository, "GITLAB")],
			},
		},
	},
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: `Base branches for ${longRepository}` }),
		);
		await expect(canvas.getByTitle(longBranch)).toBeVisible();
		await expectNoPageOverflow();
	},
});

/**
 * Enter also confirms an input method's conversion, so an Enter while composing leaves the branch
 * name in the field. An Enter after it adds the branch.
 */
export const EnterWhileComposingDoesNotAddABranch = meta.story({
	args: LongRepositoryAndBranchAtReflow.input.args,
	play: async ({ canvas }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: `Base branches for ${longRepository}` }),
		);
		const field = canvas.getByRole("textbox", {
			name: `Base branch limits for ${longRepository}`,
		});
		await userEvent.type(field, "release");
		await fireEvent.keyDown(field, { key: "Enter", isComposing: true });
		// Safari sends the confirming Enter after the composition, with only key code 229 to tell.
		await fireEvent.keyDown(field, { key: "Enter", keyCode: 229 });
		await expect(field).toHaveValue("release");
		await expect(canvas.queryByTitle("release")).toBeNull();
		await userEvent.keyboard("{Enter}");
		await expect(canvas.getByTitle("release")).toBeVisible();
		await expect(field).toHaveValue("");
	},
});

export const PersistedTargetsNoLongerAvailable = meta.story({
	args: {
		policy: {
			...policy,
			settings: {
				...selectedSettings,
				reviewScope: {
					...selectedSettings.reviewScope,
					selectedRepositories: [{ repositoryItemId: "199", baseBranches: ["main"] }],
					accountIds: ["99"],
				},
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Source unavailable")).toBeVisible();
		await expect(canvas.getByTitle("Member 99 (unavailable)")).toBeVisible();
	},
});

export const OptionsLoadingKeepsPersistedTargetsNeutral = meta.story({
	args: {
		policy: { ...policy, settings: selectedSettings },
		scope: {
			...scope,
			repositories: { status: "loading" },
			people: { status: "loading" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Repository 101")).toBeVisible();
		await expect(canvas.queryByText("Source unavailable")).not.toBeInTheDocument();
		await expect(canvas.getByRole("combobox", { name: "Choose repositories" })).toBeDisabled();
	},
});

export const OptionLoadFailure = meta.story({
	args: {
		policy: { ...policy, settings: selectedSettings },
		scope: {
			...scope,
			repositories: { pending: false, status: "error", error: new Error("offline"), onRetry: fn() },
			people: { pending: false, status: "error", error: new Error("offline"), onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load repositories")).toBeVisible();
		await expect(canvas.getByText("We could not load eligible members")).toBeVisible();
		await expect(canvas.queryByText("Source unavailable")).not.toBeInTheDocument();
	},
});

export const CumulativeWideningDraft = meta.story({
	args: {
		policy: { ...policy, settings: selectedSettings, onUpdate: fn() },
		scope: {
			...scope,
			preview: fn(async () => ({
				current: selectedSettings.scopeSummary,
				proposed: settings.scopeSummary,
				widens: true,
			})),
		},
	},
	parameters: {
		chromatic: { viewports: [320, 1440] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("radio", { name: "All monitored repositories" }));
		await userEvent.click(canvas.getByRole("radio", { name: "All eligible members" }));
		await expect(args.scope.preview).not.toHaveBeenCalled();
		await expect(canvas.getByText("You have unsaved review scope changes.")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Review changes" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(dialog.getByText(/Monitored repositories in scope:/u)).toHaveTextContent(
			"Monitored repositories in scope: 1 → 3 of 3",
		);
		await expectNoPageOverflow();
		await userEvent.click(dialog.getByRole("button", { name: "Widen review scope" }));
		await expect(args.policy.onUpdate).toHaveBeenCalledWith(
			{
				reviewScope: {
					repositories: "ALL",
					people: "ALL",
					selectedRepositories: [{ repositoryItemId: "101", baseBranches: ["main"] }],
					accountIds: ["7"],
				},
			},
			selectedSettings.etag,
		);
	},
});

export const NarrowingAppliesAfterOnePreview = meta.story({
	args: {
		policy: { ...policy, onUpdate: fn() },
		scope: {
			...scope,
			preview: fn(async () => ({
				current: settings.scopeSummary,
				proposed: { ...settings.scopeSummary, selectedRepositories: 0, selectedPeople: 0 },
				widens: false,
			})),
		},
	},
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("radio", { name: "Selected repositories" }));
		await userEvent.click(canvas.getByRole("radio", { name: "Selected people" }));
		await expect(canvas.getByRole("radiogroup", { name: "Repositories" })).toBeVisible();
		await expect(canvas.getByRole("radiogroup", { name: "People" })).toHaveAccessibleDescription(
			/Only eligible human members can be selected/u,
		);
		await expect(canvas.getByRole("combobox", { name: "Choose repositories" })).toBeVisible();
		await expect(canvas.getByRole("combobox", { name: "Choose people" })).toBeVisible();
		await expect(
			canvas.getByText(/With no repositories selected, Hephaestus reviews no repository work/u),
		).toBeVisible();
		await expect(
			canvas.getByText(/With no people selected, Hephaestus reviews nobody’s work/u),
		).toBeVisible();
		await expect(args.scope.preview).not.toHaveBeenCalled();
		await userEvent.click(canvas.getByRole("button", { name: "Review changes" }));
		await expect(args.scope.preview).toHaveBeenCalledTimes(1);
		await expect(args.policy.onUpdate).toHaveBeenCalledTimes(1);
	},
});

export const ScopePreviewPending = meta.story({
	args: {
		policy: { ...policy, settings: selectedSettings },
		scope: {
			...scope,
			preview: fn(pending<PracticeReviewScopePreview>),
		},
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("radio", { name: "All monitored repositories" }));
		await userEvent.click(canvas.getByRole("button", { name: "Review changes" }));
		await expect(canvas.getByRole("status")).toHaveTextContent("Checking impact…");
		await expect(canvas.getByRole("button", { name: "Checking impact…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const ScopePreviewUnavailable = meta.story({
	args: {
		policy: { ...policy, settings: selectedSettings },
		scope: {
			...scope,
			preview: fn(async () => {
				throw new Error("preview unavailable");
			}),
		},
	},
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("radio", { name: "All monitored repositories" }));
		await userEvent.click(canvas.getByRole("button", { name: "Review changes" }));
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			/^We could not estimate the impact\./u,
		);
		await userEvent.click(canvas.getByRole("button", { name: "Review changes" }));
		await expect(args.scope.preview).toHaveBeenCalledTimes(2);
	},
});

export const ScopeSavePending = meta.story({
	args: {
		policy: {
			...policy,
			onUpdate: fn(pending),
		},
		scope: {
			...scope,
			preview: fn(async () => ({
				current: settings.scopeSummary,
				proposed: { ...settings.scopeSummary, selectedRepositories: 0, selectedPeople: 0 },
				widens: false,
			})),
		},
	},
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("radio", { name: "Selected repositories" }));
		await userEvent.click(canvas.getByRole("radio", { name: "Selected people" }));
		await userEvent.click(canvas.getByRole("button", { name: "Review changes" }));
		await expect(args.policy.onUpdate).toHaveBeenCalledTimes(1);
		await expect(canvas.getByText("Saving review scope…")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Saving…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const ScopeSaveRollsBack = meta.story({
	args: {
		policy: {
			...policy,
			onUpdate: fn(async () => {
				throw new Error("conflict");
			}),
		},
		scope: {
			...scope,
			preview: fn(async () => ({
				current: settings.scopeSummary,
				proposed: { ...settings.scopeSummary, selectedRepositories: 0, selectedPeople: 0 },
				widens: false,
			})),
		},
	},
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Generated paths for acme/widgets" }));
		const paths = await canvas.findByRole("textbox", { name: "acme/widgets" });
		await userEvent.type(paths, "src/generated/**");
		await userEvent.click(canvas.getByRole("radio", { name: "Selected repositories" }));
		await userEvent.click(canvas.getByRole("radio", { name: "Selected people" }));
		await userEvent.click(canvas.getByRole("button", { name: "Review changes" }));
		await expect(args.policy.onUpdate).toHaveBeenCalledTimes(1);
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			/^We could not save the review scope\./u,
		);
		await expect(canvas.getByRole("radio", { name: "Selected repositories" })).toBeChecked();
		await expect(canvas.getByRole("radio", { name: "Selected people" })).toBeChecked();
		await expect(canvas.getByRole("textbox", { name: "acme/widgets" })).toHaveValue(
			"src/generated/**",
		);
	},
});
