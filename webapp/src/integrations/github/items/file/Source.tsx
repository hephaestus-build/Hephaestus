import { FileCodeIcon, GitCommitIcon } from "@primer/octicons-react";
import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { GitHubBreadcrumbs, type GitHubPath } from "@/integrations/github/components/Breadcrumbs";
import { GitHubIdentity, type GitHubActor } from "@/integrations/github/components/Identity";
import c from "@/integrations/github/foundations/Pieces.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

export interface GitHubSourceBlock {
	start: number;
	lines: readonly string[];
	origin?: { sha: string; author: GitHubActor; subject: string; when: string };
}
export function GitHubSource({
	place,
	blocks,
	selection,
	register = "native",
}: {
	place: GitHubPath;
	blocks: readonly GitHubSourceBlock[];
	selection?: { start: number; end: number };
	register?: Register;
}) {
	return (
		<div className={cn(s.base, s.stack, s.frame, register === "compact" && s.compact)}>
			<GitHubBreadcrumbs place={place} register={register} />
			<div className={s.box}>
				{blocks.map(({ start, lines, origin }) => (
					<div key={start} className={c.block} data-blame={origin !== undefined || undefined}>
						{origin && (
							<div className={cn(s.stack, c.blame)}>
								<div className={s.line}>
									<GitCommitIcon />
									<code>{origin.sha}</code>
									<small className={s.muted}>{origin.when}</small>
								</div>
								<bdi>{origin.subject}</bdi>
								<GitHubIdentity actor={origin.author} register="compact" />
							</div>
						)}
						<div className={c.lines} dir="ltr">
							{lines.map((text, i) => {
								const n = start + i;
								const chosen =
									selection !== undefined && n >= selection.start && n <= selection.end;
								return (
									<div key={n} data-chosen={chosen || undefined}>
										<span className={s.muted}>
											{chosen && <span className="sr-only">Selected line </span>}
											{n}
										</span>
										<code>{text}</code>
									</div>
								);
							})}
						</div>
					</div>
				))}
			</div>
		</div>
	);
}
export function GitHubBinaryFile({
	path,
	kind,
	register = "native",
}: {
	path: string;
	kind: "Binary file not shown" | "File renamed without changes" | "File deleted";
	register?: Register;
}) {
	return (
		<div className={cn(s.base, s.box, register === "compact" && s.compact)}>
			<div className={cn(s.head, s.group)}>
				<FileCodeIcon />
				<code dir="ltr">{path}</code>
			</div>
			<div className={cn(s.pad, s.muted)}>{kind}</div>
		</div>
	);
}
