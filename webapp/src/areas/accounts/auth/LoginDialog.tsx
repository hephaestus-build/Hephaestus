import { SignInButtons, type SignInButtonsProps } from "@/areas/accounts/auth/SignInButtons";
import { SignInNotice } from "@/areas/accounts/auth/SignInNotice";
import { FEEDBACK_TRUST } from "@/areas/site/feedback-trust";
import {
	Dialog,
	DialogBody,
	DialogContent,
	DialogDescription,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";

interface LoginDialogProps extends SignInButtonsProps {
	open: boolean;
	onClose: () => void;
}

export function LoginDialog({ open, onClose, ...signIn }: LoginDialogProps) {
	return (
		<Dialog
			open={open}
			onOpenChange={(next) => {
				if (!next) {
					onClose();
				}
			}}
		>
			<DialogContent>
				<DialogHeader className="pr-8">
					<DialogTitle>Sign in to Hephaestus</DialogTitle>
					{/* A first-contact surface says that Hephaestus is software and can be wrong (ADR 0124). The
					    privacy link is in the sign-in notice below. */}
					<DialogDescription>{FEEDBACK_TRUST}</DialogDescription>
				</DialogHeader>
				<DialogBody className="space-y-4">
					<SignInButtons {...signIn} />
					<SignInNotice />
				</DialogBody>
			</DialogContent>
		</Dialog>
	);
}
