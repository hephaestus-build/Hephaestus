import { Link } from "@tanstack/react-router";

import { cn } from "cn";
import { InlineLink, OutboundMark } from "@/components/ui/inline-link";

/** The `auth` surface renders no site footer, so sign-in and onboarding carry these themselves. */
export function LegalLinks({ className }: { className?: string }) {
	return (
		<nav
			aria-label="Legal"
			className={cn(
				"flex flex-wrap items-center gap-x-5 gap-y-1 text-xs text-muted-foreground",
				className,
			)}
		>
			<LegalLink quiet to="/privacy">
				Privacy
			</LegalLink>
			<LegalLink quiet to="/imprint">
				Imprint
			</LegalLink>
			<LegalLink quiet to="/accessibility">
				Accessibility
			</LegalLink>
		</nav>
	);
}

/** Keep unsaved consent and setup choices in the original tab. */
export function LegalLink({
	to,
	quiet = false,
	children,
}: {
	to: "/privacy" | "/imprint" | "/accessibility";
	/** For a row of these links, where three underlines and three arrows would outweigh the page. */
	quiet?: boolean;
	children: string;
}) {
	return (
		<InlineLink
			tone={quiet ? "muted" : "prose"}
			render={<Link to={to} target="_blank" rel="noopener noreferrer" />}
		>
			{children}
			<OutboundMark wordsOnly={quiet} />
		</InlineLink>
	);
}
