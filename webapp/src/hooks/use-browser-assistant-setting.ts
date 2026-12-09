import type { AccountAiChoice } from "@tumaet/hephaestus-sdk/generated/types.gen";
import type { BrowserAssistantSectionProps } from "@/components/settings/BrowserAssistantSection";
import {
	aiChoiceAllowsBrowserAssistant,
	setBrowserAssistantGrant,
	useBrowserAssistantGrant,
} from "@/lib/page-tools/browser-grant";
import { browserHasModelContext } from "@/lib/page-tools/model-context";
import { useAuth } from "@/runtime/auth/AuthContext";
import { useFeatureFlags } from "@/runtime/feature-flags/hooks";

/**
 * The Browser assistant setting, or undefined where it does not apply (ADR 0170 decision 7): while
 * `PAGE_TOOLS` is off, under No AI or while the AI choice loads, and in a browser without WebMCP.
 */
export function useBrowserAssistantSetting(
	aiChoice: AccountAiChoice | undefined,
): BrowserAssistantSectionProps | undefined {
	const { flags } = useFeatureFlags();
	const accountId = useAuth().getUserId();
	const granted = useBrowserAssistantGrant(accountId);
	if (
		flags?.PAGE_TOOLS !== true ||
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
