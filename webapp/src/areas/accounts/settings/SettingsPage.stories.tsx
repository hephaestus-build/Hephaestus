import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { SettingsSections } from "@/components/patterns/page/SettingsSections";
import { TIME_ZONES } from "@/lib/dates";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { storySessions } from "@/stories/sessions-story-mock-data";

import type { AiChoiceSectionProps } from "./AiChoiceSection";
import type { EmailPreferencesSectionProps } from "./EmailPreferencesSection";
import { SettingsPage, type SettingsPageProps } from "./SettingsPage";

const emailReady: Extract<EmailPreferencesSectionProps["state"], { status: "ready" }> = {
	status: "ready",
	preferences: {
		productFeedback: false,
		productFeedbackUpdates: true,
		workspaceAlerts: true,
		emailAvailable: true,
		deliveryConfigured: true,
	},
	pending: false,
	onChange: fn(),
};

const meta = preview.meta({
	component: SettingsPage,
	subcomponents: { SettingsSections },
	args: {
		emailPreferencesProps: { isAppAdmin: false, state: emailReady },
		sessionsProps: {
			state: {
				status: "ready",
				sessions: storySessions,
				revokingSessionIds: new Set<string>(),
				revokingOthers: false,
				onRevoke: fn(),
				onRevokeOthers: fn(),
			},
		},
		leaveWorkspaceProps: {
			state: { status: "ready", workspaces: [{ slug: "hephaestustest", name: "Hephaestus Test" }] },
			onLeave: fn(async () => undefined),
			onDismissError: fn(),
		},
	},
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withStandardPage],
	tags: ["page"],
});

const defaultLinkedAccountsProps = {
	state: { status: "ready" as const },
	identities: [
		{
			id: 1,
			providerType: "GITHUB",
			subject: "583231",
			username: "octocat",
			displayName: "The Octocat",
			lastLoginAt: new Date("2026-05-20T10:00:00Z"),
		},
	],
	providers: [
		{ registrationId: "github", displayName: "GitHub", providerType: "GITHUB" },
		{ registrationId: "gitlab", displayName: "GitLab", providerType: "GITLAB" },
		{ registrationId: "slack", displayName: "Slack", providerType: "SLACK" },
	],
	linkedProviders: [{ type: "GITHUB", serverUrl: "https://api.github.com" }],
	onLink: fn(),
	onUnlink: fn(),
};

const defaultPublicActivityProps = {
	state: { status: "ready", visible: true, pending: false, onVisibleChange: fn() },
} as const;

const defaultAiChoiceProps = {
	pending: false,
	state: { status: "ready", choice: "CLOUD" },
	onSave: fn(),
} satisfies AiChoiceSectionProps;

const dangerZoneProps = {
	dataExport: {
		state: "idle",
		downloading: false,
		onRequest: fn(),
		onDownload: fn(),
		delivered: { status: "ready", items: [] },
		onDownloadDelivered: fn(),
	},
	deletion: {
		available: true,
		deleting: false,
		solelyOwned: { status: "ready", items: [] },
		onDelete: fn(),
		confirmation: {
			open: false,
			onOpenChange: fn(),
			state: { status: "ready" as const, providers: [] },
			onSignIn: fn(),
		},
	},
} satisfies SettingsPageProps["dangerZoneProps"];

const operatorStatementProps = {
	state: { status: "ready", statement: { name: "Example University", notEmployer: true } },
} satisfies SettingsPageProps["operatorStatementProps"];

const defaultSlackPreferencesProps = {
	state: { status: "ready" as const, pending: false, onReload: fn() },
	workspaces: [
		{
			workspaceSlug: "hephaestustest",
			workspaceName: "Hephaestus Test",
			slackTeamId: "T1",
			slackTeamName: "hephaestus-test",
			channelMessagesAllowed: true,
			activeMonitoredChannelCount: 2,
			personalContext: { granted: false, termsVersion: 1 },
			removed: false,
			slackAccountConnected: true,
			bindingRevision: "revision-1",
		},
	],
	isSlackLinked: true,
	canConnectSlack: true,
	onConnectSlack: fn(),
	onToggleChannelMessages: fn(),
	onRevokePersonalContext: fn(),
};

const timeZoneProps = {
	timeZone: "Europe/Berlin",
	suggestedTimeZone: "Europe/Berlin",
	zones: TIME_ZONES,
	onChangeTimeZone: fn(),
};

/** The section index follows the page order and includes only available settings. */
export const Default = meta.story({
	args: {
		practiceFeedbackProps: {
			practiceFeedbackDeliveryEnabled: true,
			onTogglePracticeFeedback: fn(),
		},
		timeZoneProps,
		showResearchSection: true,
		researchProps: {
			state: { status: "ready" },
			organization: "AET",
			participateInResearch: true,
			onToggleResearch: fn(),
		},
		aiChoiceProps: defaultAiChoiceProps,
		publicActivityProps: defaultPublicActivityProps,
		linkedAccountsProps: defaultLinkedAccountsProps,
		slackPreferencesProps: defaultSlackPreferencesProps,
		operatorStatementProps,
		dangerZoneProps,
	},
	play: async ({ canvas, userEvent }) => {
		const nav = within(canvas.getByRole("navigation", { name: "Settings sections" }));
		const compact = nav.queryByRole("button", { name: "Jump to a section" });
		if (compact) {
			await userEvent.click(compact);
			await screen.findByRole("menuitem", { name: "Connected accounts" });
		}
		const links = compact ? screen.getAllByRole("menuitem") : nav.getAllByRole("link");
		await waitFor(async () => expect(links[0]).toHaveAttribute("aria-current", "location"));
		await expect(links.map((link) => link.textContent)).toStrictEqual([
			"Connected accounts",
			"Active sessions",
			"Time zone",
			"Workspaces",
			"Practice feedback",
			"Your AI choice",
			"Email notifications",
			"Slack",
			"Public activity pages",
			"Research participation",
			"Danger zone",
			"Who runs this server",
		]);
		for (const name of [
			"Account",
			"How Hephaestus works with you",
			"What others see",
			"Your data",
		]) {
			await expect(canvas.getByRole("heading", { name })).toBeVisible();
		}
		for (const link of links) {
			const target = link.getAttribute("href")?.slice(1) ?? "";
			await expect(document.getElementById(target)).toHaveAttribute("tabindex", "-1");
		}
		if (compact) {
			await userEvent.keyboard("{Escape}");
		}
	},
});

