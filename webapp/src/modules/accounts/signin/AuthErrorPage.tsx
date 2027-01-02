import { Link } from "@tanstack/react-router";

import { HephaestusLogo } from "@/components/brand/HephaestusLogo";
import { LegalLink, LegalLinks } from "@/components/patterns/access/LegalLinks";
import { Button, buttonVariants } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader } from "@/components/ui/card";
import { hasText } from "@/lib/text";

const ALREADY_CONNECTED = {
	title: "Account already connected",
	description:
		"That provider identity is already connected to another account. Sign in with the original account instead.",
};

interface ErrorCopy {
	title: string;
	description: string;
	/** The privacy contact decides the case, and this page is all that the person can open: link the notice that names them. */
	privacyContact?: boolean;
}

/**
 * PII-free copy keyed by the server's auth-failure codes. A `Map` rather than an object literal, so
 * a code such as `toString` or `__proto__` cannot reach an inherited value.
 */
const ERROR_COPY = new Map<string, ErrorCopy>([
	[
		"oauth_failure",
		{
			title: "Sign-in did not complete",
			description:
				"We could not finish signing you in with that provider. Try again from the sign-in page.",
		},
	],
	[
		"token_exchange",
		{
			title: "Sign-in could not be verified",
			description: "We could not confirm your identity with the provider. Try signing in again.",
		},
	],
	[
		"idp_unavailable",
		{
			title: "Provider unavailable",
			description: "We could not reach the identity provider. Wait a moment, then try again.",
		},
	],
	[
		"no_account",
		{
			title: "This provider is not connected to an account here",
			description:
				"Sign in another way, then connect the provider in your settings, under Account.",
		},
	],
	[
		"connection_failed",
		{
			title: "We could not finish the connection",
			description: "Try again. If it keeps failing, contact your instance operator.",
		},
	],
	[
		"account_blocked",
		{
			title: "This account is blocked",
			description:
				"An instance admin blocked this account, so it cannot sign in. Ask your instance admin to unblock it.",
		},
	],
	[
		"identity_processing_suppressed",
		{
			title: "This account cannot be connected",
			description:
				"An erasure request prevents us from connecting this account. Ask your instance admin for help.",
		},
	],
	[
		"identity_uncertain",
		{
			title: "We could not confirm that this account is yours",
			description:
				"Hephaestus already has data for your user ID at this provider, and it may belong to someone else. Write to your instance’s privacy contact.",
			privacyContact: true,
		},
	],
	[
		"provider_already_linked",
		{
			title: "Another account is already connected",
			description:
				"Disconnect the current account for this service in your settings before connecting a different one.",
		},
	],
	["already_linked", ALREADY_CONNECTED],
	["identity_already_linked", ALREADY_CONNECTED],
	[
		"link_requires_auth",
		{
			title: "Sign in before connecting that account",
			description:
				"Open Hephaestus, sign in as you usually do, then connect the account in your settings.",
		},
	],
	[
		"step_up_required",
		{
			// The session is valid and the account is right; only its age is the problem, so this must
			// not read as a rejected identity.
			title: "Confirm access before connecting that account",
			description:
				"Connecting a sign-in account needs a recent sign-in. Confirm access with a sign-in account you already connected, then connect this one again.",
		},
	],
	[
		"client_not_registered",
		{
			// Reached inside the browser extension's sign-in window: the instance does not list that
			// extension, so the server refuses to hand it a sign-in rather than redirect to it.
			title: "This extension cannot sign in here",
			description:
				"This Hephaestus instance does not allow that browser extension to sign in. Ask an instance admin to add its extension ID, then try again from the extension.",
		},
	],
	[
		"unknown_provider",
		{
			title: "Provider is not configured",
			description:
				"This Hephaestus instance does not have that sign-in provider configured. Ask an instance admin to check the login provider settings.",
		},
	],
]);

const GENERIC_ERROR: ErrorCopy = {
	title: "We could not sign you in",
	description: "Try again. If it keeps failing, contact your instance operator.",
};

export interface AuthErrorPageProps {
	/** The server's auth-failure code. A missing or unknown code gets the generic message. */
	code?: string;
	/**
	 * The one next step. A session that is valid but too old to connect an account confirms access
	 * in place, because signing in through the sign-in page would bounce straight back.
	 */
	next: { kind: "confirm-access"; onConfirm: () => void } | { kind: "sign-in"; returnTo?: string };
}

/** Where the server sends a sign-in or account connection that it refused. */
export function AuthErrorPage({ code, next }: AuthErrorPageProps) {
	const { title, description, privacyContact } =
		(hasText(code) ? ERROR_COPY.get(code) : undefined) ?? GENERIC_ERROR;
	return (
		<div className="flex min-h-svh flex-col items-center justify-center gap-6 bg-background p-6">
			<HephaestusLogo markClassName="size-7" wordmarkClassName="text-lg" />
			{/* This page is the failure message: announce it on arrival. */}
			<Card className="w-full max-w-sm" role="alert">
				<CardHeader>
					<h1 className="text-2xl type-display">{title}</h1>
					<CardDescription>{description}</CardDescription>
					{privacyContact === true && (
						<CardDescription>
							Find the contact in the <LegalLink to="/privacy">privacy notice</LegalLink>.
						</CardDescription>
					)}
				</CardHeader>
				<CardContent>
					{next.kind === "confirm-access" ? (
						<Button className="w-full" onClick={next.onConfirm}>
							Confirm access
						</Button>
					) : (
						<Link
							to="/login"
							search={next.returnTo === undefined ? undefined : { returnTo: next.returnTo }}
							className={buttonVariants({ className: "w-full" })}
						>
							Back to sign in
						</Link>
					)}
				</CardContent>
			</Card>
			<LegalLinks />
		</div>
	);
}
