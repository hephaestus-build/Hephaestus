import { cn } from "cn";
import type { WorkItem } from "@/api/types.gen";
import { InlineLink } from "@/components/ui/inline-link";
import { useNow } from "@/hooks/use-now";
import type { NativeWorkProps } from "@/integrations/define-integration";
import { adapter } from "@/integrations/github/artwork";
import { workMetadata } from "@/integrations/items/work-list-links";
import { isAvailableReference } from "@/lib/item-reference";
import { firstNonBlank } from "@/lib/text";
import { GitHubAvatars } from "./Identity";
import { GitHubBranch } from "./Reference";
import { RepositoryLabel } from "./RepositoryLabel";
import { State } from "./State";
import { checks, decisions, issues, pulls, reviewers, rollup } from "./states";
import { Timestamp } from "./Timestamp";
import { reviewersOf } from "./work-sidebar";
import s from "@/integrations/github/foundations/Primer.module.css";

function reviewState(item: WorkItem) {
	if (item.reviewDecision === "CHANGES_REQUESTED") {
		return reviewers.CHANGES_REQUESTED;
	}
	if (item.reviewDecision === "APPROVED") {
		return reviewers.APPROVED;
	}
	if (
		item.reviewers?.some(({ state }) => state === "REQUESTED") === true ||
		(item.requestedTeams?.length ?? 0) > 0
	) {
		return reviewers.REQUESTED;
	}
	return item.reviewDecision && decisions[item.reviewDecision];
}

function reviewFacts(item: WorkItem | undefined, pull: boolean) {
	const author = isAvailableReference(item?.author?.reference)
		? firstNonBlank(
				item.author.reference.nativeLabel,
				item.author.login,
				item.author.reference.title,
			)
		: undefined;
	const decision = pull && item?.state === "OPEN" ? reviewState(item) : undefined;
	let check;
	if (pull && item?.checks && item.checks !== "NO_PIPELINE" && item.checks !== "NONE") {
		check = item.checks === "SKIPPED" ? checks.SKIPPED : rollup[item.checks];
	}
	const actors = item ? reviewersOf(item).map(({ actor }) => actor) : [];
	return { author, decision, check, actors };
}

function rowState({ item: data, reference }: NativeWorkProps) {
	const listed = "tool" in data ? data : undefined;
	const item = "isDraft" in data ? data : undefined;
	const pull = reference.kind === "scm.pull_request";

	const phase = listed?.state?.toUpperCase() ?? item?.state ?? reference.state?.code;
	const draft = pull && phase === "OPEN" && (listed?.draft ?? item?.isDraft) === true;
	const state =
		phase === undefined ? undefined : adapter.state(reference.kind, draft ? "DRAFT" : phase);
	const Icon = state?.icon ?? (pull ? pulls.OPEN.icon : issues.OPEN.icon);
	return { state, Icon, pull };
}

export function WorkSummary(props: NativeWorkProps) {
	const { item: data, reference, link, aside, size } = props;
	const listed = "tool" in data ? data : undefined;
	const item = "isDraft" in data ? data : undefined;

	const updatedAt = props.hideTime === true ? undefined : (listed?.lastEventAt ?? item?.updatedAt);
	const now = new Date(useNow());
	const { state, Icon, pull } = rowState(props);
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
	const { address, attribution, extra } = workMetadata(
		props,
		title,
		(name) => <GitHubBranch name={name} />,
		(when) => <Timestamp at={when} asOf={now} />,
	);
	const { author, decision, check, actors } = reviewFacts(item, pull);
	return (
		<div className={cn(s.base, "@container/work-row", size === "card" && "rounded-lg border p-1")}>
			<div className="grid grid-cols-[auto_minmax(0,1fr)] items-start gap-x-2 gap-y-1 px-2 py-2.5 @2xl/work-row:grid-cols-[auto_minmax(0,1fr)_auto]">
				<span className="inline-flex pt-0.5">{mark}</span>
				<div className="grid min-w-0 gap-1">
					<div className="flex flex-wrap items-center gap-x-2 gap-y-1">
						<InlineLink render={link} tone="inherit" className="wrap-anywhere">
							<b>
								<bdi>{title}</bdi>
							</b>
						</InlineLink>
						{listed?.labels.map((label) => (
							<RepositoryLabel
								key={label.name}
								label={{ name: label.name, color: label.color ?? "" }}
							/>
						))}
						{check && <State register="compact" state={check} />}
					</div>
					<small className={cn(s.muted, "flex flex-wrap items-center gap-x-2 gap-y-1")}>
						{address}
						{attribution(author, "opened")}
						{extra}
						{decision && <State register="compact" state={decision} />}
					</small>
				</div>
				{(actors.length > 0 || updatedAt) && (
					<div
						className={cn(
							s.muted,
							"col-start-2 flex flex-wrap items-center gap-2 @2xl/work-row:col-start-3",
						)}
					>
						{actors.length > 0 && (
							<span>
								<span className="sr-only">Reviewers </span>
								<GitHubAvatars actors={actors.slice(0, 4)} register="compact" />
							</span>
						)}
						{updatedAt && (
							<small>
								Updated <Timestamp register="compact" at={updatedAt} asOf={now} />
							</small>
						)}
					</div>
				)}
				{aside != null && (
					<div className={cn(s.muted, "col-start-2 col-end-[-1] text-xs")}>{aside}</div>
				)}
			</div>
		</div>
	);
}
