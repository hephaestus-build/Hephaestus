import { FileDiffIcon } from "@primer/octicons-react";
import { cn } from "cn";
import type { ReactNode } from "react";
import type { GitHubDetail, ProviderReference } from "@/api/types.gen";
import { CopyButton } from "@/components/ui/copy-button";
import { useNow } from "@/hooks/use-now";
import { adapter } from "@/integrations/github/artwork";
import { GitHubChecks } from "@/integrations/github/items/pull-request/Checks";
import { GitHubConversation } from "@/integrations/github/items/pull-request/Conversation";
import { GitHubFilesChanged } from "@/integrations/github/items/pull-request/FilesChanged";
import { GitHubReviewers } from "@/integrations/github/items/pull-request/MergeBox";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import { ScmContent } from "@/integrations/items/ScmContent";
import { address } from "@/lib/external-address";
import { isAvailableReference, isRemovedReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import { firstNonBlank } from "@/lib/text";
import { GitHubComment } from "./Comment";
import { GitHubDiffStat } from "./Diff";
import { GitHubIdentity, type GitHubActor } from "./Identity";
import { GitHubBranch, GitHubReference } from "./Reference";
import { RepositoryLabel } from "./RepositoryLabel";
import { State } from "./State";
import { Timestamp } from "./Timestamp";
import { sidebarParts } from "./work-sidebar";

import c from "@/integrations/github/foundations/Layouts.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";
import r from "@/integrations/github/items/pull-request/Checks.module.css";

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

/** A comment keeps its place in the thread when the tool no longer names who wrote it. */
function commentAuthor(person: ProviderReference | undefined): GitHubActor {
	if (isAvailableReference(person)) {
		const login = firstNonBlank(person.nativeLabel, person.title);
		if (login !== undefined) {
			return {
				kind: "person",
				login,
				name: person.title,
				avatar: address(person.avatarUrl)?.href,
			};
		}
	}
	return {
		kind: "unknown",
		login: isRemovedReference(person) ? "Removed account" : "Unknown account",
	};
}

export interface WorkContentProps {
	detail: GitHubDetail;
	level: 2 | 3;
	afterSummary?: ReactNode;
}

export function WorkContent({ detail, level, afterSummary }: WorkContentProps) {
	const now = new Date(useNow());
	const { author, checks, reviewDecision, type } = detail.work;
	const changes =
		type === "PULL_REQUEST" &&
		(detail.changedFiles != null || detail.additions != null || detail.deletions != null);
	const rollup = checks && adapter.state("scm.check_rollup", checks);
	const decision = reviewDecision && adapter.state("scm.review_decision", reviewDecision);
	return (
		<ScmContent
			detail={detail}
			renderComment={({ author: person, body, createdAt, url }) => (
				<GitHubComment
					thread
					comment={{
						author: commentAuthor(person),
						when: <Timestamp at={createdAt} asOf={now} />,
						whenUrl: url,
						body,
					}}
				/>
			)}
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
			checks={rollup && <State state={rollup} />}
			review={decision && <State state={decision} />}
		>
			{changes ? <ChangedFiles {...detail} /> : null}
		</ScmContent>
	);
}

/** Reviewers, labels and checks, where GitHub puts them beside the conversation. */
export function WorkSidebar({ detail, level }: Pick<WorkContentProps, "detail" | "level">) {
	const parts = sidebarParts(detail);
	if (!parts) {
		return null;
	}
	const { people, labels, snapshot, latestCommit } = parts;
	const { headSha, commitUrl } = detail;
	const Title = `h${level}` as const;
	return (
		<div data-agent-hidden className={cn(s.base, s.stack, c.sidebar)}>
			{people.length > 0 && <GitHubReviewers people={people} level={level} />}
			{labels.length > 0 && (
				<div className={s.stack}>
					<Title className={r.title}>Labels</Title>
					<div className={s.line}>
						{labels.map(({ id, ...label }) => (
							<RepositoryLabel key={id} label={label} />
						))}
					</div>
				</div>
			)}
			{(snapshot ?? latestCommit) !== undefined && (
				<div className={s.stack}>
					<Title className={r.title}>Checks</Title>
					{latestCommit !== undefined && (
						<div className={s.group}>
							Latest commit
							<ProviderLink href={commitUrl}>
								<GitHubReference place={{ kind: "commit", sha: latestCommit.slice(0, 7) }} />
							</ProviderLink>
							<CopyButton value={latestCommit} aria-label="Copy commit hash" />
						</div>
					)}
					{snapshot && (
						<GitHubChecks
							snapshot={snapshot}
							headSha={headSha}
							commitUrl={headSha === snapshot.sha ? commitUrl : undefined}
						/>
					)}
				</div>
			)}
		</div>
	);
}
