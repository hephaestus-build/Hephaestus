import { SignInButtons, type SignInButtonsProps } from "@/areas/accounts/auth/SignInButtons";
import { SignInDestination } from "@/areas/accounts/auth/SignInDestination";
import { SignInNotice } from "@/areas/accounts/auth/SignInNotice";
import { LegalLinks } from "@/components/patterns/access/LegalLinks";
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
	/** The address of this server. */
	host: string;
	onClose: () => void;
}

/** Offers the same sign-in methods as LoginPage without leaving the current page. */
export function LoginDialog({ open, host, onClose, ...signIn }: LoginDialogProps) {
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
					{/* A first-contact surface says that Hephaestus is software and can be wrong (ADR 0124). */}
					<DialogDescription>
						<SignInDestination host={host} /> {FEEDBACK_TRUST}
					</DialogDescription>
				</DialogHeader>
				<DialogBody className="space-y-4">
					<SignInNotice />
					<SignInButtons {...signIn} />
					<LegalLinks />
				</DialogBody>
			</DialogContent>
		</Dialog>
	);
}
