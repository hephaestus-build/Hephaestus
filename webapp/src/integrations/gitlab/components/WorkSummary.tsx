import { cn } from "cn";
import type { ReviewDecision } from "@/api/types.gen";
import { InlineLink } from "@/components/ui/inline-link";
import type { NativeState, NativeWorkProps } from "@/integrations/define-integration";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import { headChecks } from "@/integrations/gitlab/items/pull-request/pipeline-state";
import { isAvailableReference } from "@/lib/item-reference";
import { capitalise, firstNonBlank, hasText } from "@/lib/text";
import { actorFor } from "./actor";
import { AvatarStack } from "./AvatarStack";
import { Badge } from "./Badge";
import { issue, mergeRequest, review } from "./states";
import { Age } from "./Timestamp";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

const decisions = {
	APPROVED: review.APPROVED,
	CHANGES_REQUESTED: review.CHANGES_REQUESTED,
	REVIEW_REQUIRED: review.REQUESTED,
} satisfies Record<ReviewDecision, NativeState>;

function stateOf({ type, state, isDraft }: NativeWorkProps["item"]) {
	if (type === "PULL_REQUEST") {
		return isDraft && state === "OPEN" ? mergeRequest.DRAFT : mergeRequest[state];
	}
	return state === "OPEN" ? issue.OPEN : issue.CLOSED;
}

function pipelineOf({ type, checks }: NativeWorkProps["item"]) {
	if (type !== "PULL_REQUEST" || !checks || checks === "NONE" || checks === "NO_PIPELINE") {
		return;
	}
	const status = headChecks[checks];
	return { ...status, label: `Pipeline ${status.label.toLowerCase()}` };
}

/**
 * A GitLab merge request or issue in a list, in a card, or as one line in a sentence.
 * It names a person only by the name that the tool sent.
 */
export function WorkSummary({ item, reference, size, link, hidePlace, aside }: NativeWorkProps) {
	const status = stateOf(item);
	const Icon = status.icon;
	const noun = capitalise(reference.noun.one);
	const number = reference.nativeLabel;
	const title = firstNonBlank(reference.title, number) ?? noun;
	const mark = (className: string) => (
		<span
			role="img"
			aria-label={`${noun} · ${status.label}`}
			className={cn(css.pair, status.ink, className)}
		>
			<Icon size={glSize.icon} aria-hidden />
		</span>
	);
	if (size === "reference") {
		return (
			<InlineLink
				render={link}
				tone="inherit"
				className="inline-flex max-w-full min-w-0 align-middle"
			>
				<span className={cn(css.base, css.pair, "min-w-0")}>
					{mark("shrink-0")}
					<bdi className="truncate">{title}</bdi>
					{hasText(number) && number !== title && (
						<bdi dir="ltr" className={cn(css.subtle, "shrink-0")}>
							{number}
						</bdi>
					)}
				</span>
			</InlineLink>
		);
	}
	const { place } = reference;
	const project =
		hidePlace !== true && isAvailableReference(place)
			? firstNonBlank(place.path, place.nativeLabel, place.title)
			: undefined;
	const author = actorFor(item.author?.reference);
	const request = item.type === "PULL_REQUEST";
	const pipeline = pipelineOf(item);
	const decision =
		request && item.state === "OPEN" && item.reviewDecision
			? decisions[item.reviewDecision]
			: undefined;
	const reviewers = request
		? (item.reviewers ?? []).flatMap(({ user }) => actorFor(user.reference) ?? [])
		: [];
	return (
		<div className={cn(css.base, css.workRow, size === "card" && css.panel)}>
			<div className={cn(css.stack, css.mainInfo)}>
				<div className={css.pair}>
					{mark("mt-0.5 shrink-0 self-start")}
					<InlineLink render={link} tone="inherit" className="wrap-anywhere">
						<b>
							<bdi>{title}</bdi>
						</b>
					</InlineLink>
				</div>
				<div className={cn(css.row, css.subtle)}>
					{(project !== undefined || (hasText(number) && number !== title)) && (
						<bdi dir="ltr">
							{project}
							{number !== title && number}
						</bdi>
					)}
					{item.createdAt && (
						<span>
							created <Age at={item.createdAt} />
							{author && (
								<>
									{" "}
									by <bdi>{author.name}</bdi>
								</>
							)}
						</span>
					)}
					{!item.createdAt && author && <bdi>{author.name}</bdi>}
				</div>
				{aside != null && <div className={css.subtle}>{aside}</div>}
			</div>
			<div className={cn(css.row, css.subtle, css.controls)}>
				{pipeline && <Badge value={pipeline} register="compact" />}
				{decision && <Badge value={decision} register="compact" />}
				<AvatarStack actors={reviewers} label="Reviewers" />
				{item.updatedAt && (
					<span>
						updated <Age at={item.updatedAt} />
					</span>
				)}
			</div>
		</div>
	);
}
