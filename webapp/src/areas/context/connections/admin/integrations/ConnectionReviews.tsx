import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Item, ItemActions, ItemContent, ItemDescription, ItemTitle } from "@/components/ui/item";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { REVIEW_STATUS_DEFS, shownReviewStatusDef } from "@/domain/reviews/review-status-defs";
import type { PanelState } from "@/lib/panel-state";

interface ConnectionReviewsProps {
	source: "GitHub" | "GitLab" | "Outline" | "Figma";
	/**
	 * Whether Hephaestus reads the work that it reviews. `stopped` means that a problem of the
	 * connection stops the sync. `unavailable` means that the list could not confirm a reader.
	 */
	reading: "loading" | "empty" | "waiting" | "ready" | "stopped" | "unavailable";
	/** Whether Reviews are on in this workspace. */
	reviewsEnabled: boolean;
	turningOn?: boolean;
	onTurnOn: () => void;
	latest: PanelState<{
		change?: {
			title: string;
			url?: string;
			seenAt: Date;
			status?: string;
			explanation?: string;
		};
	}>;
}

/** What Hephaestus can review through this connection, and the last change that it saw. */
export function ConnectionReviews({
	source,
	reading,
	reviewsEnabled,
	turningOn,
	onTurnOn,
	latest,
}: ConnectionReviewsProps) {
	const { entries, changeName } = {
		GitHub: { entries: "repositories", changeName: "pull request" },
		GitLab: { entries: "projects", changeName: "merge request" },
		Outline: { entries: "collections", changeName: "document" },
		Figma: { entries: "files", changeName: "design" },
	}[source];
	const readingStatus = {
		loading: "Checking what Hephaestus can read…",
		empty: `Choose ${entries} to review.`,
		waiting: "Waiting for the first sync.",
		ready: `Hephaestus can read these ${entries}.`,
		stopped: "Reviews wait until the connection syncs again.",
		unavailable: "We could not confirm what Hephaestus can read.",
	};
	return (
		<Section level={3} title="Reviews">
			<div className="space-y-4">
				<p className="text-sm" role="status">
					{readingStatus[reading]}
				</p>
				{!reviewsEnabled && (reading === "ready" || reading === "waiting") && (
					<div className="space-y-2">
						<p className="text-sm text-muted-foreground">Reviews are off in this workspace.</p>
						<Button pending={turningOn} onClick={onTurnOn}>
							{turningOn === true ? "Turning on Reviews…" : "Turn on Reviews"}
						</Button>
					</div>
				)}
				{latest.status === "loading" && (
					<LoadingRegion label={`Loading the latest ${changeName}…`}>
						<Skeleton className="h-16 w-full" />
					</LoadingRegion>
				)}
				{latest.status === "error" && (
					<QueryErrorAlert title={`We could not load the latest ${changeName}`} {...latest} />
				)}
				{latest.status === "ready" && latest.change === undefined && reading === "ready" && (
					<p className="text-sm text-muted-foreground">No {changeName} is available to show.</p>
				)}
				{latest.status === "ready" && latest.change !== undefined && (
					<Item variant="outline">
						<ItemContent>
							<ItemDescription>
								Last {changeName} seen <RelativeTime value={latest.change.seenAt} />
							</ItemDescription>
							<ItemTitle className="wrap-anywhere">
								{latest.change.url === undefined ? (
									latest.change.title
								) : (
									<InlineLink href={latest.change.url}>{latest.change.title}</InlineLink>
								)}
							</ItemTitle>
							{latest.change.explanation !== undefined && (
								<ItemDescription>{latest.change.explanation}</ItemDescription>
							)}
						</ItemContent>
						{latest.change.status !== undefined && (
							<ItemActions>
								<StatusBadge def={shownReviewStatusDef(REVIEW_STATUS_DEFS, latest.change.status)} />
							</ItemActions>
						)}
					</Item>
				)}
			</div>
		</Section>
	);
}
