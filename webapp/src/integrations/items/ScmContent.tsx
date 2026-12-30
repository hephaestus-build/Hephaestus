import { Fragment, type ReactElement, type ReactNode } from "react";
import type {
	LabelInfo,
	UserInfo,
	VisibleReference,
	WorkChanges,
	WorkFile,
	WorkItem,
} from "@/api/types.gen";
import {
	UNTRUSTED_MARKDOWN_PROSE,
	UntrustedMarkdown,
} from "@/components/patterns/content/UntrustedMarkdown";
import { Section } from "@/components/patterns/page/Section";
import { useNow } from "@/hooks/use-now";
import { asDate, formatDayTime, formatDateTime } from "@/lib/dates";
import { isAvailableReference } from "@/lib/item-reference";
import { capitalise, firstNonBlank, hasText } from "@/lib/text";
import { ProviderLink } from "./ProviderLink";

export interface ScmDetail {
	work: WorkItem;
	body?: string;
	labels: LabelInfo[];
	sourceBranch?: string;
	targetBranch?: string;
	changes?: WorkChanges;
	headSha?: string;
	commitUrl?: string;
}

interface ScmContentProps {
	detail: ScmDetail;
	level: 2 | 3;
	renderAuthor: (
		author: Pick<UserInfo, "id" | "login"> & Pick<VisibleReference, "title" | "avatarUrl" | "url">,
	) => ReactElement;
	renderBranch: (name: string) => ReactElement;
	renderLabel: (label: { name: string; color: string }) => ReactElement;
	renderDescription?: (body: ReactElement) => ReactElement;
	renderFiles?: (files: WorkChanges["files"]) => ReactNode;
	renderDiff?: (diff: {
		text: string;
		lines: WorkFile["lines"];
		linkSide: "OLD" | "NEW";
	}) => ReactNode;
	renderDiffStat?: (file: WorkFile) => ReactNode;
	checks?: ReactElement;
	review?: ReactElement;
	children?: ReactNode;
	afterSummary?: ReactNode;
}

export function ScmContent({
	detail,
	level,
	renderAuthor,
	renderBranch,
	renderLabel,
	renderDescription,
	renderFiles,
	renderDiff,
	renderDiffStat,
	checks,
	review,
	children,
	afterSummary,
}: ScmContentProps) {
	const today = new Date(useNow());
	const { work, body } = detail;
	if (!isAvailableReference(work.reference)) {
		return null;
	}
	const { byline, tags } = workMetadata(detail, renderAuthor, renderLabel);
	const created = asDate(work.createdAt);
	const updated = asDate(work.updatedAt);
	const { source, target } = branches(detail, renderBranch);
	const changes = work.type === "PULL_REQUEST" ? detail.changes : undefined;
	const hasBody = hasText(body) && body.trim() !== "";
	const hasAuthorOrDates = byline !== undefined || created !== undefined || updated !== undefined;
	const hasBranchesOrLabels = source !== undefined || target !== undefined || tags.length > 0;
	const hasSummary =
		hasAuthorOrDates || hasBranchesOrLabels || checks != null || review != null || children != null;
	if (!hasSummary && afterSummary == null && !changes && !hasBody) {
		return null;
	}
	const description = hasBody ? (
		<div className={UNTRUSTED_MARKDOWN_PROSE}>
			<UntrustedMarkdown headingLevel={level === 2 ? 3 : 4}>{body}</UntrustedMarkdown>
		</div>
	) : undefined;
	return (
		<div data-agent-hidden className="grid min-w-0 gap-6 text-sm wrap-anywhere">
			{hasSummary && (
				<div className="grid min-w-0 gap-3">
					{hasAuthorOrDates && (
						<div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-muted-foreground">
							{byline && (
								<span className="inline-flex min-w-0 items-center gap-1">
									<span className="sr-only">Author</span>
									{byline}
								</span>
							)}
							{created && (
								<span>
									Opened{" "}
									<time title={formatDateTime(created)} dateTime={created.toISOString()}>
										{formatDayTime(created, today)}
									</time>
								</span>
							)}
							{updated && updated.getTime() !== created?.getTime() && (
								<span>
									Updated{" "}
									<time title={formatDateTime(updated)} dateTime={updated.toISOString()}>
										{formatDayTime(updated, today)}
									</time>
								</span>
							)}
						</div>
					)}
					{hasBranchesOrLabels && (
						<div className="flex flex-wrap items-center gap-x-4 gap-y-2">
							{(source ?? target) && (
								<div className="flex min-w-0 flex-wrap items-center gap-1.5 text-xs text-muted-foreground">
									{source && (
										<>
											<span className={target ? "sr-only" : undefined}>Source branch</span>
											{source}
										</>
									)}
									{source && target && <span aria-hidden>→</span>}
									{target && (
										<>
											<span className={source ? "sr-only" : undefined}>Target branch</span>
											{target}
										</>
									)}
								</div>
							)}
							{tags.length > 0 && <div className="flex min-w-0 flex-wrap gap-1">{tags}</div>}
						</div>
					)}
					{(checks ?? review) && (
						<div className="flex flex-wrap items-center gap-x-4 gap-y-2">
							{checks}
							{review}
						</div>
					)}
					{children}
				</div>
			)}
			{afterSummary}
			{description && (
				<Section title="Description" level={level} className="max-w-3xl">
					{renderDescription ? renderDescription(description) : description}
				</Section>
			)}
			{changes && (
				<FilesChanged
					changes={changes}
					level={level}
					detail={detail}
					renderFiles={renderFiles}
					renderDiff={renderDiff}
					renderDiffStat={renderDiffStat}
				/>
			)}
		</div>
	);
}

