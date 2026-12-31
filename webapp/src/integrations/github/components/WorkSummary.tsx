import { cn } from "cn";
import { InlineLink } from "@/components/ui/inline-link";
import { useNow } from "@/hooks/use-now";
import type { NativeWorkProps, WorkReason } from "@/integrations/define-integration";
import { adapter } from "@/integrations/github/artwork";
import { workMetadata } from "@/integrations/items/work-list-links";
import { firstNonBlank } from "@/lib/text";
import { GitHubBranch } from "./Reference";
import { RepositoryLabel } from "./RepositoryLabel";
import { State } from "./State";
import { decisions, issues, pulls, reviewers, rollup, type GitHubSignal } from "./states";
import { Timestamp } from "./Timestamp";
import s from "@/integrations/github/foundations/Primer.module.css";

/** Why work waits for its reader, as the state that GitHub shows for it. */
const reasons = {
	requests: reviewers.REQUESTED,
	changes: reviewers.CHANGES_REQUESTED,
	failed: rollup.FAILURE,
	approved: decisions.APPROVED,
} satisfies Record<WorkReason, GitHubSignal>;

function rowState({ item, reference }: NativeWorkProps) {
	const pull = reference.kind === "scm.pull_request";

	const phase = item.state?.toUpperCase() ?? reference.state?.code;
	const draft = pull && phase === "OPEN" && item.draft === true;
	const state =
		phase === undefined ? undefined : adapter.state(reference.kind, draft ? "DRAFT" : phase);
	const Icon = state?.icon ?? (pull ? pulls.OPEN.icon : issues.OPEN.icon);
	return { state, Icon, pull };
}

export function WorkSummary(props: NativeWorkProps) {
	const { item, reference, link, reason, aside, size } = props;

	const updatedAt = props.hideTime === true ? undefined : item.lastEventAt;
	const now = new Date(useNow());
	const { state, Icon } = rowState(props);
	const number = reference.nativeLabel;
	const title = firstNonBlank(reference.title, number) ?? reference.noun.one;
	const mark = (
		<Icon
			size={16}
			aria-label={state ? `${reference.noun.one} · ${state.label}` : reference.noun.one}
			className={cn("shrink-0", state?.ink)}
		/>
	);
	if (size === "reference") {
		return (
			<InlineLink
				render={link}
				tone="inherit"
				className="inline-flex max-w-full min-w-0 align-middle"
			>
				<span className={cn(s.base, "inline-flex min-w-0 items-center gap-1.5")}>
					{mark}
					{title !== number && (
						<bdi dir="ltr" className={cn(s.muted, "shrink-0")}>
							{number}
						</bdi>
					)}
					<bdi className="truncate">{title}</bdi>
				</span>
			</InlineLink>
		);
	}
	const { address, attribution, extra, requested } = workMetadata(
		props,
		title,
		(name) => <GitHubBranch name={name} />,
		(when) => <Timestamp at={when} asOf={now} />,
	);
	return (
		<div className={cn(s.base, "@container/work-row")}>
			<div className="grid grid-cols-[auto_minmax(0,1fr)] items-start gap-x-2 gap-y-1 px-2 py-2.5 @2xl/work-row:grid-cols-[auto_minmax(0,1fr)_auto]">
				<span className="inline-flex pt-0.5">{mark}</span>
				<div className="grid min-w-0 gap-1">
					<div className="flex flex-wrap items-center gap-x-2 gap-y-1">
						<InlineLink render={link} tone="inherit" className="wrap-anywhere">
							<b>
								<bdi>{title}</bdi>
							</b>
						</InlineLink>
						{item.labels.map((label) => (
							<RepositoryLabel
								key={label.name}
								label={{ name: label.name, color: label.color ?? "" }}
							/>
						))}
					</div>
					<small className={cn(s.muted, "flex flex-wrap items-center gap-x-2 gap-y-1")}>
						{address}
						{reason && (
							<span className="inline-flex items-center gap-x-1">
								<State register="compact" state={reasons[reason]} />
								{requested}
							</span>
						)}
						{attribution("opened")}
						{extra}
					</small>
				</div>
				{updatedAt && (
					<div
						className={cn(
							s.muted,
							"col-start-2 flex flex-wrap items-center gap-2 @2xl/work-row:col-start-3",
						)}
					>
						<small>
							Updated <Timestamp register="compact" at={updatedAt} asOf={now} />
						</small>
					</div>
				)}
				{aside != null && (
					<div className={cn(s.muted, "col-start-2 col-end-[-1] text-xs")}>{aside}</div>
				)}
			</div>
		</div>
	);
}
