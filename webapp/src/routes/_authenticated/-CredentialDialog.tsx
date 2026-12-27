import { ConfirmAccessDialog } from "@/areas/accounts/auth/ConfirmAccessDialog";
import { useConfirmAccess } from "@/hooks/use-confirm-access";

export default function CredentialDialog({
	maxAgeSeconds,
	dismiss,
	beforeSignIn,
}: {
	maxAgeSeconds?: number;
	dismiss: () => void;
	beforeSignIn?: () => void;
}) {
	const confirm = useConfirmAccess(true);
	return (
		<ConfirmAccessDialog
			open
			maxAgeSeconds={maxAgeSeconds}
			onOpenChange={(open) => {
				if (!open) {
					dismiss();
				}
			}}
			providers={confirm.providers}
			loading={confirm.loading}
			error={confirm.error}
			retrying={confirm.retrying}
			onRetry={confirm.retry}
			onSignIn={(registrationId) => {
				beforeSignIn?.();
				confirm.signIn(registrationId);
			}}
		/>
	);
}
