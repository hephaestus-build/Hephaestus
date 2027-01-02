import { useSlackAccount } from "@/app/settings/use-slack-account";
import { SlackPreferencesSection } from "@/areas/accounts/account/settings/SlackPreferencesSection";
import { useSlackPreferences } from "@/areas/accounts/privacy/hooks/use-slack-preferences";
import { OperatorStatementSection } from "@/modules/accounts/account/OperatorStatementSection";
import { useOperatorStatement } from "@/modules/accounts/account/use-operator-statement";
import { ResearchSetting } from "@/modules/accounts/privacy/ResearchSetting";
import { useResearchConsent } from "@/modules/accounts/privacy/use-research-consent";
import { useAuth } from "@/runtime/auth/AuthContext";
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
	const operatorStatement = useOperatorStatement();
	return (
		<>
			{slackTitle !== undefined && <SlackSettings title={slackTitle} returnTo={returnTo} />}
			{hasResearch && <ResearchSettings />}
			<OperatorStatementSection {...operatorStatement} />
		</>
	);
}

function SlackSettings({ title, returnTo }: SettingsPaneProps & { title: string }) {
	const { linkAccount } = useAuth();
	const { loading, linked, registrationId } = useSlackAccount();
	return (
		<SlackPreferencesSection
			title={title}
			isSlackLinked={linked}
			canConnectSlack={registrationId !== undefined}
			onConnectSlack={() => {
				if (registrationId !== undefined) {
					linkAccount(registrationId, returnTo);
				}
			}}
			{...useSlackPreferences({ accountLoading: loading })}
		/>
	);
}

function ResearchSettings() {
	return <ResearchSetting {...useResearchConsent()} />;
}
