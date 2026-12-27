import { useLocation } from "@tanstack/react-router";

import { ConfirmAccessDialog } from "@/areas/accounts/auth/ConfirmAccessDialog";
import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { type CredentialDraft, saveDraft } from "@/lib/sign-in-draft";
import { useAuth } from "@/runtime/auth/AuthContext";

interface CredentialConfirmationDialogProps {
	maxAgeSeconds?: number;
	onDismiss: () => void;
	returnFocusId: string;
	draft?: CredentialDraft;
}

/** Loads only when the server asks for a recent sign-in, so a form that saves without one never fetches it. */
export default function CredentialConfirmationDialog({
	maxAgeSeconds,
	onDismiss,
	returnFocusId,
	draft,
}: CredentialConfirmationDialogProps) {
	const { signIn, retry, ...options } = useConfirmAccess(true);
	const contentRef = useFocusOnLeave(returnFocusId);
	const path = useLocation({ select: (location) => location.pathname });
	const account = useAuth().getUserId();
	return (
		<ConfirmAccessDialog
			{...options}
			open
			contentRef={contentRef}
			maxAgeSeconds={maxAgeSeconds}
			onOpenChange={(open) => {
				if (!open) {
					onDismiss();
				}
			}}
			onRetry={retry}
			onSignIn={(registrationId) => {
				if (account !== undefined && draft) {
					saveDraft(`confirm-access:${account}:${path}`, draft);
				}
				signIn(registrationId);
			}}
		/>
	);
}
