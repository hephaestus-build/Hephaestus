import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import type { StepUpChallenge } from "@/lib/problem-detail";
import { useRecentSignIn } from "@/modules/accounts/signin/use-recent-sign-in";

/** Asks for a recent sign-in before a change that the server refused without one. */
export function RecentSignInContainer({
	challenge,
	onClose,
	returnTo,
}: {
	challenge: StepUpChallenge | undefined;
	onClose: () => void;
	/** Where the sign-in returns. Without it, to the open page. */
	returnTo?: string;
}) {
	const confirmAccess = useRecentSignIn(challenge !== undefined, returnTo);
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
