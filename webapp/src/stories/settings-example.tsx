import { useLocation, useNavigate, useSearch } from "@tanstack/react-router";
import type { ReactNode } from "react";
import { fn } from "storybook/test";

import { AccountProfile } from "@/areas/accounts/settings/AccountProfile";
import { AiChoiceSection } from "@/areas/accounts/settings/AiChoiceSection";
import { DeleteAccountSetting } from "@/areas/accounts/settings/DeleteAccountSetting";
import { EmailPreferencesSection } from "@/areas/accounts/settings/EmailPreferencesSection";
import { ExportDataSetting } from "@/areas/accounts/settings/ExportDataSetting";
import { LeaveWorkspaceSection } from "@/areas/accounts/settings/LeaveWorkspaceSection";
import { LinkedAccountsSection } from "@/areas/accounts/settings/LinkedAccountsSection";
import { OperatorStatementSection } from "@/areas/accounts/settings/OperatorStatementSection";
import { PasskeySection } from "@/areas/accounts/settings/PasskeySection";
import { PracticeFeedbackSetting } from "@/areas/accounts/settings/PracticeFeedbackSetting";
import {
	ProductFeedbackSharingSetting,
	type ProductFeedbackSharingSettingProps,
} from "@/areas/accounts/settings/ProductFeedbackSharingSetting";
import { PublicActivitySetting } from "@/areas/accounts/settings/PublicActivitySetting";
import { ResearchSetting } from "@/areas/accounts/settings/ResearchSetting";
import { SessionsSection } from "@/areas/accounts/settings/SessionsSection";
import { SettingsDialog, type SettingsDialogProps } from "@/areas/accounts/settings/SettingsDialog";
import {
	SettingsGroup,
	SettingsRows,
	SettingsTargetContext,
} from "@/areas/accounts/settings/SettingsGroup";
import { SlackPreferencesSection } from "@/areas/accounts/settings/SlackPreferencesSection";
import { ThemeSetting } from "@/areas/accounts/settings/ThemeSetting";
import { TimeZoneSetting } from "@/areas/accounts/settings/TimeZoneSetting";
import type { MemberAiChoice } from "@/components/practice-vocabulary/data-handling-defs";
import {
	FIRST_SETTINGS_SECTION,
	SETTINGS,
	settingOf,
	settingsLink,
	type SettingId,
	type SettingsSectionId,
	settingsViewOf,
} from "@/lib/commands/settings-pages";
import { TIME_ZONES } from "@/lib/dates";

import { ada } from "./activity-story-data";
import { storySessions } from "./sessions-story-mock-data";
import { Stateful } from "./stateful";

/** Every setting that an account can have. */
export const ALL_SETTINGS = Object.keys(SETTINGS).filter((id): id is SettingId => id in SETTINGS);

const SHARING: ProductFeedbackSharingSettingProps["state"] = {
	status: "ready",
	sharing: {
		filesToGitHub: true,
		publicRepository: "example/hephaestus",
		allowPublic: true,
		mention: false,
		githubLogin: ada.login,
	},
	pending: false,
	onChange: fn(),
};

