import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { PageLayout } from "@/components/patterns/page/PageLayout";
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
