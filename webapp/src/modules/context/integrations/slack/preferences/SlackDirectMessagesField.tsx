import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { SettingSwitch } from "@/modules/platform/navigation/shared/SettingsGroup";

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
				description="When a review has private feedback for you, Hephaestus tells you in Slack. The message says only the kind of work and links to your conversation here. Hephaestus can reply to your Slack messages even when this is off."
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
