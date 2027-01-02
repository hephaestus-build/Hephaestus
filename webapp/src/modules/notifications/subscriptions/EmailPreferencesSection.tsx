import type { NotificationPreferences, UpdateNotificationPreferences } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Spinner } from "@/components/ui/spinner";
import { SETTINGS } from "@/domain/navigation/settings-pages";
import { usePendingSpinner } from "@/lib/use-pending-spinner";

import {
	SettingSkeleton,
	SettingsGroup,
	SettingSwitch,
} from "@/modules/platform/navigation/shared/SettingsGroup";

type EmailPreferencesState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			preferences: Omit<NotificationPreferences, "etag">;
			pending: boolean;
			onChange: (preferences: UpdateNotificationPreferences) => void;
	  };

export interface EmailPreferencesSectionProps {
	state: EmailPreferencesState;
}

const choice = {
	label: "Connection alerts",
	confirm:
		"Turns emails about workspace connections that need attention or recover on or off for your account.",
	description:
		"When a connection in a workspace you administer needs attention, such as a refused or expiring token, and when it recovers.",
};
export function EmailPreferencesSection({ state }: EmailPreferencesSectionProps) {
	const showSpinner = usePendingSpinner(state.status === "ready" && state.pending);
	const canSend = state.status === "ready" && state.preferences.deliveryConfigured;
	let description: string | undefined;
	if (state.status === "ready" && !canSend) {
		description = "This server does not send emails.";
	} else if (state.status === "ready") {
		description = "These alerts do not affect feedback from practice reviews.";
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
					{canSend && !state.preferences.emailAvailable && (
						<p className="text-sm text-muted-foreground">
							To turn on connection alerts, connect an account that has a verified email address.
							You can still turn alerts off.
						</p>
					)}
				</>
			}
		>
			{state.status === "loading" && <SettingSkeleton />}
			{state.status === "ready" && canSend && (
				<SettingSwitch
					label={choice.label}
					description={choice.description}
					checked={state.preferences.workspaceAlerts}
					onChange={(checked) => state.onChange({ workspaceAlerts: checked })}
					// A disabled switch would lose the keyboard focus while the choice is saved.
					pending={state.pending || showSpinner}
					disabled={
						!state.pending &&
						!state.preferences.emailAvailable &&
						!state.preferences.workspaceAlerts
					}
					data-agent-confirm={choice.confirm}
				/>
			)}
		</SettingsGroup>
	);
}
