import { useId } from "react";

import type { NotificationPreferences, UpdateNotificationPreferences } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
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

export type EmailNotificationChoices = UpdateNotificationPreferences;

type EmailPreferencesState =
	| { status: "loading" }
	| { status: "error"; error: unknown; onRetry: () => void }
	| {
			status: "ready";
			preferences: Omit<NotificationPreferences, "etag">;
			isPending: boolean;
			/** Reports the choice that changed; the route keeps the others as they are. */
			onChange: (patch: Partial<EmailNotificationChoices>) => void;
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
			"Turns emails about lost and recovered workspace connections on or off for your account.",
		description:
			"Get an email when Slack access is revoked or GitHub access is suspended in a workspace you administer, and when access recovers.",
	},
	{
		key: "productFeedback",
		label: "New product feedback",
		confirm: "Turns emails about new product feedback on or off for your account.",
		description:
			"Get an email when new product feedback arrives. Review it in the private instance-admin inbox.",
	},
] as const;

export function hasEmailPreferences(state: EmailPreferencesState) {
	return (
		state.status !== "ready" ||
		state.preferences.deliveryConfigured ||
		choices.some((choice) => state.preferences[choice.key])
	);
}

export function EmailPreferencesSection({ state, isAppAdmin }: EmailPreferencesSectionProps) {
	const id = useId();
	const showSpinner = usePendingSpinner(state.status === "ready" && state.isPending);
	const busy = state.status === "ready" && (state.isPending || showSpinner);
	const optOutOnly = state.status === "ready" && !state.preferences.deliveryConfigured;
	const visibleChoices = choices.filter((choice) => {
		if (optOutOnly) {
			return state.preferences[choice.key];
		}
		return (
			choice.key !== "productFeedback" ||
			isAppAdmin ||
			(state.status === "ready" && state.preferences[choice.key])
		);
	});

	if (!hasEmailPreferences(state)) {
		return null;
	}

	const change = (patch: Partial<EmailNotificationChoices>) => {
		if (state.status !== "ready" || busy) {
			return;
		}
		state.onChange(patch);
	};

	return (
		<section className="space-y-4" aria-labelledby={`${id}-heading`}>
			<div className="space-y-1">
				<div className="flex flex-wrap items-center gap-x-3 gap-y-1">
					<h2 id={`${id}-heading`} className="text-xl font-semibold">
						Email notifications
					</h2>
					<p role="status" className="flex items-center gap-2 text-sm text-muted-foreground">
						{showSpinner && state.status === "ready" && (
							<>
								<Spinner />
								Saving email choices…
							</>
						)}
					</p>
				</div>
				<p className="text-sm text-muted-foreground">
					{optOutOnly
						? "You can turn off your existing email subscriptions below."
						: "Updates on your own product feedback are on by default. Other optional emails are off until you choose to receive them. You can turn each kind off at any time. Essential account emails, such as account-deletion confirmations, are separate."}
				</p>
			</div>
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
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && (
				<>
					{!optOutOnly && !isAppAdmin && state.preferences.productFeedback && (
						<p className="text-sm text-muted-foreground">
							You can turn off your previous instance admin subscriptions here. They do not send
							while you lack instance admin access.
						</p>
					)}
					{!optOutOnly && !state.preferences.emailAvailable && (
						<p className="text-sm text-muted-foreground">
							Your account has no verified email address. A connected sign-in provider must supply
							one before you can turn on more emails. You can still turn off existing subscriptions.
							Changing these choices does not add or verify an address.
						</p>
					)}
					<FieldGroup>
						{visibleChoices.map((choice) => (
							<Field key={choice.key} orientation="horizontal">
								<FieldContent>
									<FieldLabel htmlFor={`${id}-${choice.key}`}>{choice.label}</FieldLabel>
									<FieldDescription id={`${id}-${choice.key}-description`}>
										{choice.description}
									</FieldDescription>
								</FieldContent>
								<Switch
									id={`${id}-${choice.key}`}
									aria-describedby={`${id}-${choice.key}-description`}
									checked={state.preferences[choice.key]}
									disabled={
										busy || (!state.preferences.emailAvailable && !state.preferences[choice.key])
									}
									aria-busy={state.isPending}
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
		</section>
	);
}
