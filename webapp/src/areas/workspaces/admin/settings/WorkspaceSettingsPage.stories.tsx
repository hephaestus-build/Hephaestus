import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { seminarCourse } from "#screenshot-story";

import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Button } from "@/components/ui/button";
import { withStandardPage } from "@/stories/decorators";

import { WorkspaceNameSettings } from "./WorkspaceNameSettings";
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
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Publish the page" })).not.toBeChecked();
		await canvas.findByRole("button", { name: /^delete workspace$/iu });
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
		await expect(
			canvas.getByRole("button", { name: "Delete workspace", exact: true }),
		).toBeVisible();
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
