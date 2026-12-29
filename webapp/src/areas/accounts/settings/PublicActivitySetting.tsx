import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { SETTINGS } from "@/lib/commands/settings-pages";
import type { PanelState } from "@/lib/panel-state";

import { SettingSkeleton, SettingSwitch } from "./SettingsGroup";

export interface PublicActivitySettingProps {
	state: PanelState<{
		/** Whether public activity pages list this account's work. */
		visible: boolean;
		/** The change in flight, which the switch waits out. */
		pending: boolean;
		onVisibleChange: (visible: boolean) => void;
	}>;
}

/** The account-wide choice that every public activity page honours. */
export function PublicActivitySetting({ state }: PublicActivitySettingProps) {
	if (state.status === "loading") {
		return <SettingSkeleton id="public-activity" />;
	}
	if (state.status === "error") {
		return <QueryErrorAlert title="We could not load your public activity choice" {...state} />;
	}
	return (
		<SettingSwitch
			id="public-activity"
			label={SETTINGS["public-activity"].label}
			description="Shows your pull or merge requests, reviews and issues in public repositories on public activity pages."
			checked={state.visible}
			onChange={state.onVisibleChange}
			pending={state.pending}
			data-agent-hidden
			data-agent-confirm="Shows or hides your work on every public activity page."
		/>
	);
}