export const EmailNotConfigured = meta.story({
	args: {
		...Default.input.args,
		emailPreferencesProps: {
			...meta.input.args.emailPreferencesProps,
			state: {
				...emailReady,
				preferences: {
					...emailReady.preferences,
					productFeedbackUpdates: false,
					deliveryConfigured: false,
				},
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("region", { name: "Email notifications" })).toBeNull();
	},
});

/** These independent choices can both be off while email and Slack stay on. */
export const CommentsAndResearchOff = meta.story({
	args: {
		...Default.input.args,
		practiceFeedbackProps: {
			...Default.input.args.practiceFeedbackProps,
			practiceFeedbackDeliveryEnabled: false,
		},
		researchProps: { ...Default.input.args.researchProps, participateInResearch: false },
	},
});

export const Loading = meta.story({
	args: {
		...Default.input.args,
		practiceFeedbackProps: { ...Default.input.args.practiceFeedbackProps, loading: true },
		timeZoneProps: { ...timeZoneProps, loading: true },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Comments on your work" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(
			canvas.getByRole("switch", { name: "Allow research use of my data" }),
		).not.toHaveAttribute("aria-disabled", "true");
		await expect(canvas.getByText("The Octocat")).toBeVisible();
		await expect(canvas.queryByRole("list", { name: "Loading connected accounts…" })).toBeNull();
		const aiChoice = within(canvas.getByRole("region", { name: "Your AI choice" }));
		await expect(aiChoice.queryByText("Loading…")).toBeNull();
	},
});

/**
 * Practice feedback and time zone share one request. You can still withdraw from research if it fails.
 */
export const PreferencesUnavailable = meta.story({
	args: {
		...Default.input.args,
		settingsError: true,
		onRetrySettings: fn(),
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(
			canvas.getByText("We could not load your practice feedback settings."),
		).toBeVisible();
		await expect(canvas.getByRole("region", { name: "Time zone" })).toBeVisible();
		await expect(canvas.getByText("We could not load your time zone.")).toBeVisible();
		await expect(canvas.queryByRole("switch", { name: "Comments on your work" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.onRetrySettings).toHaveBeenCalledOnce();
		await userEvent.click(canvas.getByRole("switch", { name: "Allow research use of my data" }));
		await expect(args.researchProps.onToggleResearch).toHaveBeenCalledWith(false);
	},
});

export const OptionalSectionsHidden = meta.story({
	args: {
		...Default.input.args,
		showResearchSection: false,
		showSlackPreferencesSection: false,
	},
	play: async ({ canvas }) => {
		const nav = within(canvas.getByRole("navigation", { name: "Settings sections" }));
		await expect(nav.queryByRole("link", { name: "Research participation" })).toBeNull();
		await expect(nav.queryByRole("link", { name: "Slack" })).toBeNull();
		await expect(canvas.queryByRole("region", { name: "Research participation" })).toBeNull();
	},
});

/** The Browser assistant setting shows only when the route passes it, after the AI choice. */
export const BrowserAssistantShown = meta.story({
	args: {
		...Default.input.args,
		browserAssistantProps: { granted: false, onGrantedChange: fn() },
	},
	play: async ({ canvas }) => {
		const preferences = canvas.getByRole("region", { name: "Browser assistant" });
		await expect(
			within(preferences).getByRole("switch", {
				name: "Let this browser’s assistant use Hephaestus pages",
			}),
		).not.toBeChecked();
	},
});

/** Under No AI, while the feature is off, or in a browser without an assistant: no setting at all. */
export const BrowserAssistantHidden = meta.story({
	args: Default.input.args,
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("region", { name: "Browser assistant" })).toBeNull();
		await expect(
			canvas.queryByRole("switch", { name: "Let this browser’s assistant use Hephaestus pages" }),
		).toBeNull();
	},
});

export const MobileReflow = meta.story({
	...Default.input,
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await expectNoPageOverflow();
		const trigger = canvas.getByRole("button", { name: "Jump to a section" });
		await userEvent.click(trigger);
		const link = await screen.findByRole("menuitem", { name: "Active sessions" });
		await expect(link).toHaveAttribute("href", "#sessions");
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(trigger).toHaveFocus());
		canvas.getByRole("region", { name: "Research participation" }).scrollIntoView();
		await waitFor(async () =>
			expect(trigger.getBoundingClientRect().top).toBeGreaterThanOrEqual(0),
		);
		await userEvent.click(trigger);
		await expect(
			await screen.findByRole("menuitem", { name: "Research participation" }),
		).toHaveAttribute("aria-current", "location");
		await userEvent.keyboard("{Escape}");
	},
});
