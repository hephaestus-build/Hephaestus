import { FileStackIcon } from "lucide-react";
import type { ReactElement } from "react";

import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import {
	shownReviewStatusDef,
	OWN_REVIEW_STATUS_DEFS,
	type ReviewStatus,
} from "@/components/practice-vocabulary/review-status-defs";
import { ReviewStatusBadge } from "@/components/practice-vocabulary/ReviewStatusBadge";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { formatDateTime } from "@/lib/dates";
import { isolated } from "@/lib/isolate-text";
import type { PanelState } from "@/lib/panel-state";

import { EVIDENCE_GONE } from "./team-threads";

/**
 * What the list knows about the reviews of one version. `NONE` is a claim, "No review requested", so it needs every
 * review of the team. `LOADING` and `UNKNOWN` claim nothing.
 */
export type VersionReview =
	| { kind: "LOADING" }
	/** The reviews could not load, or one of them does not say which version it read. */
	| { kind: "UNKNOWN" }
	| { kind: "NONE" }
	/**
	 * The newest review of the version. `open` is the newest one that the project review page can show, and `isNewest`
	 * says if that is the review of the status.
	 */
	| { kind: "REVIEW"; status: ReviewStatus; open?: { reviewId: string; isNewest: boolean } };

export interface SubmittedVersionData {
	versionId: string;
	number: number;
	/** Absent for a version without a title and for one that has ended. */
	title?: string;
	submittedAt: Date;
	/** Its content can still be read. A version that has ended stays in the list and does not say why it ended. */
	available: boolean;
	review: VersionReview;
}

export type SubmittedVersionsState = PanelState<{ versions: readonly SubmittedVersionData[] }>;

export interface SubmittedVersionsProps {
	/** Newest first. */
	state: SubmittedVersionsState;
	/** The team's reviews could not load, so the versions show no review state. */
	reviewsFailure?: { error: unknown; pending: boolean; onRetry: () => void };
	/** The last read of the reviews failed, and the versions show what the read before it answered. */
	stale?: boolean;
	/** Opens one version as it was captured, such as a router `Link`. */
	versionLink: (versionId: string) => ReactElement;
	/** Opens one review, such as a router `Link`. */
	reviewLink: (reviewId: string) => ReactElement;
	/** Asks for the review of the newest version. `headingId` is the heading that takes focus when the control leaves. */
	requestReview: (version: SubmittedVersionData, headingId: string) => ReactElement;
	/** Withdraws one version. `headingId` is the heading that takes focus when the control leaves. */
	withdraw: (version: SubmittedVersionData, headingId: string) => ReactElement;
}

/** The version's name, such as "Journey map, version 2", or only its number once the title is gone. */
export function submittedVersionTitle({
	available,
	title,
	number,
}: Pick<SubmittedVersionData, "available" | "title" | "number">): string {
	if (!available) {
		return `Version ${number}`;
	}
	return `${title === undefined ? "Submitted work" : isolated(title)}, version ${number}`;
}

/**
 * The version's name where several are listed. Each piece of work counts its versions from 1 and the Figma plugin
 * sends no title, so only the time of submission tells two first versions apart.
 */
export function listedVersionTitle(
	version: Pick<SubmittedVersionData, "available" | "title" | "number" | "submittedAt">,
): string {
	return `${submittedVersionTitle(version)}, submitted ${formatDateTime(version.submittedAt)}`;
}

/**
 * Whether a request starts a review: the version has none, or its newest one failed or stopped partway. A request for
 * any other version returns the review that it already has.
 */
function canRequestReview({ available, review }: SubmittedVersionData): boolean {
	return (
		available &&
		(review.kind === "NONE" ||
			(review.kind === "REVIEW" && (review.status === "FAILED" || review.status === "PARTIAL")))
	);
}

/**
 * The section of a team's page with every version of its work that it submitted: the way to what was captured, where
 * the review stands, and a way to withdraw it.
 */
