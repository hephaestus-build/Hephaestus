import { Link } from "@tanstack/react-router";

import { InlineLink, OutboundMark } from "@/components/ui/inline-link";
import { docUrl } from "@/lib/docs-url";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { releaseNotesUrl, REPOSITORY_URL } from "@/domain/items/source-links";
import { projectHost } from "@/domain/integrations/tool-navigation";

export interface PublicFooterProps {
	/** Whether this server publishes the Statistics page. */
	showPublicUsage?: boolean;
}

/** What a signed-in reader finds under Help, for a reader who has no sidebar. */
export function PublicFooter({ showPublicUsage = false }: PublicFooterProps) {
	return (
		<footer className="border-t py-6 text-sm">
			<div className="mx-auto flex max-w-6xl flex-wrap items-center justify-between gap-x-10 gap-y-4 px-4 sm:px-6">
				<nav aria-label="Help" className="flex flex-wrap items-center gap-x-6 gap-y-3">
					<InlineLink tone="muted" render={<Link to="/about" />}>
						{PAGE_LABELS.about}
					</InlineLink>
					{showPublicUsage && (
						<InlineLink tone="muted" render={<Link to="/usage" />}>
							Statistics
						</InlineLink>
					)}
					<InlineLink tone="muted" href={docUrl("home")} external>
						Documentation
					</InlineLink>
					<InlineLink tone="muted" href={releaseNotesUrl()} external>
						What’s new
					</InlineLink>
					<InlineLink
						tone="muted"
						render={<a href={REPOSITORY_URL} target="_blank" rel="noopener noreferrer" />}
					>
						<projectHost.mark aria-hidden className="me-1.5 inline size-4 align-text-bottom" />
						{projectHost.name}
						<OutboundMark />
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
