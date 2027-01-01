import { useLocation } from "@tanstack/react-router";

import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { useConfirmAccess } from "@/app/access/use-confirm-access";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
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
	const { state, onSignIn } = useConfirmAccess(true);
	const contentRef = useFocusOnLeave(returnFocusId);
	const path = useLocation({ select: (location) => location.pathname });
	const account = useAuth().getUserId();
	return (
		<ConfirmAccessDialog
			open
			state={state}
			contentRef={contentRef}
			// The button that asked for the write is gone, and the drawer behind would take focus instead.
			finalFocus={() => document.getElementById(returnFocusId)}
			maxAgeSeconds={maxAgeSeconds}
			onOpenChange={(open) => {
				if (!open) {
					onDismiss();
				}
			}}
			onSignIn={(registrationId) => {
				if (account !== undefined && draft) {
					saveDraft(`confirm-access:${account}:${path}`, draft);
				}
				onSignIn(registrationId);
			}}
		/>
	);
}
