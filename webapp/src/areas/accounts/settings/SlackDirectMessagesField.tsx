import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { SettingSwitch } from "./SettingsGroup";

export interface SlackDirectMessagesFieldProps {
	slackWorkspaceName: string;
	allowed: boolean;
	canAllow: boolean;
	pending: boolean;
	error?: unknown;
	onChange: (allowed: boolean) => void;
}

export function SlackDirectMessagesField({
	slackWorkspaceName,
	allowed,
	canAllow,
	pending,
	error,
	onChange,
}: SlackDirectMessagesFieldProps) {
	return (
		<>
			<SettingSwitch
				label={`Hephaestus can message me first in ${slackWorkspaceName}`}
				description="Hephaestus can reply to your Slack messages even when this is off."
				checked={allowed}
				disabled={!allowed && !canAllow}
				pending={pending}
				onChange={onChange}
				data-agent-hidden
			/>
			{error !== undefined && <QueryErrorAlert title="Your change was not saved" error={error} />}
		</>
	);
}
