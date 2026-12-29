import { SignInButtons, type SignInButtonsProps } from "@/areas/accounts/auth/SignInButtons";
import { SignInNotice } from "@/areas/accounts/auth/SignInNotice";
import {
	Dialog,
	DialogBody,
	DialogContent,
	DialogDescription,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";
import { FEEDBACK_TRUST } from "./feedback-trust";

interface LoginDialogProps extends SignInButtonsProps {
	open: boolean;
	onClose: () => void;
}

/** Offers the same sign-in methods as LoginPage without leaving the current page. */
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
				<DialogHeader className="pe-8">
					<DialogTitle>Sign in to Hephaestus</DialogTitle>
					{/* A first-contact surface says that Hephaestus is software and can be wrong (ADR 0124). The
					    privacy link is in the sign-in notice below. */}
					<DialogDescription>
						Hephaestus is an open-source AI mentor built to make mentoring available to more people.{" "}
						{FEEDBACK_TRUST}
					</DialogDescription>
				</DialogHeader>
				<DialogBody className="space-y-4">
					<SignInButtons {...signIn} />
					<SignInNotice />
				</DialogBody>
			</DialogContent>
		</Dialog>
	);
}
