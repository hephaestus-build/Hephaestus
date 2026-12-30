import { GitCommitIcon } from "@primer/octicons-react";
import { cn } from "cn";
import type { Register } from "@/integrations/define-integration";
import { GitHubDiff, type GitHubDiffData } from "@/integrations/github/components/Diff";
import { Progress } from "@/integrations/github/components/Progress";
import { GitHubFiles, type GitHubFile } from "@/integrations/github/items/repository/Repository";
import { formatNumber } from "@/lib/numbers";
import { GitHubPullHeader, type GitHubPull } from "./Work";
import c from "@/integrations/github/foundations/Layouts.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

export function GitHubFilesChanged({
	work,
	earlierRevision,
	tree,
	diffs,
	viewed,
	layout = "unified",
	register = "native",
}: {
	work: GitHubPull;
	earlierRevision?: string;
	tree: readonly GitHubFile[];
	diffs: readonly GitHubDiffData[];
	viewed?: number;
	layout?: "unified" | "split";
	register?: Register;
}) {
	return (
		<div className={cn(s.base, s.stack, s.frame)}>
			<GitHubPullHeader work={work} tab="Files changed" register={register} />
			{earlierRevision !== undefined && (
				<span className={cn(s.line, s.muted)}>
					<GitCommitIcon /> Earlier revision <code>{earlierRevision}</code>
				</span>
			)}
			{work.files !== undefined && viewed !== undefined && viewed <= work.files && (
				<div className={cn(s.group, c.viewed)}>
					<div className={s.grow}>
						<Progress value={viewed} total={work.files} size="small" label="Viewed files" />
					</div>
					<small>
						{formatNumber(viewed)} / {formatNumber(work.files)} files viewed
					</small>
				</div>
			)}
			<div className={c.files} data-compact={register === "compact" || undefined}>
				<div className={c.tree}>
					<GitHubFiles files={tree} register={register} />
				</div>
				<div className={s.stack}>
					{diffs.map((diff, i) => (
						<GitHubDiff key={i} register={register} diff={diff} layout={layout} />
					))}
				</div>
			</div>
		</div>
	);
}