/** Each section as it is once everything has loaded. */
const PANES = {
	account: (
		<>
			<AccountProfile
				name={ada.reference.title ?? ada.login}
				username={ada.login}
				email="ada@example.org"
			/>
			<LinkedAccountsSection
				state={{ status: "ready" }}
				identities={[
					{
						id: 1,
						providerType: "GITHUB",
						use: "SIGN_IN",
						reference: ada.reference,
						canDisconnect: false,
						subject: "583231",
						username: ada.login,
						displayName: ada.reference.title ?? ada.login,
						lastLoginAt: new Date("2026-05-20T10:00:00Z"),
					},
				]}
				providers={[
					{
						registrationId: "github",
						displayName: "GitHub",
						providerType: "GITHUB",
						use: "SIGN_IN",
					},
					{
						registrationId: "gitlab",
						displayName: "GitLab",
						providerType: "GITLAB",
						use: "SIGN_IN",
					},
					{
						registrationId: "slack",
						displayName: "Slack",
						providerType: "SLACK",
						use: "LINK_ONLY",
					},
				]}
				linkedProviders={[{ type: "GITHUB", serverUrl: "https://api.github.com" }]}
				onLink={fn()}
				onUnlink={fn()}
			/>
			<LeaveWorkspaceSection
				state={{ status: "ready", workspaces: [{ slug: "orbit", name: "Orbit Labs" }] }}
				onLeave={fn(async () => undefined)}
				onDismissError={fn()}
			/>
			<SettingsGroup title="Your data">
				<ExportDataSetting
					state="idle"
					downloading={false}
					onRequest={fn()}
					onDownload={fn()}
					delivered={{ status: "ready", items: [] }}
					onDownloadDelivered={fn()}
				/>
				<DeleteAccountSetting
					available
					deleting={false}
					solelyOwned={{ status: "ready", items: [] }}
					onDelete={fn()}
					confirmation={{
						open: false,
						onOpenChange: fn(),
						state: { status: "ready", providers: [] },
						onSignIn: fn(),
					}}
				/>
			</SettingsGroup>
		</>
	),
	security: (
		<>
			<PasskeySection
				state={{
					status: "ready",
					passkeys: {
						assuranceEnforced: false,
						protectionEnabled: false,
						recoveryRequired: false,
						instanceAdminRequired: false,
						workspaceAdminRequired: false,
						verified: true,
						credentials: [{ id: "laptop", label: "Laptop" }],
					},
				}}
				supported
				onRegister={fn()}
				onVerify={fn()}
				onProtection={fn()}
				onRemove={fn()}
				onCreateRecoveryCodes={fn()}
				onRecover={fn()}
			/>
			<SessionsSection
				state={{
					status: "ready",
					sessions: storySessions,
					revokingSessionIds: new Set(),
					revokingOthers: false,
					onRevoke: fn(),
					onRevokeOthers: fn(),
				}}
			/>
		</>
	),
	general: (
		<SettingsRows>
			<Stateful<"system" | "light" | "dark"> initial="system">
				{(theme, setTheme) => <ThemeSetting theme={theme} onThemeChange={setTheme} />}
			</Stateful>
			<Stateful initial="Europe/Berlin">
				{(timeZone, setTimeZone) => (
					<TimeZoneSetting
						state={{
							status: "ready",
							timeZone,
							pending: false,
							saveFailed: false,
							onChange: setTimeZone,
						}}
						suggestedTimeZone="Europe/Berlin"
						zones={TIME_ZONES}
					/>
				)}
			</Stateful>
		</SettingsRows>
	),
	notifications: (
		<Stateful
			initial={{
				productFeedback: false,
				productFeedbackUpdates: true,
				workspaceAlerts: true,
				emailAvailable: true,
				deliveryConfigured: true,
			}}
		>
			{(preferences, setPreferences) => (
				<EmailPreferencesSection
					isAppAdmin={false}
					state={{
						status: "ready",
						preferences,
						pending: false,
						onChange: (patch) => setPreferences({ ...preferences, ...patch }),
					}}
				/>
			)}
		</Stateful>
	),
	ai: (
		<>
			<Stateful<MemberAiChoice> initial="CLOUD">
				{(choice, setChoice) => (
					<AiChoiceSection state={{ status: "ready", choice }} onChoose={setChoice} />
				)}
			</Stateful>
			<SettingsGroup title="Where AI can act">
				<Stateful<boolean> initial>
					{(enabled, setEnabled) => (
						<PracticeFeedbackSetting
							state={{ status: "ready", enabled, pending: false, onChange: setEnabled }}
						/>
					)}
				</Stateful>
			</SettingsGroup>
		</>
	),
	privacy: (
		<>
			<SettingsGroup title="What everyone can see">
				<Stateful<boolean> initial>
					{(visible, setVisible) => (
						<PublicActivitySetting
							state={{ status: "ready", visible, pending: false, onVisibleChange: setVisible }}
						/>
					)}
				</Stateful>
				<ProductFeedbackSharingSetting state={SHARING} />
			</SettingsGroup>
			<SlackPreferencesSection
				state={{ status: "ready", pending: false, onReload: fn() }}
				workspaces={[
					{
						workspaceSlug: "orbit",
						workspaceName: "Orbit Labs",
						slackTeamId: "T1",
						slackTeamName: "orbit-labs",
						channelMessagesAllowed: true,
						activeMonitoredChannelCount: 2,
						personalContext: { granted: false, termsVersion: 1 },
						removed: false,
						slackAccountConnected: true,
						bindingRevision: "revision-1",
					},
				]}
				isSlackLinked
				canConnectSlack
				onConnectSlack={fn()}
				onToggleChannelMessages={fn()}
				onRevokePersonalContext={fn()}
			/>
			<Stateful<boolean> initial={false}>
				{(participates, setParticipates) => (
					<ResearchSetting
						state={{ status: "ready" }}
						organization="Example University"
						participateInResearch={participates}
						onToggleResearch={setParticipates}
					/>
				)}
			</Stateful>
			<OperatorStatementSection
				state={{
					status: "ready",
					statement: {
						name: "Example University",
						statementUrl: "https://example.org/operator",
						supportResources: "Ask the service desk: https://example.org/help",
					},
				}}
			/>
		</>
	),
} satisfies Record<SettingsSectionId, ReactNode>;

export interface SettingsExampleProps extends Partial<
	Pick<SettingsDialogProps, "available" | "children" | "finalFocus">
> {
	onClose?: () => void;
}

/**
 * The settings dialog, which follows the `settings` parameter of the story's address as in the app.
 * `children` replaces what a section shows, such as for a failed read.
 */
export function SettingsExample({
	available = ALL_SETTINGS,
	finalFocus,
	onClose,
	children,
}: SettingsExampleProps) {
	const requested = settingsViewOf(useSearch({ strict: false }).settings);
	const { hash, maskedLocation, state } = useLocation();
	const navigate = useNavigate();
	const depth = state.settingsDepth ?? 0;
	const view = requested ?? "menu";
	const section = view === "menu" ? FIRST_SETTINGS_SECTION : view;
	const target = settingOf(maskedLocation?.hash ?? hash);
	return (
		<SettingsDialog
			open={requested !== undefined}
			view={view}
			available={available}
			linkTo={(next, setting) => settingsLink(next, setting, depth)}
			onBack={() => {
				void navigate({ ...settingsLink("menu", undefined, depth) });
			}}
			onClose={() => {
				onClose?.();
				void navigate({
					to: ".",
					search: (previous) => ({ ...previous, settings: undefined }),
					resetScroll: false,
				});
			}}
			finalFocus={finalFocus}
		>
			<SettingsTargetContext value={target && { id: target, visit: state.__TSR_key ?? "" }}>
				{children ?? PANES[section]}
			</SettingsTargetContext>
		</SettingsDialog>
	);
}
