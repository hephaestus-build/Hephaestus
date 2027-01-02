import {
	getAccountAiChoiceOptions,
	getMemberOnboardingOptions,
	getMemberOnboardingSettingsOptions,
} from "@/api/@tanstack/react-query.gen";

/** What the reader has answered and read while joining the workspace. */
export const memberSetupOptions = (workspaceSlug: string) =>
	getMemberOnboardingOptions({ path: { workspaceSlug } });

/** What the workspace asks of a new member, for its owner. */
export const memberSetupSettingsOptions = (workspaceSlug: string) =>
	getMemberOnboardingSettingsOptions({ path: { workspaceSlug } });

/**
 * The setup cache across every workspace. The AI choice is one answer per account, so saving it
 * anywhere has to refresh what every workspace's setup page shows.
 */
export function memberSetupScope() {
	const [{ path: _path, ...scope }] = memberSetupOptions("").queryKey;
	return [scope];
}

/** Whether the reader uses AI, for the whole account. */
export const aiChoiceOptions = () => getAccountAiChoiceOptions();
