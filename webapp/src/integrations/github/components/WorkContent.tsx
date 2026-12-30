import { FileDiffIcon } from "@primer/octicons-react";
import { cn } from "cn";
import type { ReactNode } from "react";
import type { GitHubDetail } from "@/api/types.gen";
import { CopyButton } from "@/components/ui/copy-button";
import { adapter } from "@/integrations/github/artwork";
import {
	GitHubReviewers,
	GitHubCheckRun,
	type GitHubReviewer,
} from "@/integrations/github/items/pull-request/MergeBox";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import { ScmContent } from "@/integrations/items/ScmContent";
import { asDate, durationBetween, formatDateTime } from "@/lib/dates";
import { address } from "@/lib/external-address";
import { isAvailableReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import { firstNonBlank } from "@/lib/text";
import { GitHubDiff, GitHubDiffStat } from "./Diff";
import { GitHubIdentity } from "./Identity";
import { GitHubBranch, GitHubReference } from "./Reference";
import { RepositoryLabel } from "./RepositoryLabel";
import { State } from "./State";

import s from "@/integrations/github/foundations/Primer.module.css";
import r from "@/integrations/github/items/pull-request/Checks.module.css";

function CheckRuns({
	snapshot,
	headSha,
	commitUrl,
}: {
	snapshot: NonNullable<GitHubDetail["checkRuns"]>;
	headSha?: string;
	commitUrl?: string;
}) {
	const { runs, sha, observedAt, complete } = snapshot;
	const observed = asDate(observedAt);
	return (
		<div className={cn(s.base, s.stack)}>
			<div className={cn(s.group, s.muted)}>
				Checks for{" "}
				<ProviderLink href={commitUrl}>
					<GitHubReference
						place={{
							kind: "commit",
							sha:
								headSha !== sha && headSha?.slice(0, 7) === sha.slice(0, 7) ? sha : sha.slice(0, 7),
						}}
					/>
				</ProviderLink>
				<CopyButton value={sha} aria-label="Copy checked commit hash" />
				{observed && <time dateTime={observed.toISOString()}>{formatDateTime(observed)}</time>}
				{!complete && <span>Some checks may be missing.</span>}
			</div>
			{runs.length > 0 && (
				<div className={cn(s.box, r.outcomes)}>
					<details open={runs.length <= 5}>
						<summary>
							{formatNumber(runs.length)} {runs.length === 1 ? "check" : "checks"}
						</summary>
						{runs.map(({ name, state, group, url, startedAt, finishedAt, finished }, index) => {
							const start = asDate(startedAt);
							const end = asDate(finishedAt);
							const duration =
								finished && start && end && end >= start ? durationBetween(start, end) : undefined;
							return (
								<GitHubCheckRun
									key={index}
									run={{ name, state: state.toUpperCase(), group, href: url, duration }}
								/>
							);
						})}
					</details>
				</div>
			)}
		</div>
	);
}

function ChangedFiles({
	changedFiles,
	additions,
	deletions,
}: Pick<GitHubDetail, "changedFiles" | "additions" | "deletions">) {
	return (
		<div className={cn(s.base, s.group)}>
			{changedFiles != null && (
				<span className={s.line}>
					<FileDiffIcon aria-hidden />
					{formatNumber(changedFiles)} {changedFiles === 1 ? "file changed" : "files changed"}
				</span>
			)}
			{additions != null && deletions != null ? (
				<GitHubDiffStat changes={{ additions, deletions }} />
			) : (
				<>
					{additions != null && <b className={cn(s.ink, s.green)}>+{formatNumber(additions)}</b>}
					{deletions != null && <b className={cn(s.ink, s.red)}>−{formatNumber(deletions)}</b>}
				</>
			)}
		</div>
	);
}

export interface WorkContentProps {
	detail: GitHubDetail;
	level: 2 | 3;
	afterSummary?: ReactNode;
}

export function WorkContent({ detail, level, afterSummary }: WorkContentProps) {
	const { checks, reviewDecision, reviewers, requestedTeams, type } = detail.work;
	const { headSha, commitUrl } = detail;
	const people: GitHubReviewer[] = [];
	if (type === "PULL_REQUEST") {
		for (const {
			user: { reference, login },
			state,
		} of reviewers ?? []) {
			if (isAvailableReference(reference)) {
				people.push({
					actor: {
						kind: "person",
						login,
						name: reference.title,
						avatar: address(reference.avatarUrl)?.href,
					},
					href: reference.url,
					state,
				});
			}
		}
		for (const { reference } of requestedTeams ?? []) {
			if (!isAvailableReference(reference)) {
				continue;
			}
			const login = firstNonBlank(reference.nativeLabel, reference.title);
			if (login !== undefined) {
				people.push({
					actor: {
						kind: "team",
						login,
						name: reference.title,
						avatar: address(reference.avatarUrl)?.href,
					},
					href: reference.url,
					state: "REQUESTED",
				});
			}
		}
	}
	const changes =
		type === "PULL_REQUEST" &&
		(detail.changedFiles != null || detail.additions != null || detail.deletions != null);
	const snapshot = type === "PULL_REQUEST" ? detail.checkRuns : undefined;
	const showHead = type === "PULL_REQUEST" && headSha !== undefined && headSha !== snapshot?.sha;
	const rollup = checks && adapter.state("scm.check_rollup", checks);
	const decision = reviewDecision && adapter.state("scm.review_decision", reviewDecision);
	return (
		<ScmContent
			detail={detail}
			level={level}
			afterSummary={afterSummary}
			renderAuthor={({ login, title, avatarUrl, url }) => (
				<ProviderLink href={url}>
					<GitHubIdentity
						actor={{ kind: "person", login, name: title, avatar: address(avatarUrl)?.href }}
					/>
				</ProviderLink>
			)}
			renderBranch={(name) => <GitHubBranch name={name} />}
			renderDiff={(diff) => <GitHubDiff diff={diff} register="native" />}
			renderDiffStat={({ additions, deletions }) => (
				<ChangedFiles additions={additions} deletions={deletions} />
			)}
			renderLabel={(label) => <RepositoryLabel label={label} />}
			checks={rollup && <State state={rollup} />}
			review={decision && <State state={decision} />}
		>
			{changes || people.length > 0 || snapshot || showHead ? (
				<>
					{changes && <ChangedFiles {...detail} />}
					{people.length > 0 ? <GitHubReviewers people={people} /> : null}
					{showHead && (
						<div className={cn(s.base, s.group)}>
							<b>Latest commit</b>
							<ProviderLink href={commitUrl}>
								<GitHubReference place={{ kind: "commit", sha: headSha.slice(0, 7) }} />
							</ProviderLink>
							<CopyButton value={headSha} aria-label="Copy commit hash" />
						</div>
					)}
					{snapshot && (
						<CheckRuns
							snapshot={snapshot}
							headSha={headSha}
							commitUrl={headSha === snapshot.sha ? commitUrl : undefined}
						/>
					)}
				</>
			) : null}
		</ScmContent>
	);
}
