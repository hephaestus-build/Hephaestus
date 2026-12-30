import { GitCommitIcon } from "@primer/octicons-react";
import { cn } from "cn";
import type { ReactElement } from "react";
import type { WorkFile } from "@/api/types.gen";
import type { Register } from "@/integrations/define-integration";
import { GitHubDiff, type GitHubDiffData } from "@/integrations/github/components/Diff";
import { Progress } from "@/integrations/github/components/Progress";
import { GitHubFiles, type GitHubFile } from "@/integrations/github/items/repository/Repository";
import type { LineNotes } from "@/integrations/items/scm-conversation";
import { formatNumber } from "@/lib/numbers";
import { capitalise } from "@/lib/text";
import { GitHubPullHeader, type GitHubPull } from "./Work";
import c from "@/integrations/github/foundations/Layouts.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

interface FilesProps {
	work: GitHubPull;
	earlierRevision?: string;
	tree: readonly GitHubFile[];
	diffs: readonly GitHubDiffData[];
	viewed?: number;
	layout?: "unified" | "split";
	register?: Register;
}
export function GitHubFilesChanged(
	props:
		| FilesProps
		| {
				files: readonly WorkFile[];
				notes?: LineNotes;
				fileLink?: (path: string) => ReactElement;
		  },
) {
	if ("files" in props) {
		return (
			<ul className={cn(s.base, s.stack, s.frame)}>
				{props.files.map(({ path, status, url, lines, partial, additions, deletions }) => (
					<li key={path}>
						<GitHubDiff
							fileLink={props.fileLink?.(path)}
							diff={{
								location: path,
								notes: props.notes,
								url,
								text: "",
								lines,
								linkSide: /^(?:deleted|removed)$/iu.test(status) ? "OLD" : "NEW",
								changes:
									additions != null && deletions != null ? { additions, deletions } : undefined,
							}}
							metadata={
								<>
									<span className={s.muted}>{capitalise(status.toLowerCase())}</span>
									{additions != null && deletions == null && (
										<b className={cn(s.ink, s.green)}>+{formatNumber(additions)}</b>
									)}
									{deletions != null && additions == null && (
										<b className={cn(s.ink, s.red)}>−{formatNumber(deletions)}</b>
									)}
								</>
							}
						/>
						{partial && <small className={s.muted}>Some lines are unavailable.</small>}
					</li>
				))}
			</ul>
		);
	}
	const {
		work,
		earlierRevision,
		tree,
		diffs,
		viewed,
		layout = "unified",
		register = "native",
	} = props;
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
