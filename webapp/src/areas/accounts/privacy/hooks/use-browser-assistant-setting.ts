import type { AccountAiChoice } from "@/api/types.gen";
import type { BrowserAssistantSettingProps } from "@/areas/accounts/account/settings/BrowserAssistantSetting";
import environment from "@/environment";
import {
	aiChoiceAllowsBrowserAssistant,
	setBrowserAssistantGrant,
	useBrowserAssistantGrant,
} from "@/lib/page-tools/browser-grant";
import { browserHasModelContext } from "@/lib/page-tools/model-context";
import { useAuth } from "@/runtime/auth/AuthContext";

/**
 * The Browser assistant setting, or undefined where it does not apply (ADR 0170 decision 7): while
 * `PAGE_TOOLS` is off, under No AI or while the AI choice loads, and in a browser without WebMCP.
 */
export function useBrowserAssistantSetting(
	aiChoice: AccountAiChoice | undefined,
): BrowserAssistantSettingProps | undefined {
	const accountId = useAuth().getUserId();
	const granted = useBrowserAssistantGrant(accountId);
	if (
		!environment.pageTools ||
		accountId === undefined ||
		!aiChoiceAllowsBrowserAssistant(aiChoice?.choice) ||
		!browserHasModelContext()
	) {
		return undefined;
	}
	return {
		granted,
		onGrantedChange: (next) => setBrowserAssistantGrant(accountId, next),
	};
}
