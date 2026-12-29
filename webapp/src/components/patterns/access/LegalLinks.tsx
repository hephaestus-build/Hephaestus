import { Link } from "@tanstack/react-router";

import { cn } from "cn";
import { InlineLink, OutboundMark } from "@/components/ui/inline-link";
import { DotSeparator } from "@/components/ui/separator";

/** The `auth` surface renders no site footer, so sign-in and onboarding carry these themselves. */
export function LegalLinks({ className }: { className?: string }) {
	return (
		<nav
			aria-label="Legal"
			className={cn(
				"flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-muted-foreground",
				className,
			)}
		>
			<LegalLink to="/privacy">Privacy notice</LegalLink>
			<DotSeparator />
			<LegalLink to="/imprint">Imprint</LegalLink>
			<DotSeparator />
			<LegalLink to="/accessibility">Accessibility</LegalLink>
		</nav>
	);
}

/** Keep unsaved consent and setup choices in the original tab. */
export function LegalLink({
	to,
	children,
}: {
	to: "/privacy" | "/imprint" | "/accessibility";
	children: string;
}) {
	return (
		<InlineLink tone="prose" render={<Link to={to} target="_blank" rel="noopener noreferrer" />}>
			{children}
			<OutboundMark />
		</InlineLink>
	);
}
