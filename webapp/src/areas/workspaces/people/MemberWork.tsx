import { Link } from "@tanstack/react-router";
import { MetaRow } from "@/components/patterns/content/MetaRow";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import {
	Item,
	ItemGroup,
	ItemTitle,
	ItemActions,
	ItemMedia,
	ItemContent,
	ItemDescription,
} from "@/components/ui/item";
import { itemKindIcon, ITEM_KIND } from "@/lib/item-kinds";
import { awaitingReview, teamWaits } from "@/lib/team-work";

import type { DirectoryWork, MemberWork as MemberWorkRecord, UserInfo } from "@/api/types.gen";

import { Section } from "@/components/patterns/page/Section";

import { InlineLink } from "@/components/ui/inline-link";
import { useNow } from "@/hooks/use-now";
import { formatDateTime, timeAgo } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import { andList } from "@/lib/text";

type OpenItem = DirectoryWork["open"][number];

function decision(item: OpenItem) {
	if (item.type === "ISSUE") {
		return "Assigned issue";
	}
	if (item.draft) {
		return "Draft";
	}
	if (item.reviewDecision === "APPROVED") {
		return "Approved";
	}
	const names = (verdict: "CHANGES_REQUESTED" | "REQUESTED") =>
		andList.format(
			item.reviewers.filter(({ state }) => state === verdict).map(({ user }) => user.name),
		);
	if (
		item.reviewDecision === "CHANGES_REQUESTED" ||
		item.reviewers.some((reviewer) => reviewer.state === "CHANGES_REQUESTED")
	) {
		const who = names("CHANGES_REQUESTED");
		return who.length > 0 ? `${who} requested changes` : "Changes requested";
	}
	const asked = names("REQUESTED");
	if (asked.length > 0) {
		return `Waiting for ${asked} to review`;
	}
	return awaitingReview(item) ? "Awaiting review" : "Open";
}

function WorkTitle({ title, htmlUrl }: { title: string; htmlUrl?: string | null }) {
	return htmlUrl == null ? (
		<span className="font-medium">{title}</span>
	) : (
		<InlineLink href={htmlUrl} external>
			{title}
		</InlineLink>
	);
}

export function MemberWork({
	work,
	item: requestedItem,
}: {
	work?: DirectoryWork | null;
	item?: OpenItem;
}) {
	const now = useNow();
	const item = requestedItem ?? work?.open[0];
	const latest = work?.lastActivity;
	if (!item && !latest) {
		return work ? <span className="text-sm text-muted-foreground">No open work</span> : null;
	}
	const shown = item ?? latest?.work;
	const at = item ? item.openedAt : latest?.occurredAt;
	return (
		<div className="min-w-0 space-y-1 text-sm wrap-anywhere whitespace-normal">
			{shown ? <WorkTitle {...shown} /> : <span>Last activity</span>}
			<div className="flex flex-wrap gap-x-4 gap-y-1 text-xs text-muted-foreground">
				{item ? (
					<>
						<span>
							{item.repository} #{item.number}
						</span>
						<span className="text-foreground">{decision(item)}</span>
					</>
				) : (
					<span>No open work</span>
				)}
				{at && (
					<time title={formatDateTime(at)} dateTime={at.toISOString()}>
						{item ? "Opened " : "Last active "}
						{timeAgo(at, now)}
					</time>
				)}
			</div>
		</div>
	);
}

export function AwaitingReview({
	workspaceSlug,
	members,
	work,
	repositories,
}: {
	workspaceSlug: string;
	members?: readonly UserInfo[];
	repositories?: readonly string[];
	work: readonly MemberWorkRecord[];
}) {
	const waiting = teamWaits(members, work, repositories);
	const limit = 5;
	const now = useNow();
	if (waiting.length === 0) {
		return null;
	}
	const Icon = itemKindIcon(ITEM_KIND.pullRequest);
	function rows(entries: typeof waiting) {
		return (
			<ItemGroup variant="outline" render={<ul />}>
				{entries.map(({ person, item }) => (
					<Item
						key={`${item.repository}-${item.number}`}
						render={<li />}
						variant="row"
						size="sm"
						className="items-start"
					>
						<ItemMedia className="mt-0.5 text-muted-foreground">
							<Icon size={16} aria-hidden />
						</ItemMedia>
						<ItemContent className="min-w-0 basis-56 gap-1">
							<ItemTitle>
								<WorkTitle {...item} />
							</ItemTitle>
							<ItemDescription className="text-xs">
								<MetaRow
									captions={[
										`${item.repository} #${item.number}`,
										<InlineLink
											key="person"
											render={
												<Link
													to="/w/$workspaceSlug/people/$personId"
													params={{ workspaceSlug, personId: `scm-${person.id}` }}
												/>
											}
										>
											{person.name}
										</InlineLink>,
										item.openedAt && (
											<time
												key="time"
												title={formatDateTime(item.openedAt)}
												dateTime={item.openedAt.toISOString()}
											>
												Opened {timeAgo(item.openedAt, now)}
											</time>
										),
									]}
								/>
							</ItemDescription>
						</ItemContent>
						<ItemActions>
							<span className="text-sm">{decision(item)}</span>
						</ItemActions>
					</Item>
				))}
			</ItemGroup>
		);
	}
	return (
		<Section id="waiting" title="Awaiting review">
			{rows(waiting.slice(0, limit))}
			{waiting.length > limit && (
				<Collapsible>
					<CollapsibleSummary>{formatNumber(waiting.length - limit)} more</CollapsibleSummary>
					<CollapsibleContent>{rows(waiting.slice(limit))}</CollapsibleContent>
				</Collapsible>
			)}
		</Section>
	);
}