export function SubmittedVersions({
	state,
	reviewsFailure,
	stale = false,
	versionLink,
	reviewLink,
	requestReview,
	withdraw,
}: SubmittedVersionsProps) {
	return (
		<Section
			title="Submitted versions"
			description="Any team member can open or withdraw a submitted version."
		>
			{reviewsFailure !== undefined && (
				<QueryErrorAlert {...reviewsFailure} title="The reviews of these versions could not load" />
			)}
			{stale && <p role="status">Reviews are not updating. Showing the last update.</p>}
			<VersionList
				state={state}
				versionLink={versionLink}
				reviewLink={reviewLink}
				requestReview={requestReview}
				withdraw={withdraw}
			/>
		</Section>
	);
}

function VersionList({
	state,
	versionLink,
	reviewLink,
	requestReview,
	withdraw,
}: Omit<SubmittedVersionsProps, "reviewsFailure" | "stale">) {
	switch (state.status) {
		case "loading": {
			return (
				<div aria-hidden className="flex flex-col gap-2">
					<Skeleton className="h-20 w-full" />
					<Skeleton className="h-20 w-full" />
				</div>
			);
		}
		case "error": {
			return (
				<QueryErrorAlert
					error={state.error}
					title="Submitted versions could not load"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			);
		}
		case "ready": {
			if (state.versions.length === 0) {
				return (
					<EmptyState
						icon={<FileStackIcon />}
						title="No versions yet"
						headingLevel={3}
						description="Your team has not submitted any work yet."
					/>
				);
			}
			return (
				// A div list, as the settings lists are: Safari drops the role of a marker-less native list.
				<div role="list" aria-label="Versions" className="divide-y rounded-lg border">
					{state.versions.map((version, index) => (
						<VersionRow
							key={version.versionId}
							version={version}
							versionLink={versionLink}
							reviewLink={reviewLink}
							requestReview={index === 0 && canRequestReview(version) ? requestReview : undefined}
							withdraw={withdraw}
						/>
					))}
				</div>
			);
		}
	}
}

function VersionRow({
	version,
	versionLink,
	reviewLink,
	requestReview,
	withdraw,
}: { version: SubmittedVersionData } & Pick<
	SubmittedVersionsProps,
	"versionLink" | "reviewLink" | "withdraw"
> &
	Partial<Pick<SubmittedVersionsProps, "requestReview">>) {
	const headingId = `version-${version.versionId}`;
	const title = listedVersionTitle(version);
	return (
		<div role="listitem" className="flex flex-wrap items-start justify-between gap-3 p-4">
			<div className="flex min-w-0 flex-col gap-1 text-sm">
				<h3
					id={headingId}
					tabIndex={-1}
					dir="auto"
					className="font-medium break-words focus-visible:outline-hidden"
				>
					{version.available ? (
						<InlineLink render={versionLink(version.versionId)}>{title}</InlineLink>
					) : (
						title
					)}
				</h3>
				{version.available ? (
					<ReviewState review={version.review} reviewLink={reviewLink} />
				) : (
					<p className="text-muted-foreground">{EVIDENCE_GONE}</p>
				)}
			</div>
			{version.available && (
				<div className="flex flex-col items-start gap-2 sm:items-end">
					{requestReview?.(version, headingId)}
					{withdraw(version, headingId)}
				</div>
			)}
		</div>
	);
}

function ReviewState({
	review,
	reviewLink,
}: {
	review: VersionReview;
	reviewLink: SubmittedVersionsProps["reviewLink"];
}) {
	switch (review.kind) {
		case "LOADING": {
			return <Skeleton aria-hidden className="h-5 w-36" />;
		}
		case "UNKNOWN": {
			return (
				<p className="text-muted-foreground">We could not check if this version has a review.</p>
			);
		}
		case "NONE": {
			return <p className="text-muted-foreground">No review requested</p>;
		}
		case "REVIEW": {
			return (
				<div className="flex flex-wrap items-center gap-2">
					<span className="text-muted-foreground">Review</span>
					<ReviewStatusBadge def={shownReviewStatusDef(OWN_REVIEW_STATUS_DEFS, review.status)} />
					{review.open !== undefined && (
						<InlineLink render={reviewLink(review.open.reviewId)}>
							{review.open.isNewest ? "Open the review" : "Open the earlier review"}
						</InlineLink>
					)}
				</div>
			);
		}
	}
}
