import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { seminarCourse } from "#screenshot-story";
import { withSettingsTab } from "@/stories/workspace-settings";

import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Button } from "@/components/ui/button";
import { withStandardPage } from "@/stories/decorators";

import { WorkspaceOnboardingSettingsPage } from "@/areas/workspaces/admin/onboarding/WorkspaceOnboardingSettingsPage";
import { WorkspaceNameSettings } from "./WorkspaceNameSettings";
import { WorkspaceSetupLinks } from "./WorkspaceSetupLinks";
import { WorkspaceSuspendSettings } from "./WorkspaceSuspendSettings";

import {
	WorkspaceSettingsHeader,
	WorkspaceSettingsPage,
	type WorkspaceSettingsPageProps,
} from "./WorkspaceSettingsPage";

const publicActivity = {
	workspaceName: "AET",
	providerType: "GITHUB",
	address: "https://hephaestus.build/w/ase",
	state: {
		status: "ready",
		enabled: false,
		allowSearchEngines: false,
		contributorsWithoutAccount: false,
		live: false,
		pending: undefined,
	},
	onEnabledChange: fn(),
	onSearchEnginesChange: fn(),
	onContributorsWithoutAccountChange: fn(),
} satisfies WorkspaceSettingsPageProps["publicActivity"];

const hiddenPeople = {
	state: {
		status: "ready",
		people: [{ id: 11, login: "ada", name: "Ada Lovelace", avatarUrl: "" }],
	},
	restoring: undefined,
	onShowAgain: fn(),
} satisfies WorkspaceSettingsPageProps["hiddenPeople"];

const meta = preview.meta({
	component: WorkspaceSettingsPage,
	parameters: {
		layout: "fullscreen",
		chromatic: { viewports: [320, 1440] },
	},
	decorators: [withStandardPage],
	render: (args) => (
		<PageLayout>
			<WorkspaceSettingsHeader />
			<WorkspaceSettingsPage {...args} />
		</PageLayout>
	),
	tags: ["page"],
	args: {
		workspaceSlug: "ase",
		provider: "GITHUB",
		practicesEnabled: true,
		boardReviews: { status: "ready", enabled: false, pending: false, onChange: fn() },

		publicActivity,
		name: <WorkspaceNameSettings displayName="AET" pending={false} onSave={fn()} />,
		suspend: <WorkspaceSuspendSettings workspaceName="AET" pending={false} onSuspend={fn()} />,
		hiddenPeople,
		dangerZone: {
			ownerCheck: { status: "known", owner: true },
			deleting: false,
			onDelete: fn(async () => undefined),
			confirmation: {
				open: false,
				onOpenChange: fn(),
				state: { status: "ready" as const, providers: [] },
				onSignIn: fn(),
			},
		},
	},
});

