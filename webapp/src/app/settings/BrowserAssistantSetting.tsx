import { SETTINGS } from "@/domain/navigation/settings-pages";

import { SettingSwitch } from "@/modules/platform/navigation/shared/SettingsGroup";

export interface BrowserAssistantSettingProps {
	/** Whether the assistant built into this browser may use the page tools for this account. */
	granted: boolean;
	onGrantedChange: (granted: boolean) => void;
}

/**
 * The person's grant for the assistant built into this browser (ADR 0170 decision 7). The grant is
 * kept in this browser, so it has no loading or error state. The route leaves it out under No AI,
 * while the feature is off, and in a browser without an assistant that can use it.
 */
export function BrowserAssistantSetting({
	granted,
	onGrantedChange,
}: BrowserAssistantSettingProps) {
	return (
		<SettingSwitch
			id="browser-assistant"
			label={SETTINGS["browser-assistant"].label}
			description="When you ask, the assistant built into this browser can read the page you are on, fill in fields and open pages. You press every button that saves. It sees what the page shows you. Applies only in this browser."
			checked={granted}
			onChange={onGrantedChange}
			// A grant that an assistant changed for itself would be a bad record (ADR 0170 decision 4).
			data-agent-hidden
		/>
	);
}
