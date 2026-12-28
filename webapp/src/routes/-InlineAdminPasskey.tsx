import { InlinePasskeyPrompt } from "@/areas/accounts/settings/InlinePasskeyPrompt";
import { usePasskeySettings } from "@/areas/accounts/hooks/use-passkey-settings";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";

export function InlineAdminPasskey({ onVerified }: { onVerified?: () => void }) {
	const { section, confirmation } = usePasskeySettings({ onVerified });
	return (
		<>
			<InlinePasskeyPrompt {...section} />
			<ConfirmAccessDialog {...confirmation} />
		</>
	);
}
