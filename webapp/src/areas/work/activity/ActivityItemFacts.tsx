import type { SourceActivity } from "@/api/types.gen";
import { MetaRow } from "@/components/patterns/content/MetaRow";
import { ItemReference } from "@/integrations/items/ItemReference";
import { refKey } from "@/integrations/items/ladder";
import { count } from "@/integrations/items/phrasing";
import { RefGroup } from "@/integrations/items/RefGroup";
import { WorkCheck } from "@/integrations/items/WorkCheck";
import { isAvailableReference } from "@/lib/item-reference";
import { hasActivityName } from "./timeline-events";

/** Facts about the item, separate from the events in the selected period. */
export function ActivityItemFacts({ item }: { item: SourceActivity }) {
	const { reference, author, replyCount, lastEditor, stickyCount, approvalCount, pipelineStatus } =
		item;
	if (!isAvailableReference(reference)) {
		return null;
	}
	const authorKey = hasActivityName(author) ? refKey(author) : undefined;
	const participants =
		item.participants?.filter(
			(person) => hasActivityName(person) && refKey(person) !== authorKey,
		) ?? [];
	const labels =
		item.labels?.flatMap(({ reference: label }) =>
			isAvailableReference(label) && hasActivityName(label) ? [label] : [],
		) ?? [];
	const repliesInTotals =
		item.omitted > 0 &&
		item.actions.some((action) => action.kind === "REPLIED" && action.count === replyCount);
	const captions = [
		replyCount !== undefined &&
			!repliesInTotals &&
			count(replyCount, { one: "reply", many: "replies" }),
		participants.length > 0 && (
			<span key="participants">
				With <RefGroup items={participants} level="named" limit={2} />
			</span>
		),
		hasActivityName(lastEditor) && (
			<span key="editor">
				Last edited by{" "}
				{refKey(lastEditor) === authorKey ? (
					"the author"
				) : (
					<ItemReference to={lastEditor} level="named" quiet />
				)}
			</span>
		),
		stickyCount !== undefined && count(stickyCount, { one: "sticky note", many: "sticky notes" }),
		approvalCount !== undefined && count(approvalCount, { one: "approval", many: "approvals" }),
		labels.length > 0 && (
			<span key="labels">
				<RefGroup items={labels} level="named" limit={2} />
			</span>
		),
	];
	if (!captions.some(Boolean) && pipelineStatus === undefined) {
		return null;
	}
	return (
		<span data-agent-hidden className="min-w-0 text-xs text-muted-foreground">
			<MetaRow
				captions={captions}
				badges={pipelineStatus && <WorkCheck work={{ reference, checks: pipelineStatus }} />}
			/>
		</span>
	);
}
