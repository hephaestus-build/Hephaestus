import { cn } from "cn";
import { InlineLink } from "@/components/ui/inline-link";
import { useNow } from "@/hooks/use-now";
import type { NativeWorkProps } from "@/integrations/define-integration";
import { isAvailableReference } from "@/lib/item-reference";
import { firstNonBlank } from "@/lib/text";
import { GitHubAvatars } from "./Identity";
import { State } from "./State";
import { checks, decisions, issues, pulls, reviewers, rollup } from "./states";
import { Timestamp } from "./Timestamp";
import { reviewersOf } from "./work-sidebar";
import s from "@/integrations/github/foundations/Primer.module.css";

function reviewState(item: NativeWorkProps["item"]) {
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

export function WorkSummary({ item, reference, hidePlace, link, aside, size }: NativeWorkProps) {
	const now = new Date(useNow());
	const pull = item.type === "PULL_REQUEST";
	const state = pull
		? pulls[item.state === "OPEN" && item.isDraft ? "DRAFT" : item.state]
		: issues[item.state === "OPEN" ? "OPEN" : "CLOSED"];
	const Icon = state.icon;
	const number = reference.nativeLabel;
	const title = firstNonBlank(reference.title, number) ?? reference.noun.one;
	const mark = (
		<Icon
			size={16}
			aria-label={`${reference.noun.one} · ${state.label}`}
			className={cn("shrink-0", state.ink)}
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
	const { place } = reference;
	const repository =
		hidePlace !== true && isAvailableReference(place)
			? firstNonBlank(place.path, place.nativeLabel, place.title)
			: undefined;
	const author = isAvailableReference(item.author?.reference)
		? firstNonBlank(
				item.author.reference.nativeLabel,
				item.author.login,
				item.author.reference.title,
			)
		: undefined;
	const decision = pull && item.state === "OPEN" ? reviewState(item) : undefined;
	let check;
	if (pull && item.checks && item.checks !== "NO_PIPELINE" && item.checks !== "NONE") {
		check = item.checks === "SKIPPED" ? checks.SKIPPED : rollup[item.checks];
	}
	const actors = reviewersOf(item).map(({ actor }) => actor);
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
						{check && (
							<State
								register="compact"
								state={item.checks === "FAILURE" ? { ...check, label: "Checks failing" } : check}
							/>
						)}
					</div>
					<small className={cn(s.muted, "flex flex-wrap items-center gap-x-2 gap-y-1")}>
						{(repository !== undefined || (number !== undefined && number !== title)) && (
							<bdi dir="ltr">
								{repository}
								{title !== number && number}
							</bdi>
						)}
						{item.createdAt && (
							<span>
								opened <Timestamp at={item.createdAt} asOf={now} />
								{author !== undefined && (
									<>
										{" "}
										by <bdi>{author}</bdi>
									</>
								)}
							</span>
						)}
						{!item.createdAt && author !== undefined && <bdi>{author}</bdi>}
						{decision && <State register="compact" state={decision} />}
					</small>
				</div>
				{(actors.length > 0 || item.updatedAt) && (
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
						{item.updatedAt && (
							<small>
								Updated <Timestamp register="compact" at={item.updatedAt} asOf={now} />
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
