import { Link } from "@tanstack/react-router";
import { cn } from "cn";
import type { AccountDeletionNotice } from "@/runtime/auth/account-deleted-notice";

import { SignInButtons, type SignInButtonsProps } from "@/areas/accounts/auth/SignInButtons";
import { SignInNotice } from "@/areas/accounts/auth/SignInNotice";
import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { LegalLinks } from "@/components/patterns/access/LegalLinks";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { FOCUS_RING } from "@/components/ui/focus";
import { hasText } from "@/lib/text";

// Never display raw OAuth error parameters; they can contain provider details. A `Map` rather than
// an object literal, so a code of `__proto__` cannot reach an inherited value.
const ERROR_COPY = new Map([
	[
		"access_denied",
		{
			title: "Sign-in was canceled",
			description: "You can try again whenever you’re ready.",
		},
	],
	[
		"idp_unavailable",
		{
			title: "That provider is not responding",
			description: "We could not reach it just now. Wait a moment, then try again.",
		},
	],
]);

const GENERIC_ERROR = {
	title: "We could not sign you in",
	description: "Try again. If it keeps failing, contact your instance operator.",
};

const ACCOUNT_DELETION_COPY = {
	"account-deleted": {
		title: "Your account is deleted",
		description:
			"You’re signed out on all devices. Nobody can sign in to this account again. Hephaestus has started erasing your personal data.",
	},
	"account-erasure-pending": {
		title: "Your deletion request was accepted",
		description: "You’re signed out on all devices. Your data erasure is still pending.",
	},
	"account-erasure-needs-admin": {
		title: "Your deletion request needs an instance admin",
		description:
			"You’re signed out on all devices. Contact an instance admin to finish erasing your personal data.",
	},
} satisfies Record<AccountDeletionNotice, { title: string; description: string }>;

export interface LoginPageProps extends SignInButtonsProps {
	title?: string;
	/** The address of this server. */
	host: string;
	error?: string;
	/** Something the reader must know before signing in, such as their own account deletion. */
	notice?: AccountDeletionNotice;
}

/**
 * The standalone sign-in surface, for the visitors the dialog cannot serve: a shared or bookmarked
 * link, a reload, and the return trip from a provider. All of them came here to pick a provider, so
 * the page holds that choice, the address of the server, and the note that Hephaestus is AI and can be
 * wrong, for a visitor who has not seen the landing page.
 */
export function LoginPage({
	title = "Sign in to Hephaestus",
	host,
	error,
	notice,
	...signIn
}: LoginPageProps) {
	const noticeCopy = notice === undefined ? undefined : ACCOUNT_DELETION_COPY[notice];
	const errorCopy = hasText(error) ? (ERROR_COPY.get(error) ?? GENERIC_ERROR) : undefined;

	return (
		<div className="flex min-h-svh flex-col items-center justify-center gap-6 bg-sidebar p-6">
			<Link
				to="/"
				aria-label="Hephaestus home"
				className={cn("rounded-xl hover:opacity-80", FOCUS_RING)}
			>
				<HephaestusMark size={88} />
			</Link>

			<div className="w-full max-w-sm space-y-6">
				<header className="space-y-1.5 text-center">
					<h1 className="text-2xl type-display text-balance">{title}</h1>
					<p className="text-sm wrap-anywhere text-muted-foreground">{host}</p>
				</header>
				{/* Margins rather than `gap` or `space-y`: the live region has to exist before an error
				    lands in it or nothing is announced, and as a flex or space-y sibling its empty box
				    would still claim a slot and push the buttons down on every ordinary sign-in. */}
				<div>
					{/* A note, not a live region: it is on the page from the first render, and it stays
					    until the reader leaves, because a deletion notice must not leave on a timer. */}
					{noticeCopy ? (
						<Alert role="note" className="mb-4">
							<AlertTitle>{noticeCopy.title}</AlertTitle>
							<AlertDescription>{noticeCopy.description}</AlertDescription>
						</Alert>
					) : null}
					<div aria-live="assertive" aria-atomic="true" className="not-empty:mb-4">
						{errorCopy ? (
							<Alert variant="destructive">
								<AlertTitle>{errorCopy.title}</AlertTitle>
								<AlertDescription>{errorCopy.description}</AlertDescription>
							</Alert>
						) : null}
					</div>
					<SignInButtons {...signIn} />
				</div>
				<SignInNotice className="text-center" />
			</div>
			<LegalLinks className="justify-center" />
		</div>
	);
}
