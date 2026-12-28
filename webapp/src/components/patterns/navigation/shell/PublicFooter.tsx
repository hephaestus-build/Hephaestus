import { Link } from "@tanstack/react-router";

import { cn } from "cn";
import { PAGE_GUTTERS } from "@/components/patterns/page/StandardPageSurface";
import { InlineLink } from "@/components/ui/inline-link";
import { docUrl } from "@/lib/docs-url";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { releaseNotesUrl, REPOSITORY_URL } from "@/lib/source-links";

export interface PublicFooterProps {
	/** Whether this server publishes Hephaestus in numbers. */
	showPublicUsage?: boolean;
}

/** What a signed-in reader finds under Help, for a reader who has no sidebar. */
export function PublicFooter({ showPublicUsage = false }: PublicFooterProps) {
	return (
		<footer className={cn("border-t py-6 text-sm", PAGE_GUTTERS)}>
			<div className="mx-auto flex max-w-6xl flex-wrap items-center justify-between gap-x-10 gap-y-4">
				<nav aria-label="Help" className="flex flex-wrap items-center gap-x-6 gap-y-3">
					<InlineLink tone="muted" render={<Link to="/about" />}>
						{PAGE_LABELS.about}
					</InlineLink>
					{showPublicUsage && (
						<InlineLink tone="muted" render={<Link to="/usage" />}>
							Hephaestus in numbers
						</InlineLink>
					)}
					<InlineLink tone="muted" href={docUrl("userGuide")} external>
						User guide
					</InlineLink>
					<InlineLink tone="muted" href={releaseNotesUrl()} external>
						What’s new
					</InlineLink>
					<InlineLink tone="muted" href={REPOSITORY_URL} external>
						Source code
					</InlineLink>
				</nav>
				<nav aria-label="Legal" className="flex flex-wrap items-center gap-x-6 gap-y-3">
					<InlineLink tone="muted" render={<Link to="/privacy" />}>
						{PAGE_LABELS.privacy}
					</InlineLink>
					<InlineLink tone="muted" render={<Link to="/imprint" />}>
						{PAGE_LABELS.imprint}
					</InlineLink>
					<InlineLink tone="muted" render={<Link to="/accessibility" />}>
						{PAGE_LABELS.accessibility}
					</InlineLink>
				</nav>
			</div>
		</footer>
	);
}
