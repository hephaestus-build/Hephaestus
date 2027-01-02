import { useConfirmAccess } from "@/app/access/use-confirm-access";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import type { StepUpChallenge } from "@/lib/problem-detail";

/** Asks for a recent sign-in before a change that the server refused without one. */
export function RecentSignInConfirmAccess({
	challenge,
	onClose,
	returnTo,
}: {
	challenge: StepUpChallenge | undefined;
	onClose: () => void;
	/** Where the sign-in returns. Without it, to the open page. */
	returnTo?: string;
}) {
	const confirmAccess = useConfirmAccess(challenge !== undefined, returnTo);
	return (
		<ConfirmAccessDialog
			open={challenge !== undefined}
			onOpenChange={(open) => {
				if (!open) {
					onClose();
				}
			}}
			maxAgeSeconds={challenge?.maxAgeSeconds}
			{...confirmAccess}
		/>
	);
}
