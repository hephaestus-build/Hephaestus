import { Fragment, type ReactElement, type ReactNode } from "react";
import type { LabelInfo, UserInfo, VisibleReference, WorkItem } from "@/api/types.gen";
import {
	UNTRUSTED_MARKDOWN_PROSE,
	UntrustedMarkdown,
} from "@/components/patterns/content/UntrustedMarkdown";
import { Section } from "@/components/patterns/page/Section";
import { useNow } from "@/hooks/use-now";
import { asDate, formatDayTime, formatDateTime } from "@/lib/dates";
import { isAvailableReference } from "@/lib/item-reference";
import { firstNonBlank, hasText } from "@/lib/text";

export interface ScmDetail {
	work: WorkItem;
	body?: string;
	labels: LabelInfo[];
	sourceBranch?: string;
	targetBranch?: string;
}

interface ScmContentProps {
	detail: ScmDetail;
	level: 2 | 3;
	renderAuthor: (
		author: Pick<UserInfo, "id" | "login"> & Pick<VisibleReference, "title" | "avatarUrl" | "url">,
	) => ReactElement;
	renderBranch: (name: string) => ReactElement;
	renderLabel: (label: { name: string; color: string }) => ReactElement;
	checks?: ReactElement;
	review?: ReactElement;
	children?: ReactNode;
}

export function ScmContent({
	detail,
	level,
	renderAuthor,
	renderBranch,
	renderLabel,
	checks,
	review,
	children,
}: ScmContentProps) {
	const today = new Date(useNow());
	const { work, body, labels, sourceBranch, targetBranch } = detail;
	if (!isAvailableReference(work.reference)) {
		return null;
	}
	const { author } = work;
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
	const tags = labels.flatMap(({ id, reference, color }) => {
		const name = isAvailableReference(reference)
			? firstNonBlank(reference.title, reference.nativeLabel)
			: undefined;
		return hasText(name) ? <Fragment key={id}>{renderLabel({ name, color })}</Fragment> : [];
	});
	const created = asDate(work.createdAt);
	const updated = asDate(work.updatedAt);
	const source =
		work.type === "PULL_REQUEST" && hasText(sourceBranch) ? renderBranch(sourceBranch) : undefined;
	const target =
		work.type === "PULL_REQUEST" && hasText(targetBranch) ? renderBranch(targetBranch) : undefined;
	const hasBody = hasText(body) && body.trim() !== "";
	const hasAuthorOrDates = byline !== undefined || created !== undefined || updated !== undefined;
	const hasBranchesOrLabels = source !== undefined || target !== undefined || tags.length > 0;
	if (
		!hasAuthorOrDates &&
		!hasBranchesOrLabels &&
		!checks &&
		!review &&
		children == null &&
		!hasBody
	) {
		return null;
	}
	return (
		<div data-agent-hidden className="grid min-w-0 gap-3 text-sm wrap-anywhere">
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
			{hasBody && (
				<Section title="Description" level={level} className="max-w-3xl">
					<div className={UNTRUSTED_MARKDOWN_PROSE}>
						<UntrustedMarkdown headingLevel={level === 2 ? 3 : 4}>{body}</UntrustedMarkdown>
					</div>
				</Section>
			)}
		</div>
	);
}
