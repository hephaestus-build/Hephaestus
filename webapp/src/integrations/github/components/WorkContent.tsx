import { FileDiffIcon } from "@primer/octicons-react";
import { cn } from "cn";
import type { ReactNode } from "react";
import type { GitHubDetail } from "@/api/types.gen";
import { CopyButton } from "@/components/ui/copy-button";
import { adapter } from "@/integrations/github/artwork";
import { GitHubChecks } from "@/integrations/github/items/pull-request/Checks";
import { GitHubConversation } from "@/integrations/github/items/pull-request/Conversation";
import { GitHubFilesChanged } from "@/integrations/github/items/pull-request/FilesChanged";
import {
	GitHubReviewers,
	type GitHubReviewer,
} from "@/integrations/github/items/pull-request/MergeBox";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import { ScmContent } from "@/integrations/items/ScmContent";
import { formatDateTime } from "@/lib/dates";
import { address } from "@/lib/external-address";
import { isAvailableReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import { firstNonBlank, hasText } from "@/lib/text";
import { GitHubComment } from "./Comment";
import { GitHubDiffStat } from "./Diff";
import { GitHubIdentity } from "./Identity";
import { GitHubBranch, GitHubReference } from "./Reference";
import { RepositoryLabel } from "./RepositoryLabel";
import { State } from "./State";

import s from "@/integrations/github/foundations/Primer.module.css";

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
	const { author, checks, reviewDecision, reviewers, requestedTeams, type } = detail.work;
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
			renderComment={({ author: person, body, createdAt, url }) => {
				const when = formatDateTime(createdAt);
				if (!isAvailableReference(person) || !hasText(person.nativeLabel)) {
					return (
						<div>
							<ProviderLink href={url}>{when}</ProviderLink>
							<p dir="auto" className="whitespace-pre-wrap">
								{body}
							</p>
						</div>
					);
				}
				return (
					<GitHubComment
						thread
						comment={{
							author: {
								kind: "person",
								login: person.nativeLabel,
								name: person.title,
								avatar: address(person.avatarUrl)?.href,
							},
							when,
							whenUrl: url,
							body,
						}}
					/>
				);
			}}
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
			renderDescription={(body) =>
				author && isAvailableReference(author.reference) ? (
					<GitHubConversation
						description={{
							author: {
								kind: "person",
								login: author.login,
								name: author.reference.title,
								avatar: address(author.reference.avatarUrl)?.href,
							},
							body,
						}}
					/>
				) : (
					body
				)
			}
			renderFiles={(files, notes) => <GitHubFilesChanged files={files} notes={notes} />}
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
						<GitHubChecks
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
