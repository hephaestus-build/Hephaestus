import { useId } from "react";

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

import { TimeZoneCombobox } from "./TimeZoneCombobox";

export type WeeklyDigestSectionState =
	| { status: "loading" }
	| { status: "error"; error: unknown; onRetry: () => void }
	| {
			status: "ready";
			enabled: boolean;
			/** Hephaestus can answer in at least one of the account's workspaces. */
			available: boolean;
			/** The account's IANA time zone; absent means UTC. */
			timeZone?: string;
			zones: readonly string[];
			isPending: boolean;
			onToggle: (enabled: boolean) => void;
			onChangeTimeZone: (timeZone: string) => void;
	  };

export interface WeeklyDigestSectionProps {
	state: WeeklyDigestSectionState;
}

/** Whether the settings page offers the section: a digest can be written, or one is on to turn off. */
export function hasWeeklyDigest(state: WeeklyDigestSectionState): boolean {
	return state.status !== "ready" || state.available || state.enabled;
}

/**
 * The weekly digest: off until the developer turns it on, for every workspace where Hephaestus can
 * answer them. The time zone decides when the digest arrives.
 */
export function WeeklyDigestSection({ state }: WeeklyDigestSectionProps) {
	const id = useId();
	const showSpinner = usePendingSpinner(state.status === "ready" && state.isPending);
	const busy = state.status === "ready" && (state.isPending || showSpinner);
	return (
		<section className="space-y-4" aria-labelledby={`${id}-heading`}>
			<div className="space-y-1">
				<div className="flex flex-wrap items-center gap-x-3 gap-y-1">
					<h2 id={`${id}-heading`} className="text-xl font-semibold">
						Weekly digest
					</h2>
					<p role="status" className="flex items-center gap-2 text-sm text-muted-foreground">
						{showSpinner && (
							<>
								<Spinner />
								Saving…
							</>
						)}
					</p>
				</div>
				<p className="text-sm text-muted-foreground">
					Each Monday at 09:00 in your time zone, Hephaestus adds a weekly digest to your
					conversation with Hephaestus. It comes in each workspace where something happened. It
					lists the feedback that reached you and what changed on your Practice profile. A short
					note tells you it is ready, without its contents. It comes in Slack, or by email if you
					have not connected Slack there and Hephaestus can email you. Otherwise, the digest waits
					for you in Hephaestus. Quiet weeks send nothing.
				</p>
			</div>
			{state.status === "loading" && (
				<div className="flex items-center gap-4" aria-hidden>
					<div className="flex-1 space-y-2">
						<Skeleton className="h-4 w-32" />
						<Skeleton className="h-10 w-full" />
					</div>
					<Skeleton className="h-5 w-8" />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load your weekly digest choice"
					error={state.error}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && (
				<FieldGroup>
					{!state.available && (
						<p className="text-sm text-muted-foreground">
							Hephaestus cannot answer you in any of your workspaces now, so no weekly digest is
							written.
							{state.enabled && " You can still turn it off."}
						</p>
					)}
					<Field orientation="horizontal">
						<FieldContent>
							<FieldLabel htmlFor={`${id}-switch`}>Weekly digest</FieldLabel>
							<FieldDescription id={`${id}-switch-description`}>
								Off until you turn it on. You can also turn it off from its Slack note or email.
							</FieldDescription>
						</FieldContent>
						<Switch
							id={`${id}-switch`}
							aria-describedby={`${id}-switch-description`}
							checked={state.enabled}
							disabled={busy || (!state.available && !state.enabled)}
							aria-busy={state.isPending}
							data-agent-confirm="Turns the weekly digest on or off for your account."
							// The switch shows the saved value, so it refuses the change and asks for it instead.
							onCheckedChange={(checked, details) => {
								details.cancel();
								state.onToggle(checked);
							}}
						/>
					</Field>
					<Field orientation="responsive">
						<FieldContent>
							<FieldLabel htmlFor={`${id}-zone`}>Time zone</FieldLabel>
							<FieldDescription id={`${id}-zone-description`}>
								Your weekly digest arrives on Monday at 09:00 in this time zone.
							</FieldDescription>
						</FieldContent>
						<TimeZoneCombobox
							id={`${id}-zone`}
							aria-describedby={`${id}-zone-description`}
							value={state.timeZone ?? "UTC"}
							zones={state.zones}
							savesOnChange
							disabled={busy}
							onChange={state.onChangeTimeZone}
						/>
					</Field>
				</FieldGroup>
			)}
		</section>
	);
}
