import { useQuery } from "@tanstack/react-query";

import { useBrowserAssistantSetting } from "@/app/settings/use-browser-assistant-setting";
import { SETTING_PLACES, type SettingId } from "@/domain/navigation/settings-pages";
import { useConsentStatus } from "@/modules/accounts/privacy/use-consent-status";
import { aiChoiceOptions } from "@/modules/organizations/membership/member-setup-cache";
import { useSlackAccount } from "./use-slack-account";

/** The settings that apply to this account on this server. The others are neither shown nor found. */
export function useAvailableSettings() {
	const consent = useConsentStatus();
	const aiChoice = useQuery(aiChoiceOptions());
	const browserAssistant = useBrowserAssistantSetting(aiChoice.data);
	const slack = useSlackAccount();
	// No configured organisation means no research on this server. Setup owns the question until it is
	// answered for the organisation named now. A failed read still shows the setting, because its Retry
	// is the only way to find out whether there is one.
	const hasResearch =
		consent.isError || (consent.data?.researchOrganization !== undefined && consent.data.completed);

	const absent = new Set<SettingId>();
	if (!slack.linked && slack.registrationId === undefined) {
		absent.add("slack");
	}
	if (!hasResearch) {
		absent.add("research");
	}
	if (browserAssistant === undefined) {
		absent.add("browser-assistant");
	}
	return {
		available: SETTING_PLACES.flatMap(({ id }) => (absent.has(id) ? [] : [id])),
		hasResearch,
		/** Setup is owed again, such as after a new research organisation. */
		setupOwed: consent.data?.completed === false,
	};
}
