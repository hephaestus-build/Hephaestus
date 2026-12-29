import type { NotificationPreferences, UpdateNotificationPreferences } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldGroup,
	FieldLabel,
} from "@/components/ui/field";
import { Skeleton } from "@/components/ui/skeleton";
import { Spinner } from "@/components/ui/spinner";
import { Switch } from "@/components/ui/switch";
import { usePendingSpinner } from "@/lib/use-pending-spinner";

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
		label: "Your product feedback updates",
		confirm: "Turns emails about changes to your product feedback on or off for your account.",
		description:
			"Get an email when the GitHub issue for your product feedback changes. These emails are on by default.",
	},
	{
		key: "workspaceAlerts",
		label: "Workspace connection alerts",
		confirm:
			"Turns emails about workspace connections that need attention or recover on or off for your account.",
		description:
			"Get an email when a connection in a workspace you administer needs attention, such as a refused or expiring token, and when it recovers. These emails are on by default.",
	},
	{
		key: "productFeedback",
		label: "New product feedback",
		confirm: "Turns emails about new product feedback on or off for your account.",
		description:
			"Get an email when new product feedback arrives. Review it in the private instance-admin inbox. These emails are off by default.",
	},
] as const;

/** Without email delivery no choice can send, so a stored "on" is not shown as one. */
export function hasEmailPreferences(state: EmailPreferencesState) {
	return state.status !== "ready" || state.preferences.deliveryConfigured;
}

export function EmailPreferencesSection({ state, isAppAdmin }: EmailPreferencesSectionProps) {
	const showSpinner = usePendingSpinner(state.status === "ready" && state.pending);
	const busy = state.status === "ready" && (state.pending || showSpinner);
	const visibleChoices = choices.filter(
		(choice) =>
			choice.key !== "productFeedback" ||
			isAppAdmin ||
			(state.status === "ready" && state.preferences[choice.key]),
	);

	if (!hasEmailPreferences(state)) {
		return null;
	}

	const change = (patch: Partial<UpdateNotificationPreferences>) => {
		if (state.status !== "ready" || busy) {
			return;
		}
		state.onChange(patch);
	};

	return (
		<Section
			title="Email notifications"
			size="lg"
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
			description="These settings do not affect essential account emails, such as confirmation when you delete your account."
		>
			{state.status === "loading" && (
				<div className="space-y-5" aria-hidden>
					{visibleChoices.map((choice) => (
						<div key={choice.key} className="flex items-center gap-4">
							<div className="flex-1 space-y-2">
								<Skeleton className="h-4 w-48" />
								<Skeleton className="h-10 w-full" />
							</div>
							<Skeleton className="h-5 w-8" />
						</div>
					))}
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load your email choices"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && (
				<>
					{!isAppAdmin && state.preferences.productFeedback && (
						<p className="text-sm text-muted-foreground">
							Admin emails are paused because you’re no longer an instance admin. You can still
							unsubscribe.
						</p>
					)}
					{!state.preferences.emailAvailable && (
						<p className="text-sm text-muted-foreground">
							To receive more notifications, connect a sign-in provider with a verified email
							address. You can still unsubscribe.
						</p>
					)}
					<FieldGroup>
						{visibleChoices.map((choice) => (
							<Field key={choice.key} orientation="horizontal">
								<FieldContent>
									<FieldLabel>{choice.label}</FieldLabel>
									<FieldDescription>{choice.description}</FieldDescription>
								</FieldContent>
								<Switch
									checked={state.preferences[choice.key]}
									disabled={
										busy || (!state.preferences.emailAvailable && !state.preferences[choice.key])
									}
									aria-busy={state.pending}
									data-agent-confirm={choice.confirm}
									onCheckedChange={(checked, details) => {
										// The switch shows the server's answer, so it stays where it is until the save returns.
										details.cancel();
										change({ [choice.key]: checked });
									}}
								/>
							</Field>
						))}
					</FieldGroup>
				</>
			)}
		</Section>
	);
}