export const Default = meta.story({
	decorators: [withSettingsTab("workspace-settings", "ase")],
	args: {
		firstVisit: (
			<WorkspaceOnboardingSettingsPage
				embedded
				workspaceSlug="ase"
				state={{
					status: "ready",
					settings: { enabled: true, revision: 1, requiredConnectionIds: [1] },
					links: [
						{
							connectionId: 1,
							displayName: "Slack",
							providerType: "SLACK",
							teamName: "Engineering",
							required: true,
							available: true,
							linked: true,
						},
					],
					submission: { status: "idle" },
					onSave: fn(async () => undefined),
				}}
			/>
		),
		showSetup: (
			<WorkspaceSetupLinks
				workspaceSlug="ase"
				notices={{ status: "ready", open: 1 }}
				setup={{
					status: "ready",
					facts: {
						repositories: { status: "synced", repositories: 12 },
						practiceReviews: { status: "on", automatic: true, onRequest: true },
						practices: { status: "known", chosen: 5 },
						reviewModel: { status: "known", serves: true },
						feedbackMode: {
							status: "known",
							automatic: 2,
							onRequest: 0,
							off: 3,
							automaticWorkCopyOff: 0,
							defaultMode: "AUTOMATIC",
							defaultModeChosen: false,
							defaultWorkCopyEnabled: true,
						},
						firstReview: { status: "done" },
					},
				}}
			/>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Publish the page" })).not.toBeChecked();
		await expect(canvas.getByRole("checkbox", { name: "Slack" })).toBeChecked();
		await expect(canvas.getByRole("link", { name: "Setup" })).toHaveAttribute(
			"href",
			"/w/ase/overview#setup-summary",
		);
		const danger = within(canvas.getByRole("region", { name: "Suspend or delete" }));
		await expect(danger.getByRole("button", { name: "Suspend workspace" })).toBeVisible();
		await expect(danger.getByRole("button", { name: "Delete workspace" })).toBeVisible();
		await expect(canvas.queryByRole("navigation", { name: "Settings sections" })).toBeNull();
	},
});

export const ThesisSeminar = meta.story({
	args: {
		workspaceSlug: seminarCourse.slug,
		provider: "OUTLINE",
		hiddenPeople: { ...hiddenPeople, state: { status: "ready", people: [] } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Capabilities" })).toBeVisible();
		await expect(canvas.queryByRole("switch", { name: "Publish the page" })).toBeNull();
		await expect(canvas.queryByRole("heading", { name: "Hidden people" })).toBeNull();
		await expect(canvas.getByRole("button", { name: /^delete workspace$/iu })).toBeVisible();
	},
});

const showSetup = fn();

export const RestoreGetStarted = meta.story({
	args: {
		showSetup: (
			<Button onClick={showSetup} size="sm" variant="outline">
				Show Get started again
			</Button>
		),
	},
	play: async ({ canvas, userEvent }) => {
		const section = canvas.getByRole("region", { name: "Get started" });
		await expect(
			within(section).getByRole("heading", { name: "Get started", level: 2 }),
		).toBeVisible();
		await userEvent.click(within(section).getByRole("button", { name: "Show Get started again" }));
		await expect(showSetup).toHaveBeenCalledOnce();
	},
});

/**
 * The hide dialog sends an admin to Hidden people here, and the Activity capability links to it, so
 * the way back from hiding someone has one place and one name on this page.
 */
export const HiddenPeople = meta.story({
	play: async ({ canvas }) => {
		const section = canvas.getByRole("region", { name: "Hidden people" });
		const target = section.closest("#hidden-people");
		await expect(target).toHaveAttribute("tabindex", "-1");
		const hidden = within(section);
		await expect(hidden.getByText("Ada Lovelace")).toBeVisible();
		await expect(hidden.getByRole("button", { name: "Show again" })).toBeEnabled();
	},
});

export const AsAdmin = meta.story({
	args: {
		dangerZone: { ...meta.input.args.dangerZone, ownerCheck: { status: "known", owner: false } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Suspend workspace" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Delete workspace" })).toBeNull();
	},
});

const enableBoardReviews = fn();

export const BoardReviewsOff = meta.story({
	args: {
		boardReviews: { status: "ready", enabled: false, pending: false, onChange: enableBoardReviews },
	},
	play: async ({ canvas, userEvent }) => {
		const control = canvas.getByRole("switch", { name: "Enable board reviews" });
		await expect(control).not.toBeChecked();
		await userEvent.click(control);
		await expect(enableBoardReviews).toHaveBeenCalledWith(true);
	},
});

const disableBoardReviews = fn();

export const BoardReviewsOn = meta.story({
	args: {
		boardReviews: { status: "ready", enabled: true, pending: false, onChange: disableBoardReviews },
	},
	play: async ({ canvas, userEvent }) => {
		const control = canvas.getByRole("switch", { name: "Enable board reviews" });
		await expect(control).toBeChecked();
		await userEvent.click(control);
		await expect(disableBoardReviews).toHaveBeenCalledWith(false);
	},
});

export const BoardReviewsSaving = meta.story({
	args: { boardReviews: { status: "ready", enabled: true, pending: true, onChange: fn() } },
	play: async ({ canvas }) => {
		const control = canvas.getByRole("switch", { name: "Enable board reviews" });
		await expect(control).toBeChecked();
		await expect(control).toHaveAttribute("aria-busy", "true");
	},
});

export const BoardReviewsLoading = meta.story({
	args: { boardReviews: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Board reviews" })).toBeVisible();
		await expect(
			canvas.queryByRole("switch", { name: "Enable board reviews" }),
		).not.toBeInTheDocument();
	},
});

const retryBoardReviews = fn();

export const BoardReviewsUnavailable = meta.story({
	args: {
		boardReviews: {
			status: "error",
			error: { status: 503, title: "Service unavailable" },
			pending: false,
			onRetry: retryBoardReviews,
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("button", { name: "Retry (board reviews)" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry (board reviews)" }));
		await expect(retryBoardReviews).toHaveBeenCalledOnce();
	},
});
