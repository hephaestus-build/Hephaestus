import { OperatorStatementSection } from "@/areas/accounts/account/settings/OperatorStatementSection";
import { ResearchSetting } from "@/areas/accounts/account/settings/ResearchSetting";
import { SlackPreferencesSection } from "@/areas/accounts/account/settings/SlackPreferencesSection";
import { usePrivacySettings } from "@/areas/accounts/privacy/hooks/use-privacy-settings";
import { useSlackPreferences } from "@/areas/accounts/privacy/hooks/use-slack-preferences";
import type { SettingsPaneProps } from "./settings-pane";

export function PrivacySettings({
	returnTo,
	slackTitle,
	hasResearch,
}: SettingsPaneProps & {
	/** Absent when this server does not connect Slack and this account is not connected to it. */
	slackTitle: string | undefined;
	/** This server runs research, and the person has answered its question. */
	hasResearch: boolean;
}) {
	const { operatorStatement, research } = usePrivacySettings();
	return (
		<>
			{slackTitle !== undefined && <SlackSettings title={slackTitle} returnTo={returnTo} />}
			{hasResearch && <ResearchSetting {...research} />}
			<OperatorStatementSection {...operatorStatement} />
		</>
	);
}

function SlackSettings({ title, returnTo }: SettingsPaneProps & { title: string }) {
	return <SlackPreferencesSection title={title} {...useSlackPreferences(returnTo)} />;
}
