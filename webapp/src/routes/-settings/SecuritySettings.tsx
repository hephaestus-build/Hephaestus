import { usePasskeySettings } from "@/areas/accounts/account/hooks/use-passkey-settings";
import { PasskeySettings } from "@/areas/accounts/account/settings/PasskeySettings";
import { useSessions } from "@/areas/accounts/sessions/hooks/use-sessions";
import { SessionsSection } from "@/areas/accounts/sessions/SessionsSection";
import { RecentSignInConfirmAccess } from "./RecentSignInConfirmAccess";
import type { SettingsPaneProps } from "./settings-pane";

export function SecuritySettings({ returnTo }: SettingsPaneProps) {
	const passkeys = usePasskeySettings({ signInReturnTo: returnTo, showsCodes: "settings" });
	const { sessionsState, signOutChallenge, closeChallenge } = useSessions();
	return (
		<>
			<PasskeySettings {...passkeys} />
			<SessionsSection state={sessionsState} />
			<RecentSignInConfirmAccess
				challenge={signOutChallenge}
				onClose={closeChallenge}
				returnTo={returnTo}
			/>
		</>
	);
}
