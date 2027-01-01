import { Link } from "@tanstack/react-router";

import { buttonVariants } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import type { FirstReviewInput } from "@/integrations/items/first-review";
import { settingsLink } from "@/lib/commands/settings-pages";

/**
 * Actions for the first review on the Practice profile.
 * Only workspace admins get links to setup and review scope.
 */
export function firstReviewLinks({
	workspaceSlug,
	isAdmin,
	returnTo,
}: {
	workspaceSlug: string;
	isAdmin: boolean;
	/** Where the AI choice page leads back to. */
	returnTo: string;
}): Pick<
	FirstReviewInput,
	"requestReviewLink" | "aiChoiceLink" | "connectAccountLink" | "adminLinks"
> {
	return {
		requestReviewLink: (
			<Link
				to="/w/$workspaceSlug/work"
				params={{ workspaceSlug }}
				search={{ view: "yours" }}
				className={buttonVariants({ variant: "outline", size: "sm" })}
			>
				Choose work for review
			</Link>
		),
		aiChoiceLink: (label) => (
			<Link
				to="/w/$workspaceSlug/onboarding"
				params={{ workspaceSlug }}
				search={{ returnTo }}
				className={buttonVariants({ variant: "outline", size: "sm" })}
			>
				{label}
			</Link>
		),
		connectAccountLink: (
			<Link
				{...settingsLink("account", "connected-accounts")}
				className={buttonVariants({ variant: "outline", size: "sm" })}
			>
				Connect an account
			</Link>
		),
		adminLinks: isAdmin
			? {
					setupSummary: (label) => (
						<InlineLink
							render={<Link to="/w/$workspaceSlug/admin/settings" params={{ workspaceSlug }} />}
						>
							{label}
						</InlineLink>
					),
					reviewScope: (label) => (
						<InlineLink
							render={
								<Link
									to="/w/$workspaceSlug/admin/practices/review"
									params={{ workspaceSlug }}
									search={{ section: "automated-review" }}
								/>
							}
						>
							{label}
						</InlineLink>
					),
				}
			: undefined,
	};
}
