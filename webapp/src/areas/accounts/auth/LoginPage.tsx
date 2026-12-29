import { Link } from "@tanstack/react-router";
import { cn } from "cn";
import type { AccountDeletionNotice } from "@/runtime/auth/account-deleted-notice";

import { SignInButtons, type SignInButtonsProps } from "@/areas/accounts/auth/SignInButtons";
import { SignInDestination } from "@/areas/accounts/auth/SignInDestination";
import { SignInNotice } from "@/areas/accounts/auth/SignInNotice";
import { HephaestusLogo } from "@/components/brand/HephaestusLogo";
import { LegalLinks } from "@/components/patterns/access/LegalLinks";
import { DocLink } from "@/components/patterns/details/DocLink";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Card, CardContent, CardDescription, CardHeader } from "@/components/ui/card";
import { FOCUS_RING } from "@/components/ui/focus";
import { hasText } from "@/lib/text";
import { FEEDBACK_TRUST } from "./feedback-trust";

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
		<div className="flex min-h-svh flex-col items-center justify-center gap-8 bg-sidebar p-6">
			<Link
				to="/"
				aria-label="Hephaestus home"
				className={cn(
					"flex items-center gap-2 rounded-sm font-medium hover:opacity-80",
					FOCUS_RING,
				)}
			>
				<HephaestusLogo markClassName="size-10" wordmarkClassName="text-2xl" />
			</Link>

			<Card className="w-full max-w-md">
				{/* No `HephaestusMark` here: the brand mark a few pixels above already is Hephaestus. */}
				<CardHeader>
					<h1 className="text-2xl type-display">{title}</h1>
					<CardDescription>
						<SignInDestination host={host} />
					</CardDescription>
					{/* A first-contact page says that Hephaestus is software and can be wrong (ADR 0124). */}
					<p className="text-sm text-pretty text-muted-foreground">{FEEDBACK_TRUST}</p>
				</CardHeader>
				{/* Margins rather than `gap` or `space-y`: the live region has to exist before an error
				    lands in it or nothing is announced, and as a flex or space-y sibling its empty box
				    would still claim a slot and push the buttons down on every ordinary sign-in. */}
				<CardContent>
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
					<SignInNotice className="mb-4" />
					<SignInButtons {...signIn} />
				</CardContent>
			</Card>
			<div className="flex flex-col items-center gap-2 text-xs">
				<DocLink doc="whoCanSeeWhat">Who can see what</DocLink>
				<LegalLinks />
			</div>
		</div>
	);
}
