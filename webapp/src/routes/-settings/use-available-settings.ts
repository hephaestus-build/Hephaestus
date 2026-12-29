import { useQuery } from "@tanstack/react-query";

import {
	getAccountAiChoiceOptions,
	getConsentStatusOptions,
	getProductFeedbackSharingOptions,
} from "@/api/@tanstack/react-query.gen";
import { useBrowserAssistantSetting } from "@/areas/accounts/hooks/use-browser-assistant-setting";
import { SETTINGS, type SettingId } from "@/lib/commands/settings-pages";
import { hasText } from "@/lib/text";

import { useConnectedAccounts } from "./use-connected-accounts";
import { usePasskeysApply } from "./use-passkeys-apply";

const SETTING_IDS = Object.keys(SETTINGS).filter((id): id is SettingId => id in SETTINGS);

/** The settings that apply to this account on this server. The others are neither shown nor found. */
export function useAvailableSettings() {
	const consent = useQuery(getConsentStatusOptions({}));
	const sharing = useQuery(getProductFeedbackSharingOptions());
	const aiChoice = useQuery(getAccountAiChoiceOptions({}));
	const browserAssistant = useBrowserAssistantSetting(aiChoice.data);
	const passkeysApply = usePasskeysApply();
	const { linkedIdentitiesQuery, identityProvidersQuery } = useConnectedAccounts();

	const hasSlack =
		identityProvidersQuery.data?.some(
			({ providerType, registrationId }) =>
				providerType?.toUpperCase() === "SLACK" && hasText(registrationId),
		) === true ||
		linkedIdentitiesQuery.data?.some(
			({ providerType }) => providerType.toUpperCase() === "SLACK",
		) === true;
	// No configured organisation means no research on this server. Setup owns the question until it is
	// answered for the organisation named now. A failed read still shows the setting, because its Retry
	// is the only way to find out whether there is one.
	const hasResearch =
		consent.isError || (consent.data?.researchOrganization !== undefined && consent.data.completed);

	const absent = new Set<SettingId>();
	if (!passkeysApply) {
		absent.add("passkeys");
	}
	if (!hasSlack) {
		absent.add("slack");
	}
	if (!hasResearch) {
		absent.add("research");
	}
	if (!sharing.isError && !hasText(sharing.data?.publicRepository)) {
		absent.add("product-feedback");
	}
	if (browserAssistant === undefined) {
		absent.add("browser-assistant");
	}
	return {
		available: SETTING_IDS.filter((id) => !absent.has(id)),
		hasSlack,
		hasResearch,
		/** Setup is owed again, such as after a new research organisation. */
		setupOwed: consent.data?.completed === false,
	};
}
