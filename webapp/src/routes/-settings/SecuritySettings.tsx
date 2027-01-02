import { PasskeySettings } from "@/modules/accounts/signin/PasskeySettings";
import { RecentSignInContainer } from "@/modules/accounts/signin/RecentSignInContainer";
import { SessionsSection } from "@/modules/accounts/signin/SessionsSection";
import { usePasskeySettings } from "@/modules/accounts/signin/use-passkey-settings";
import { useSessions } from "@/modules/accounts/signin/use-sessions";
import type { SettingsPaneProps } from "./settings-pane";

export function SecuritySettings({ returnTo }: SettingsPaneProps) {
	const passkeys = usePasskeySettings({ signInReturnTo: returnTo, showsCodes: "settings" });
	const { sessionsState, signOutChallenge, closeChallenge } = useSessions();
	return (
		<>
			<PasskeySettings {...passkeys} />
			<SessionsSection state={sessionsState} />
			<RecentSignInContainer
				challenge={signOutChallenge}
				onClose={closeChallenge}
				returnTo={returnTo}
			/>
		</>
	);
}
