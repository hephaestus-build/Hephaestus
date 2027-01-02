import { useLocation, useNavigate, useSearch } from "@tanstack/react-router";
import type { ReactNode } from "react";
import { fn } from "storybook/test";
import { linkedAccountLabels } from "@/domain/items/identity-labels";

import { searchableSettings } from "@/app/settings/searchable-settings";
import { AccountProfile } from "@/areas/accounts/account/settings/AccountProfile";
import { AiChoiceSection } from "@/areas/accounts/account/settings/AiChoiceSection";
import { DeleteAccountSetting } from "@/areas/accounts/account/settings/DeleteAccountSetting";
import { ExportDataSetting } from "@/areas/accounts/account/settings/ExportDataSetting";
import { LeaveWorkspaceSection } from "@/areas/accounts/account/settings/LeaveWorkspaceSection";
import { LinkedAccountsSection } from "@/areas/accounts/account/settings/LinkedAccountsSection";
import { OperatorStatementSection } from "@/areas/accounts/account/settings/OperatorStatementSection";
import { PasskeySection } from "@/areas/accounts/account/settings/PasskeySection";
import { PracticeFeedbackSetting } from "@/areas/accounts/account/settings/PracticeFeedbackSetting";
import { ResearchSetting } from "@/areas/accounts/account/settings/ResearchSetting";
import {
	SettingsDialog,
	type SettingsDialogProps,
} from "@/areas/accounts/account/settings/SettingsDialog";
import { SlackPreferencesSection } from "@/areas/accounts/account/settings/SlackPreferencesSection";
import { ThemeSetting } from "@/areas/accounts/account/settings/ThemeSetting";
import { TimeZoneSetting } from "@/areas/accounts/account/settings/TimeZoneSetting";
import { SessionsSection } from "@/areas/accounts/sessions/SessionsSection";
import type { MemberAiChoice } from "@/domain/accounts/member-ai-choice";
import {
	FIRST_SETTINGS_SECTION,
	settingPlace,
	settingsLink,
	type SettingsSectionId,
	settingsViewOf,
} from "@/domain/navigation/settings-pages";
import { TIME_ZONES } from "@/lib/dates";
import { EmailPreferencesSection } from "@/modules/notifications/subscriptions/EmailPreferencesSection";
import {
	SettingsGroup,
	SettingsRows,
	SettingsTargetContext,
} from "@/modules/platform/navigation/shared/SettingsGroup";

import { ada } from "@/stories/activity-story-data";
import { storySessions } from "@/stories/sessions-story-mock-data";
import { Stateful } from "@/stories/stateful";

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
				identityLabels={linkedAccountLabels}
				state={{ status: "ready" }}
				identities={[
					{
						id: 1,
						serverId: 11,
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
						serverId: 11,
						providerType: "GITHUB",
						use: "SIGN_IN",
					},
					{
						registrationId: "gitlab",
						displayName: "GitLab",
						serverId: 12,
						providerType: "GITLAB",
						use: "SIGN_IN",
					},
					{
						registrationId: "slack",
						displayName: "Slack",
						serverId: 14,
						providerType: "SLACK",
						use: "LINK_ONLY",
					},
				]}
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
				workspaceAlerts: true,
				emailAvailable: true,
				deliveryConfigured: true,
			}}
		>
			{(preferences, setPreferences) => (
				<EmailPreferencesSection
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
			<SlackPreferencesSection
				title="Slack messages"
				state={{ status: "ready", pending: false, onReload: fn() }}
				workspaces={[
					{
						workspaceSlug: "orbit",
						workspaceName: "Orbit Labs",
						slackTeamId: "T1",
						slackTeamName: "orbit-labs",
						channelMessagesAllowed: true,
						activeMonitoredChannelCount: 2,
						directMessagesAllowed: false,
						removed: false,
						slackAccountConnected: true,
						bindingRevision: "revision-1",
					},
				]}
				isSlackLinked
				canConnectSlack
				onConnectSlack={fn()}
				onToggleChannelMessages={fn()}
				onToggleDirectMessages={fn()}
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
	available = searchableSettings,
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
	const target = settingPlace(maskedLocation?.hash ?? hash)?.id;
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
