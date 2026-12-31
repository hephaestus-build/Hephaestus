import { cn } from "cn";
import { InlineLink } from "@/components/ui/inline-link";
import type { NativeState, NativeWorkProps, WorkReason } from "@/integrations/define-integration";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import { headChecks } from "@/integrations/gitlab/items/pull-request/pipeline-state";
import { workMetadata } from "@/integrations/items/work-list-links";

import { adapter } from "@/integrations/gitlab/artwork";
import { capitalise, firstNonBlank, hasText } from "@/lib/text";
import { Badge } from "./Badge";
import { Label as GitLabLabel } from "./Label";
import { issue, mergeRequest, review } from "./states";
import { Age } from "./Timestamp";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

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

function rowState({ item, reference }: NativeWorkProps) {
	const pull = reference.kind === "scm.pull_request";
	const value =
		item.state === "opened" ? "OPEN" : (item.state?.toUpperCase() ?? reference.state?.code);
	const phase = pull && value === "OPEN" && item.draft === true ? "DRAFT" : value;
	const status = phase === undefined ? undefined : adapter.state(reference.kind, phase);
	const Icon = status?.icon ?? (pull ? mergeRequest.OPEN.icon : issue.OPEN.icon);
	const noun = capitalise(reference.noun.one);
	return { status, Icon, noun };
}

/**
 * A GitLab merge request or issue in a list or as one line in a sentence.
 * It names a person only by the name that the tool sent.
 */
export function WorkSummary(props: NativeWorkProps) {
	const { item, reference, link, reason, aside, size } = props;

	const updatedAt = props.hideTime === true ? undefined : item.lastEventAt;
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
						{item.labels.map((label) => (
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
						{attribution("created")}
						{extra}
					</div>
					{aside != null && <div className={css.subtle}>{aside}</div>}
				</div>
				{updatedAt && (
					<div className={cn(css.row, css.subtle, "col-start-2 @2xl/work-row:col-start-3")}>
						<span>
							updated <Age at={updatedAt} />
						</span>
					</div>
				)}
			</div>
		</div>
	);
}
