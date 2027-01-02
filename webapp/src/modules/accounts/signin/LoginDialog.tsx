import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { LegalLinks } from "@/components/patterns/access/LegalLinks";
import {
	Dialog,
	DialogBody,
	DialogContent,
	DialogDescription,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";
import { SignInButtons, type SignInButtonsProps } from "@/modules/accounts/signin/SignInButtons";
import { SignInNotice } from "@/modules/accounts/signin/SignInNotice";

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
			<DialogContent
				// The placeholder is no tab stop, so the default would pass it over. It gives its focus to the first provider.
				initialFocus={signIn.options.status === "loading" ? "[data-sign-in-loading]" : undefined}
			>
				<DialogHeader className="items-center px-12 pt-4 text-center">
					<HephaestusMark size={72} />
					<DialogTitle className="mt-2 text-xl">Sign in to Hephaestus</DialogTitle>
					<DialogDescription>{host}</DialogDescription>
				</DialogHeader>
				<DialogBody className="space-y-5">
					<SignInButtons {...signIn} />
					<SignInNotice className="text-center" />
					<LegalLinks className="justify-center" />
				</DialogBody>
			</DialogContent>
		</Dialog>
	);
}
