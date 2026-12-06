import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { TIME_ZONES } from "@/lib/dates";
import { AuthProvider } from "@/runtime/auth/AuthContext";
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
		workspaceAlerts: false,
		emailAvailable: true,
		deliveryConfigured: true,
		weeklyDigest: false,
		weeklyDigestAvailable: true,
	},
	pending: false,
	onChange: fn(),
};

const meta = preview.meta({
	component: SettingsPage,
	args: {
		emailPreferencesProps: { isAppAdmin: false, state: emailReady },
		weeklyDigestProps: {
			state: {
				status: "ready",
				enabled: true,
				available: true,
				timeZone: "Europe/Berlin",
				zones: TIME_ZONES,
				pending: false,
				onToggle: fn(),
				onChangeTimeZone: fn(),
			},
		},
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
		hostGrantsProps: {
			state: { status: "ready", grants: [], revokingIds: new Set<string>(), onRevoke: fn() },
		},
		leaveWorkspaceProps: {
			workspaces: [{ slug: "hephaestustest", name: "Hephaestus Test" }],
			onLeave: fn(async () => undefined),
			onDismissError: fn(),
		},
	},
	parameters: {
		layout: "fullscreen",
	},
	decorators: [
		withStandardPage,
		(Story) => (
			<AuthProvider>
				<Story />
			</AuthProvider>
		),
	],
	tags: ["autodocs"],
});

const defaultLinkedAccountsProps = {
	pending: false,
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
	retryPending: false,
	choice: "CLOUD",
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
		onDelete: fn(),
		confirmation: {
			open: false,
			onOpenChange: fn(),
			providers: [],
			loading: false,
			error: false,
			onSignIn: fn(),
			retrying: false,
			onRetry: fn(),
		},
	},
} satisfies SettingsPageProps["dangerZoneProps"];

const supportSharesProps = {
	state: { status: "ready", shares: [] },
	onRevoke: fn(),
} satisfies SettingsPageProps["supportSharesProps"];

const operatorStatementProps = {
	state: { status: "ready", statement: { name: "Example University", notEmployer: true } },
} satisfies SettingsPageProps["operatorStatementProps"];

const defaultSlackPreferencesProps = {
	pending: false,
	workspaces: [
		{
			workspaceSlug: "hephaestustest",
			workspaceName: "Hephaestus Test",
			slackTeamId: "T1",
			slackTeamName: "hephaestus-test",
			channelMessagesAllowed: true,
			activeMonitoredChannelCount: 2,
			personalContext: { granted: false, termsVersion: 1 },
			paused: false,
		},
	],
	isSlackLinked: true,
	canConnectSlack: true,
	onConnectSlack: fn(),
	onToggleChannelMessages: fn(),
	onGrantPersonalContext: fn(),
	onRevokePersonalContext: fn(),
};

export const Default = meta.story({
	args: {
		practiceFeedbackProps: {
			practiceFeedbackDeliveryEnabled: true,
			onTogglePracticeFeedback: fn(),
		},
		showResearchSection: true,
		researchProps: {
			pending: false,
			organization: "AET",
			participateInResearch: true,
			onToggleResearch: fn(),
		},
		aiChoiceProps: defaultAiChoiceProps,
		publicActivityProps: defaultPublicActivityProps,
		linkedAccountsProps: defaultLinkedAccountsProps,
		slackPreferencesProps: defaultSlackPreferencesProps,
		supportSharesProps,
		operatorStatementProps,
		dangerZoneProps,
		loading: false,
	},
	play: async ({ canvas }) => {
		// Each link leads to a group that is on the page; no passkeys are passed here, so none is listed.
		const nav = within(canvas.getByRole("navigation", { name: "Settings sections" }));
		const links = nav.getAllByRole("link");
		await expect(links.map((link) => link.textContent)).toStrictEqual([
			"Connected accounts",
			"Preferences",
			"Research participation",
			"Workspaces",
			"Support shares",
			"Who runs this server",
			"Danger zone",
		]);
		for (const link of links) {
			const target = link.getAttribute("href")?.slice(1) ?? "";
			await expect(document.getElementById(target)).not.toBeNull();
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

export const AllTogglesDisabled = meta.story({
	args: {
		practiceFeedbackProps: {
			practiceFeedbackDeliveryEnabled: false,
			onTogglePracticeFeedback: fn(),
		},
		showResearchSection: true,
		researchProps: {
			pending: false,
			organization: "AET",
			participateInResearch: false,
			onToggleResearch: fn(),
		},
		aiChoiceProps: defaultAiChoiceProps,
		publicActivityProps: defaultPublicActivityProps,
		linkedAccountsProps: defaultLinkedAccountsProps,
		slackPreferencesProps: defaultSlackPreferencesProps,
		supportSharesProps,
		operatorStatementProps,
		dangerZoneProps,
		loading: false,
	},
});

export const Loading = meta.story({
	args: {
		practiceFeedbackProps: {
			practiceFeedbackDeliveryEnabled: true,
			onTogglePracticeFeedback: fn(),
		},
		showResearchSection: true,
		researchProps: {
			pending: false,
			organization: "AET",
			participateInResearch: true,
			onToggleResearch: fn(),
		},
		aiChoiceProps: defaultAiChoiceProps,
		publicActivityProps: defaultPublicActivityProps,
		linkedAccountsProps: defaultLinkedAccountsProps,
		slackPreferencesProps: defaultSlackPreferencesProps,
		supportSharesProps,
		operatorStatementProps,
		dangerZoneProps,
		loading: true,
	},
	play: async ({ canvas }) => {
		// Only the setting the preferences read holds waits on it: every other section has its read.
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
 * The preferences read failed. Only the setting it holds gives way to Retry: the research choice is
 * read on its own, so it can still be withdrawn.
 */
export const PreferencesUnavailable = meta.story({
	args: {
		...Default.input.args,
		settingsError: true,
		onRetrySettings: fn(),
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(
			canvas.getByText(
				"We could not load your preferences, so your practice feedback setting is not shown.",
			),
		).toBeVisible();
		await expect(canvas.queryByRole("switch", { name: "Comments on your work" })).toBeNull();
		await userEvent.click(canvas.getByRole("switch", { name: "Allow research use of my data" }));
		await expect(args.researchProps.onToggleResearch).toHaveBeenCalledWith(false);
	},
});

export const ResearchHidden = meta.story({
	args: {
		practiceFeedbackProps: {
			practiceFeedbackDeliveryEnabled: true,
			onTogglePracticeFeedback: fn(),
		},
		showResearchSection: false,
		researchProps: {
			pending: false,
			organization: "AET",
			participateInResearch: true,
			onToggleResearch: fn(),
		},
		aiChoiceProps: defaultAiChoiceProps,
		publicActivityProps: defaultPublicActivityProps,
		linkedAccountsProps: defaultLinkedAccountsProps,
		slackPreferencesProps: defaultSlackPreferencesProps,
		supportSharesProps,
		operatorStatementProps,
		dangerZoneProps,
		loading: false,
	},
	play: async ({ canvas }) => {
		// No research on this instance: neither the section nor a link to it.
		const nav = within(canvas.getByRole("navigation", { name: "Settings sections" }));
		await expect(nav.queryByRole("link", { name: "Research participation" })).toBeNull();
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
	play: expectNoPageOverflow,
});
