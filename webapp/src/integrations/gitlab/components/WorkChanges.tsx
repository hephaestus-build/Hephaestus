import { cn } from "cn";
import type { MouseEvent } from "react";
import type { EvidenceLine, GitLabDetail, WorkChanges, WorkFile } from "@/api/types.gen";
import { GitLabDiffStat } from "@/integrations/gitlab/items/pull-request/DiffStat";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import type { LineNotes } from "@/integrations/items/scm-conversation";
import { focusOnArrival } from "@/lib/focus-on-arrival";
import { formatNumber } from "@/lib/numbers";
import { capitalise } from "@/lib/text";
import { GitLabAlert } from "./Alert";
import { GitLabDiff } from "./Diff";
import type { Selection } from "./LineRange";
import page from "./WorkPage.module.css";
import css from "@/integrations/gitlab/foundations/Colors.module.css";
import parts from "@/integrations/gitlab/foundations/SpacingAndShape.module.css";

/** Go to a part of this page without a new address. A modified press keeps the browser's own action. */
export function jumpTo(event: MouseEvent<HTMLAnchorElement>, id: string, before?: () => void) {
	if (event.metaKey || event.ctrlKey || event.altKey || event.shiftKey) {
		return;
	}
	event.preventDefault();
	const root = event.currentTarget.ownerDocument;
	before?.();
	requestAnimationFrame(() => {
		const target = root.getElementById(id);
		target?.scrollIntoView({ block: "start" });
		focusOnArrival(target);
	});
}

/** One file of the diff. `lines` narrows it to an excerpt of the same file. */
export function ChangedFile({
	file,
	notes,
	lines: excerpt,
	selection,
}: {
	file: WorkFile;
	notes?: LineNotes;
	lines?: readonly EvidenceLine[];
	selection?: Selection;
}) {
	const lines = excerpt ?? file.lines;
	const status = file.status.toLowerCase();
	const meta = (
		<span className={cn(css.row, page.end)}>
			{status !== "modified" && <span className={css.tag}>{capitalise(status)}</span>}
			<GitLabDiffStat additions={file.additions} deletions={file.deletions} />
		</span>
	);
	return (
		<div className={css.stack}>
			{lines.length > 0 ? (
				<GitLabDiff
					register="native"
					diff={{
						text: "",
						lines,
						notes,
						location: file.path,
						url: file.url,
						linkSide: /^(?:deleted|removed)$/u.test(status) ? "OLD" : "NEW",
						selection,
						meta,
					}}
				/>
			) : (
				<div className={css.panel}>
					<div dir="ltr" className={cn(css.bar, page.lone)}>
						<bdi className={cn(css.strong, css.code)}>
							<ProviderLink href={file.url}>{file.path}</ProviderLink>
						</bdi>
						{meta}
					</div>
				</div>
			)}
			{file.partial && <p className={css.subtle}>Some lines are unavailable.</p>}
		</div>
	);
}

/** Every changed file that the tool sent, with the threads and the findings under their lines. */
export function ChangesPanel({
	detail,
	changes,
	notes,
	level,
	uid,
}: {
	detail: GitLabDetail;
	changes: WorkChanges;
	notes: LineNotes;
	level: 2 | 3;
	uid: string;
}) {
	const { changedFiles, additions, deletions, headSha, commitUrl } = detail;
	const total = changedFiles ?? (changes.partial ? undefined : changes.files.length);
	const fileId = (index: number) => `${uid}-file-${index}`;
	const Title = `h${level}` as const;
	return (
		<div className={page.blocks}>
			<Title className="sr-only">Changes</Title>
			<div className={cn(css.row, page.compare)}>
				{total !== undefined && (
					<b>
						{formatNumber(total)} {total === 1 ? "file" : "files"}
					</b>
				)}
				<GitLabDiffStat additions={additions} deletions={deletions} />
				<span className={cn(css.pair, css.subtle)}>
					Compare
					<code className={css.code} title={changes.baseSha}>
						{changes.baseSha.slice(0, 8)}
					</code>
					and
					<ProviderLink href={changes.headSha === headSha ? commitUrl : undefined}>
						<code className={css.code} title={changes.headSha}>
							{changes.headSha.slice(0, 8)}
						</code>
					</ProviderLink>
				</span>
			</div>
			{changes.partial && <GitLabAlert variant="info" text="Only some changes are available." />}
			{changes.files.length > 1 && (
				<nav aria-label="Changed files" className={css.panel}>
					<ul className={page.fileIndex}>
						{changes.files.map((file, index) => (
							<li key={file.path}>
								<a
									href={`#${fileId(index)}`}
									className={cn(parts.link, css.code)}
									dir="ltr"
									onClick={(event) => jumpTo(event, fileId(index))}
								>
									{file.path}
								</a>
								<GitLabDiffStat additions={file.additions} deletions={file.deletions} />
							</li>
						))}
					</ul>
				</nav>
			)}
			{changes.files.length > 0 && (
				<ul className={page.blocks} aria-label="File changes">
					{changes.files.map((file, index) => (
						<li key={file.path} id={fileId(index)} tabIndex={-1} className={page.target}>
							<ChangedFile file={file} notes={notes} />
						</li>
					))}
				</ul>
			)}
		</div>
	);
}
