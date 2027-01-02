import { useQuery } from "@tanstack/react-query";
import { loginProvider } from "@/domain/integrations/login";

import {
	getAccountAiChoiceOptions,
	getConsentStatusOptions,
} from "@/api/@tanstack/react-query.gen";
import { useBrowserAssistantSetting } from "@/areas/accounts/privacy/hooks/use-browser-assistant-setting";
import { SETTING_PLACES, type SettingId } from "@/domain/navigation/settings-pages";
import { hasText } from "@/lib/text";

import { useConnectedAccounts } from "@/areas/accounts/account/hooks/use-connected-accounts";

/** The settings that apply to this account on this server. The others are neither shown nor found. */
export function useAvailableSettings() {
	const consent = useQuery(getConsentStatusOptions({}));
	const aiChoice = useQuery(getAccountAiChoiceOptions({}));
	const browserAssistant = useBrowserAssistantSetting(aiChoice.data);
	const { linkedIdentitiesQuery, identityProvidersQuery } = useConnectedAccounts();

	const hasSlack =
		identityProvidersQuery.data?.some(
			({ providerType, registrationId }) =>
				loginProvider(providerType).slackSettings && hasText(registrationId),
		) === true ||
		linkedIdentitiesQuery.data?.some(
			({ providerType }) => loginProvider(providerType).slackSettings,
		) === true;
	// No configured organisation means no research on this server. Setup owns the question until it is
	// answered for the organisation named now. A failed read still shows the setting, because its Retry
	// is the only way to find out whether there is one.
	const hasResearch =
		consent.isError || (consent.data?.researchOrganization !== undefined && consent.data.completed);

	const absent = new Set<SettingId>();
	if (!hasSlack) {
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
