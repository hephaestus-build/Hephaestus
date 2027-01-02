import type { SearchableSetting } from "@/areas/accounts/account/settings/find-settings";
import { reviewKeywords, toolNames } from "@/domain/integrations/tool-navigation";
import { tools } from "@/domain/integrations/tools";
import { SETTING_PLACES, SETTINGS, type SettingWords } from "@/domain/navigation/settings-pages";

const connectedAccounts = SETTINGS["connected-accounts"];
const practiceFeedback = SETTINGS["practice-feedback"];

const words = new Map<string, SettingWords>([
	...Object.entries(SETTINGS),
	[
		"connected-accounts",
		{ ...connectedAccounts, keywords: [...toolNames, ...connectedAccounts.keywords] },
	],
	[
		"practice-feedback",
		{ ...practiceFeedback, keywords: [...practiceFeedback.keywords, ...reviewKeywords] },
	],
	...tools.flatMap(({ settings = {} }) => Object.entries(settings)),
]);

/** Every setting that Search can find, with the words of the tools. An account has some of them. */
export const searchableSettings: readonly SearchableSetting[] = SETTING_PLACES.map((place) => {
	const named = words.get(place.id);
	if (named === undefined) {
		throw new Error(`No words for the setting ${place.id}`);
	}
	return { ...place, ...named };
});
