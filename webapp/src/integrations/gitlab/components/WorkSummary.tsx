import { cn } from "cn";
import type { WorkItem, ReviewDecision } from "@/api/types.gen";
import { InlineLink } from "@/components/ui/inline-link";
import type { NativeState, NativeWorkProps, WorkReason } from "@/integrations/define-integration";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import { headChecks } from "@/integrations/gitlab/items/pull-request/pipeline-state";
import { workMetadata } from "@/integrations/items/work-list-links";

import { adapter } from "@/integrations/gitlab/artwork";
import { capitalise, firstNonBlank, hasText } from "@/lib/text";
import { actorFor } from "./actor";
import { AvatarStack } from "./AvatarStack";
import { Badge } from "./Badge";
import { Label as GitLabLabel } from "./Label";
import { issue, mergeRequest, review } from "./states";
import { Age } from "./Timestamp";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

const decisions = {
	APPROVED: review.APPROVED,
	CHANGES_REQUESTED: review.CHANGES_REQUESTED,
	REVIEW_REQUIRED: review.REQUESTED,
} satisfies Record<ReviewDecision, NativeState>;

const ofPipeline = (status: NativeState) => ({
	...status,
	label: `Pipeline ${status.label.toLowerCase()}`,
});

/** Why work waits for its reader, as the state that GitLab shows for it. */
const reasons = {
	requests: { ...review.REQUESTED, label: "Review requested" },
	changes: review.CHANGES_REQUESTED,
	failed: ofPipeline(headChecks.FAILURE),
	approved: review.APPROVED,
} satisfies Record<WorkReason, NativeState>;

function stateOf({ type, state, isDraft }: WorkItem) {
	if (type === "PULL_REQUEST") {
		return isDraft && state === "OPEN" ? mergeRequest.DRAFT : mergeRequest[state];
	}
	return state === "OPEN" ? issue.OPEN : issue.CLOSED;
}

function pipelineOf({ type, checks }: WorkItem) {
	if (type !== "PULL_REQUEST" || !checks || checks === "NONE" || checks === "NO_PIPELINE") {
		return;
	}
	return ofPipeline(headChecks[checks]);
}

function rowState({ item: data, reference }: NativeWorkProps) {
	const listed = "tool" in data ? data : undefined;
	const item = "isDraft" in data ? data : undefined;
	const pull = reference.kind === "scm.pull_request";
	const value =
		listed?.state === "opened" ? "OPEN" : (listed?.state?.toUpperCase() ?? reference.state?.code);
	const phase = pull && value === "OPEN" && listed?.draft === true ? "DRAFT" : value;
	const supplied = phase === undefined ? undefined : adapter.state(reference.kind, phase);
	const status = item ? stateOf(item) : supplied;
	const Icon = status?.icon ?? (pull ? mergeRequest.OPEN.icon : issue.OPEN.icon);
	const noun = capitalise(reference.noun.one);
	return { status, Icon, noun };
}

/**
 * A GitLab merge request or issue in a list or as one line in a sentence.
 * It names a person only by the name that the tool sent.
 */
export function WorkSummary(props: NativeWorkProps) {
	const { item: data, reference, link, reason, aside, size } = props;
	const listed = "tool" in data ? data : undefined;
	const item = "isDraft" in data ? data : undefined;

	const updatedAt = props.hideTime === true ? undefined : (listed?.lastEventAt ?? item?.updatedAt);
	const { status, Icon, noun } = rowState(props);
	const number = reference.nativeLabel;
	const title = firstNonBlank(reference.title, number) ?? noun;
	const mark = (className: string) => (
		<span
			role="img"
			aria-label={status ? `${noun} · ${status.label}` : noun}
			className={cn(css.pair, status?.ink, className)}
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
	const { address, attribution, extra, requested } = workMetadata(
		props,
		title,
		(name) => (
			<bdi dir="ltr">
				<code>{name}</code>
			</bdi>
		),
		(when) => <Age at={when} />,
	);
	const author = actorFor(item?.author?.reference);
	const request = item?.type === "PULL_REQUEST";
	const pipeline = item && pipelineOf(item);
	const decision =
		request && item.state === "OPEN" && item.reviewDecision
			? decisions[item.reviewDecision]
			: undefined;
	const verdicts = new Map(
		(request ? (item.reviewers ?? []) : []).flatMap(({ user, state }) => {
			const actor = actorFor(user.reference);
			return actor ? [[actor, review[state]] as const] : [];
		}),
	);
	return (
		<div className={cn(css.base, "@container/work-row")}>
			<div className="grid grid-cols-[auto_minmax(0,1fr)] items-start gap-x-2 gap-y-1 px-2 py-2.5 @2xl/work-row:grid-cols-[auto_minmax(0,1fr)_auto]">
				{mark("mt-0.5")}
				<div className={css.stack}>
					<div className={css.row}>
						<InlineLink render={link} tone="inherit" className="wrap-anywhere">
							<b>
								<bdi>{title}</bdi>
							</b>
						</InlineLink>
						{listed?.labels.map((label) => (
							<GitLabLabel key={label.name} label={label} register="compact" />
						))}
					</div>
					<div className={cn(css.row, css.subtle)}>
						{address}
						{reason && (
							<span className={css.pair}>
								<Badge value={reasons[reason]} register="compact" />
								{requested}
							</span>
						)}
						{attribution(author?.name, "created")}
						{extra}
					</div>
					{aside != null && <div className={css.subtle}>{aside}</div>}
				</div>
				{(pipeline != null || decision != null || verdicts.size > 0 || updatedAt != null) && (
					<div className={cn(css.row, css.subtle, "col-start-2 @2xl/work-row:col-start-3")}>
						{pipeline && <Badge value={pipeline} register="compact" />}
						{decision && <Badge value={decision} register="compact" />}
						<AvatarStack
							actors={[...verdicts.keys()]}
							label="Reviewers"
							standing={(actor) => verdicts.get(actor)}
						/>
						{updatedAt && (
							<span>
								updated <Age at={updatedAt} />
							</span>
						)}
					</div>
				)}
			</div>
		</div>
	);
}
