import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { SETTINGS } from "@/lib/commands/settings-pages";
import type { PanelState } from "@/lib/panel-state";

import { SettingSkeleton, SettingSwitch } from "./SettingsGroup";

export interface PracticeFeedbackSettingProps {
	state: PanelState<{
		/** Whether Hephaestus may comment on the person's work. */
		enabled: boolean;
		pending: boolean;
		onChange: (enabled: boolean) => void;
	}>;
}

/** The account-wide choice about comments from Hephaestus on the person's own work. */
export function PracticeFeedbackSetting({ state }: PracticeFeedbackSettingProps) {
	if (state.status === "loading") {
		return <SettingSkeleton id="practice-feedback" />;
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				title="We could not load your choice about comments on your work"
				{...state}
			/>
		);
	}
	return (
		<SettingSwitch
			id="practice-feedback"
			label={SETTINGS["practice-feedback"].label}
			description="Hephaestus posts AI-generated feedback on your pull requests and merge requests, in all workspaces. When this is off, you still get reviews and private feedback."
			checked={state.enabled}
			onChange={state.onChange}
			pending={state.pending}
			data-agent-confirm="Turns comments from Hephaestus on your pull requests and merge requests on or off in every workspace."
		/>
	);
}
