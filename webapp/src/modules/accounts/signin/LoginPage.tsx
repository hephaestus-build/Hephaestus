import { Link } from "@tanstack/react-router";
import { cn } from "cn";
import type { AccountDeletionNotice } from "@/runtime/auth/account-deleted-notice";

import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { LegalLink, LegalLinks } from "@/components/patterns/access/LegalLinks";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { FOCUS_RING } from "@/components/ui/focus";
import { hasText } from "@/lib/text";
import { SignInButtons, type SignInButtonsProps } from "@/modules/accounts/signin/SignInButtons";
import { SignInNotice } from "@/modules/accounts/signin/SignInNotice";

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

export interface LoginPageProps extends SignInButtonsProps {
	title?: string;
	/** The address of this server. */
	host: string;
	error?: string;
	/** Something the reader must know before signing in, such as their own account deletion. */
	notice?: AccountDeletionNotice;
}

function AccountDeletionNote({ needsAdmin, request }: AccountDeletionNotice) {
	return (
		<Alert role="note" className="mb-4">
			<AlertTitle>
				{needsAdmin
					? "An instance admin needs to finish your account deletion"
					: "Your account deletion is in progress"}
			</AlertTitle>
			<AlertDescription>
				<p>
					You’re signed out on all devices.{" "}
					{needsAdmin
						? "Contact an instance admin to finish erasing your data."
						: "Hephaestus is erasing your data."}
				</p>
				{request ? (
					<>
						<p>
							{request.emailFollows
								? "We’ll email you when the erasure is complete. If you haven’t heard from us after a month, write to the privacy contact."
								: "We can’t send you a confirmation email. To check on your request, write to the privacy contact."}
						</p>
						<p>
							Keep this reference so the privacy contact can find your request. It gives no access
							to your data.
						</p>
						<p>
							Request reference{" "}
							<span className="font-mono text-xs wrap-anywhere">{request.reference}</span>
						</p>
					</>
				) : null}
				<p>
					You’ll find the privacy contact in this server’s{" "}
					<LegalLink to="/privacy">privacy notice</LegalLink>.
				</p>
			</AlertDescription>
		</Alert>
	);
}

/**
 * The standalone sign-in surface, for the visitors the dialog cannot serve: a shared or bookmarked
 * link, a reload, and the return trip from a provider. All of them came here to sign in, so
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
					{notice ? <AccountDeletionNote {...notice} /> : null}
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
