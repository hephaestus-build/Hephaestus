import type { MemberReviewReadiness, ProfileReviewRef } from "@/api/types.gen";
import {
	firstReviewContent,
	type FirstReviewInput,
} from "@/components/practice-vocabulary/first-review";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import {
	Empty,
	EmptyContent,
	EmptyDescription,
	EmptyHeader,
	EmptyMedia,
	EmptyTitle,
} from "@/components/ui/empty";
import { useWorkProvider } from "@/lib/work-provider-context";

/**
 * Whether the first-run state speaks for an empty feedback list: a reason no review can run always
 * does, and a first review under way and the day-one explanation do until a review records something.
 */
export function firstRunApplies(
	readiness: MemberReviewReadiness,
	reviewed: boolean,
	activeReview?: ProfileReviewRef,
): boolean {
	const blocked = readiness.blocker !== null && readiness.blocker !== "PERSON_ERASED";
	return blocked || (!reviewed && (readiness.blocker === null || activeReview !== undefined));
}

/** The first-run state as the empty feedback list shows it. */
export function ProfileFirstRun(props: FirstReviewInput) {
	const content = firstReviewContent(props, useWorkProvider());
	if (content === undefined) {
		return null;
	}
	const { icon, title, description, action, notes } = content;
	return (
		<Empty>
			<EmptyHeader>
				<EmptyMedia variant="icon">{icon}</EmptyMedia>
				<EmptyTitle>{title}</EmptyTitle>
				<EmptyDescription>{description}</EmptyDescription>
			</EmptyHeader>
			{(notes !== undefined || action !== undefined) && (
				<EmptyContent>
					{notes !== undefined && (
						<div className="flex flex-col gap-2 text-sm text-muted-foreground">{notes}</div>
					)}
					{action}
				</EmptyContent>
			)}
		</Empty>
	);
}

/**
 * Beside feedback the reader already has: their AI choice keeps new reviews from their work. Nothing
 * for any other reason, and nothing while a first review runs.
 */
export function AiChoiceStopsReviews(props: FirstReviewInput) {
	const content = firstReviewContent(props, useWorkProvider());
	if (content?.blocker !== "NO_AI" && content?.blocker !== "NO_IN_HOUSE_MODEL") {
		return null;
	}
	return (
		<Alert>
			{content.icon}
			<AlertTitle>{content.title}</AlertTitle>
			<AlertDescription>
				<div className="flex flex-col items-start gap-2">
					<p>{content.description}</p>
					{content.notes}
					{content.action}
				</div>
			</AlertDescription>
		</Alert>
	);
}
