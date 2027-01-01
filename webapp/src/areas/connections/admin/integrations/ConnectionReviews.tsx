import { useId } from "react";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import {
	REVIEW_STATUS_DEFS,
	shownReviewStatusDef,
} from "@/components/practice-vocabulary/review-status-defs";
import { Button } from "@/components/ui/button";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { InlineLink } from "@/components/ui/inline-link";
import { Item, ItemActions, ItemContent, ItemDescription, ItemTitle } from "@/components/ui/item";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import type { PanelState } from "@/lib/panel-state";

interface ConnectionReviewsProps {
	source: "GitHub" | "GitLab" | "Outline" | "Figma";
	/**
	 * Whether Hephaestus reads the work that it reviews. `stopped` means that a problem of the
	 * connection stops the sync. `unavailable` means that the list could not confirm a reader.
	 */
	reading: "loading" | "empty" | "waiting" | "ready" | "stopped" | "unavailable";
	permission: PanelState<{ enabled: boolean; reviewsEnabled: boolean }>;
	saving?: "allow" | "private";
	onChange: (enabled: boolean) => void;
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

/** The permission applies to this connection. The last review can predate a change to that permission. */
export function ConnectionReviews({
	source,
	reading,
	permission,
	saving,
	onChange,
	latest,
}: ConnectionReviewsProps) {
	const questionId = useId();
	const { entries, changeName } = {
		GitHub: { entries: "repositories", changeName: "pull request" },
		GitLab: { entries: "projects", changeName: "merge request" },
		Outline: { entries: "collections", changeName: "document" },
		Figma: { entries: "files", changeName: "design" },
	}[source];
	const actions = {
		GitHub: "Hephaestus can post comments, reply, react, and edit its own comments.",
		GitLab: "Hephaestus can post comments, reply, react, and edit its own comments.",
		Outline:
			"Hephaestus can post comments, reply, react, and edit its own comments. It can also resolve and reopen threads it started.",
		Figma:
			"Hephaestus can post comments, reply, and react in the files that everyone in this workspace can see. It posts a correction as a reply.",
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
				{permission.status === "loading" && (
					<LoadingRegion label="Checking permission to comment…">
						<Skeleton className="h-12 w-full" />
					</LoadingRegion>
				)}
				{permission.status === "error" && (
					<QueryErrorAlert title="We could not check the permission to comment" {...permission} />
				)}
				{permission.status === "ready" &&
					!permission.reviewsEnabled &&
					(reading === "ready" || reading === "waiting") && (
						<div className="space-y-2" role="group" aria-labelledby={questionId}>
							<p className="text-sm font-medium" id={questionId}>
								May Hephaestus comment in these {entries}?
							</p>
							<p className="text-sm text-muted-foreground">
								Both choices turn on Reviews. If you choose yes, {actions} Otherwise, each author
								sees feedback only on their private page.
							</p>
							<div className="flex flex-wrap gap-2">
								<Button
									variant="outline"
									pending={saving === "private"}
									disabled={saving === "allow"}
									onClick={() => onChange(false)}
								>
									{saving === "private" ? "Turning on Reviews…" : "No, keep feedback private"}
								</Button>
								<Button
									pending={saving === "allow"}
									disabled={saving === "private"}
									onClick={() => onChange(true)}
								>
									{saving === "allow" ? "Turning on Reviews…" : "Yes, allow comments"}
								</Button>
							</div>
						</div>
					)}
				{permission.status === "ready" &&
					permission.reviewsEnabled &&
					((reading !== "empty" && reading !== "loading") || permission.enabled) && (
						<Field orientation="horizontal">
							<FieldContent>
								<FieldLabel>May Hephaestus comment in these {entries}?</FieldLabel>
								<FieldDescription>
									{actions} Turn this off to keep feedback on each author’s private page.
								</FieldDescription>
							</FieldContent>
							<Switch
								data-agent-confirm={
									permission.enabled
										? `Stops Hephaestus from commenting in these ${entries}.`
										: `Lets Hephaestus comment in these ${entries}.`
								}
								checked={permission.enabled}
								pending={saving !== undefined}
								disabled={
									!permission.enabled && (reading === "unavailable" || reading === "stopped")
								}
								onCheckedChange={(enabled, details) => {
									details.cancel();
									onChange(enabled);
								}}
							/>
						</Field>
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
