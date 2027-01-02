import { useId } from "react";

import { TimeZoneSelect } from "@/components/patterns/forms/TimeZoneSelect";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { SETTINGS } from "@/domain/navigation/settings-pages";
import { timeZoneLabel } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";

import { SettingField, SettingSkeleton } from "@/modules/platform/navigation/shared/SettingsGroup";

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
	if (state.status === "loading") {
		return <SettingSkeleton id="time-zone" />;
	}
	if (state.status === "error") {
		return <QueryErrorAlert title="We could not load your time zone" {...state} />;
	}
	const { timeZone, pending, saveFailed, onChange } = state;
	const suggestion = timeZoneLabel(suggestedTimeZone);
	const offerSuggestion = timeZone === undefined && suggestedTimeZone !== "UTC";
	return (
		<SettingField
			id="time-zone"
			label={SETTINGS["time-zone"].label}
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
								disabled={pending}
								data-agent-confirm={`Saves ${suggestion} as your time zone.`}
								onClick={() => onChange(suggestedTimeZone)}
							>
								Use {suggestion}
							</Button>
						</>
					)}
				</>
			}
			error={saveFailed && "We could not save your time zone. Try again."}
		>
			<TimeZoneSelect
				id={`${id}-zone`}
				value={timeZone ?? "UTC"}
				zones={zones}
				savesOnChange
				pending={pending}
				onChange={onChange}
			/>
		</SettingField>
	);
}
