import { OperatorStatementSection } from "@/areas/accounts/account/settings/OperatorStatementSection";
import {
	hasProductFeedbackSharing,
	ProductFeedbackSharingSetting,
} from "@/areas/accounts/account/settings/ProductFeedbackSharingSetting";
import { ResearchSetting } from "@/areas/accounts/account/settings/ResearchSetting";
import { SettingsGroup } from "@/areas/accounts/account/settings/SettingsGroup";
import { SlackPreferencesSection } from "@/areas/accounts/account/settings/SlackPreferencesSection";
import { usePrivacySettings } from "@/areas/accounts/privacy/hooks/use-privacy-settings";
import { useSlackPreferences } from "@/areas/accounts/privacy/hooks/use-slack-preferences";
import type { SettingsPaneProps } from "./settings-pane";

export function PrivacySettings({
	returnTo,
	hasSlack,
	hasResearch,
}: SettingsPaneProps & {
	/** This server connects Slack, or this account is connected to it. */
	hasSlack: boolean;
	/** This server runs research, and the person has answered its question. */
	hasResearch: boolean;
}) {
	const { operatorStatement, productFeedbackSharingState, research } = usePrivacySettings();
	return (
		<>
			{hasProductFeedbackSharing(productFeedbackSharingState) && (
				<SettingsGroup title="What everyone can see">
					<ProductFeedbackSharingSetting state={productFeedbackSharingState} />
				</SettingsGroup>
			)}
			{hasSlack && <SlackSettings returnTo={returnTo} />}
			{hasResearch && <ResearchSetting {...research} />}
			<OperatorStatementSection {...operatorStatement} />
		</>
	);
}

function SlackSettings({ returnTo }: SettingsPaneProps) {
	return <SlackPreferencesSection {...useSlackPreferences(returnTo)} />;
}
