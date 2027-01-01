import type { NotificationPreferences, UpdateNotificationPreferences } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Spinner } from "@/components/ui/spinner";
import { projectHost } from "@/domain/integrations/tool-navigation";
import { SETTINGS } from "@/domain/navigation/settings-pages";
import { usePendingSpinner } from "@/lib/use-pending-spinner";

import { SettingSkeleton, SettingsGroup, SettingSwitch } from "./SettingsGroup";

type EmailPreferencesState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			preferences: Omit<NotificationPreferences, "etag">;
			pending: boolean;
			/** Reports the choice that changed; the route keeps the others as they are. */
			onChange: (patch: Partial<UpdateNotificationPreferences>) => void;
	  };

export interface EmailPreferencesSectionProps {
	state: EmailPreferencesState;
	isAppAdmin: boolean;
}

const choices = [
	{
		key: "productFeedbackUpdates",
		label: "Updates on your product feedback",
		confirm: "Turns emails about changes to your product feedback on or off for your account.",
		description: `When your report about Hephaestus becomes a ${projectHost.name} issue, gets a public comment, changes visibility, closes or reopens.`,
	},
	{
		key: "workspaceAlerts",
		label: "Connection alerts",
		confirm:
			"Turns emails about workspace connections that need attention or recover on or off for your account.",
		description:
			"When a connection in a workspace you administer needs attention, such as a refused or expiring token, and when it recovers.",
	},
	{
		key: "productFeedback",
		label: "Product feedback inbox",
		confirm:
			"Turns emails about new product feedback and report cleanup on or off for your account.",
		description: `When someone sends product feedback or a maintainer needs to act on a ${projectHost.name} issue after a report is erased.`,
	},
] as const;

export function EmailPreferencesSection({ state, isAppAdmin }: EmailPreferencesSectionProps) {
	const showSpinner = usePendingSpinner(state.status === "ready" && state.pending);
	const busy = state.status === "ready" && (state.pending || showSpinner);
	const visibleChoices = choices.filter(
		(choice) =>
			choice.key !== "productFeedback" ||
			isAppAdmin ||
			(state.status === "ready" && state.preferences[choice.key]),
	);
	const canSend = state.status === "ready" && state.preferences.deliveryConfigured;
	let description: string | undefined;
	if (state.status === "ready" && !canSend) {
		description = "This server does not send emails.";
	} else if (state.status === "ready") {
		description = "These choices do not affect feedback from practice reviews.";
		if (state.preferences.emailAvailable) {
			description +=
				" Emails about account security, role changes and closed workspaces are not optional.";
		}
	}

	return (
		<SettingsGroup
			id="email"
			title={SETTINGS.email.label}
			titleHidden
			aria-busy={state.status === "loading"}
			actions={
				<p role="status" className="flex items-center gap-2 text-sm text-muted-foreground">
					{showSpinner && state.status === "ready" && (
						<>
							<Spinner />
							Saving email choices…
						</>
					)}
				</p>
			}
			description={description}
			notice={
				<>
					{state.status === "error" && (
						<QueryErrorAlert title="We could not load your email choices" {...state} />
					)}
					{canSend && <EmailLimits preferences={state.preferences} isAppAdmin={isAppAdmin} />}
				</>
			}
		>
			{state.status === "loading" &&
				visibleChoices.map((choice) => <SettingSkeleton key={choice.key} />)}
			{state.status === "ready" &&
				canSend &&
				visibleChoices.map((choice) => (
					<SettingSwitch
						key={choice.key}
						label={choice.label}
						description={choice.description}
						checked={state.preferences[choice.key]}
						onChange={(checked) => {
							if (!busy) {
								state.onChange({ [choice.key]: checked });
							}
						}}
						loading={state.pending}
						disabled={busy || (!state.preferences.emailAvailable && !state.preferences[choice.key])}
						data-agent-confirm={choice.confirm}
					/>
				))}
		</SettingsGroup>
	);
}

/** Why a choice cannot be turned on, or does not send although it is on. */
function EmailLimits({
	preferences,
	isAppAdmin,
}: {
	preferences: Omit<NotificationPreferences, "etag">;
	isAppAdmin: boolean;
}) {
	return (
		<>
			{!isAppAdmin && preferences.productFeedback && (
				<p className="text-sm text-muted-foreground">
					Product feedback inbox emails are paused because you’re no longer an instance admin. You
					can still turn them off.
				</p>
			)}
			{!preferences.emailAvailable && (
				<p className="text-sm text-muted-foreground">
					To turn on more emails, connect an account that has a verified email address. You can
					still turn emails off.
				</p>
			)}
		</>
	);
}
