import { useId } from "react";

import { TimeZoneSelect } from "@/components/patterns/forms/TimeZoneSelect";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Spinner } from "@/components/ui/spinner";
import { SETTINGS } from "@/lib/commands/settings-pages";
import { timeZoneLabel } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { usePendingSpinner } from "@/lib/use-pending-spinner";

import { SettingArrival, SettingSkeleton, SettingsRow } from "./SettingsGroup";

export interface TimeZoneSettingProps {
	state: PanelState<{
		/** The account's saved IANA time zone. Absent means none is saved, and Hephaestus uses UTC. */
		timeZone?: string;
		pending: boolean;
		/** The last save failed. */
		saveFailed: boolean;
		onChange: (timeZone: string) => void;
	}>;
	/** The zone this browser reports. It is offered, never saved on its own. */
	suggestedTimeZone: string;
	zones: readonly string[];
}

/** The zone for the dates in the conversation and in a role-change email. */
export function TimeZoneSetting({ state, suggestedTimeZone, zones }: TimeZoneSettingProps) {
	const id = useId();
	const pending = state.status === "ready" && state.pending;
	const showSpinner = usePendingSpinner(pending);
	if (state.status === "loading") {
		return <SettingSkeleton id="time-zone" />;
	}
	if (state.status === "error") {
		return <QueryErrorAlert title="We could not load your time zone" {...state} />;
	}
	const { timeZone, saveFailed, onChange } = state;
	const busy = pending || showSpinner;
	const suggestion = timeZoneLabel(suggestedTimeZone);
	const offerSuggestion = timeZone === undefined && suggestedTimeZone !== "UTC";
	return (
		<div id="time-zone" aria-busy={pending} className="relative scroll-mt-4 space-y-2">
			<SettingArrival id="time-zone" />
			<SettingsRow
				label={<label htmlFor={`${id}-zone`}>{SETTINGS["time-zone"].label}</label>}
				description={
					<>
						For the dates in new answers and in emails.
						{offerSuggestion && (
							<>
								{" "}
								Your browser uses {suggestion}.{" "}
								<Button
									variant="link"
									size="inline"
									className="text-current underline"
									disabled={busy}
									data-agent-confirm={`Saves ${suggestion} as your time zone.`}
									onClick={() => onChange(suggestedTimeZone)}
								>
									Use {suggestion}
								</Button>
							</>
						)}
					</>
				}
			>
				<TimeZoneSelect
					id={`${id}-zone`}
					value={timeZone ?? "UTC"}
					zones={zones}
					savesOnChange
					disabled={busy}
					onChange={onChange}
				/>
			</SettingsRow>
			<p
				role="status"
				className="flex items-center gap-2 text-sm text-muted-foreground empty:hidden"
			>
				{showSpinner && (
					<>
						<Spinner />
						Saving…
					</>
				)}
			</p>
			{saveFailed && (
				<p className="text-sm text-destructive" role="alert">
					We could not save your time zone. Try again.
				</p>
			)}
		</div>
	);
}