function FilesChanged({
	changes,
	level,
	detail,
	renderFiles,
	renderDiff,
	renderDiffStat,
}: Pick<ScmContentProps, "level" | "detail" | "renderFiles" | "renderDiff" | "renderDiffStat"> & {
	changes: WorkChanges;
}) {
	return (
		<Section level={level} title="Files changed" className="min-w-0">
			<div className="flex flex-wrap items-center gap-x-1.5 text-xs text-muted-foreground">
				<code title={changes.baseSha}>{changes.baseSha.slice(0, 8)}</code> to
				<ProviderLink href={changes.headSha === detail.headSha ? detail.commitUrl : undefined}>
					<code title={changes.headSha}>{changes.headSha.slice(0, 8)}</code>
				</ProviderLink>
			</div>
			{changes.partial && (
				<p className="text-sm text-muted-foreground">Only some changes are available.</p>
			)}
			{changes.files.length > 0 &&
				(renderFiles ? (
					renderFiles(changes.files)
				) : (
					<ul className="grid min-w-0 gap-4">
						{changes.files.map((file) => (
							<li className="grid min-w-0 gap-1.5" key={file.path}>
								<div className="flex flex-wrap items-center gap-x-2 gap-y-1">
									<ProviderLink href={file.url}>
										<code dir="ltr" className="text-xs wrap-anywhere">
											{file.path}
										</code>
									</ProviderLink>
									<span className="text-xs text-muted-foreground">
										{capitalise(file.status.toLowerCase())}
									</span>
									{renderDiffStat?.(file)}
								</div>
								{file.partial && (
									<p className="text-xs text-muted-foreground">Some lines are unavailable.</p>
								)}
								{file.lines.length > 0 &&
									renderDiff?.({
										text: "",
										lines: file.lines,
										linkSide: /^(?:deleted|removed)$/iu.test(file.status) ? "OLD" : "NEW",
									})}
							</li>
						))}
					</ul>
				))}
		</Section>
	);
}

function workMetadata(
	detail: ScmDetail,
	renderAuthor: ScmContentProps["renderAuthor"],
	renderLabel: ScmContentProps["renderLabel"],
) {
	const { author } = detail.work;
	const byline =
		author && isAvailableReference(author.reference)
			? renderAuthor({
					id: author.id,
					login: author.login,
					title: author.reference.title,
					avatarUrl: author.reference.avatarUrl,
					url: author.reference.url,
				})
			: undefined;
	const tags = detail.labels.flatMap(({ id, reference, color }) => {
		const name = isAvailableReference(reference)
			? firstNonBlank(reference.title, reference.nativeLabel)
			: undefined;
		return hasText(name) ? <Fragment key={id}>{renderLabel({ name, color })}</Fragment> : [];
	});
	return { byline, tags };
}
function branches(
	{ work, sourceBranch, targetBranch }: ScmDetail,
	renderBranch: ScmContentProps["renderBranch"],
) {
	if (work.type !== "PULL_REQUEST") {
		return {};
	}
	return {
		source: hasText(sourceBranch) ? renderBranch(sourceBranch) : undefined,
		target: hasText(targetBranch) ? renderBranch(targetBranch) : undefined,
	};
}
