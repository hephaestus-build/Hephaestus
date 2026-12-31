import { Suspense, use, type ReactElement, type ReactNode } from "react";
import type {
	ProviderReference,
	SourceActivity,
	VisibleReference,
	WorkItem,
} from "@/api/types.gen";
import { MetaRow } from "@/components/patterns/content/MetaRow";
import { WorkLink, WorkWorkspace } from "@/components/patterns/details/WorkLink";
import { InlineLink } from "@/components/ui/inline-link";
import type { ItemLinks, NativeWorkProps, WorkReason } from "@/integrations/define-integration";
import { ItemReference, useRefScope } from "@/integrations/items/ItemReference";
import { describeRef, richDetails } from "@/integrations/items/ladder";
import { type ReferencedWork, useWorkReference } from "@/integrations/items/work-reference";
import { typeOfReference, useArtwork } from "@/integrations/registry";
import { isAvailableReference } from "@/lib/item-reference";
import { capitalise, hasText } from "@/lib/text";

import type { WorkListItem } from "./work-list-item";

export interface WorkRowProps extends Pick<ItemLinks, "itemLink" | "personLink" | "placeLink"> {
	/** The work with as much as the read gives: a listed item, the item, an activity on it, or only its reference. */
	item: WorkListItem | WorkItem | SourceActivity | ReferencedWork | VisibleReference;
	/** The item's address, where the read gives one that the reference does not carry. */
	itemId?: string | null;
	/** The list or the group around the row already names the place. */
	hidePlace?: boolean;
	/** The list has a separate time column. */
	hideTime?: boolean;
	/** Why the work waits for the reader. Its tool says it as a state, beside the number. */
	reason?: WorkReason;
	/** What this list adds to the row: an event, an action. */
	aside?: ReactNode;
}

function isWorkItem(item: WorkRowProps["item"]): item is WorkItem {
	return "type" in item && "isDraft" in item && "id" in item;
}

function authorOf(item: WorkRowProps["item"]): ProviderReference | undefined {
	if ("tool" in item) {
		return item.people.find(({ role }) => role === "author")?.person.account;
	}
	if ("occurrences" in item) {
		return item.author;
	}
	return "reference" in item ? item.author?.reference : undefined;
}

function Summary({
	item,
	itemId,
	itemLink,
	size,
	...props
}: WorkRowProps & Pick<NativeWorkProps, "size">) {
	const listed = "tool" in item ? item : undefined;
	const activity = "occurrences" in item ? item : undefined;
	const work = isWorkItem(item) ? item : activity?.scm?.work;
	const stated =
		"reference" in item && !("occurrences" in item) && !("tool" in item) ? item : undefined;
	const original = "reference" in item ? item.reference : item;
	const reference = useWorkReference(
		work ? { ...work, reference: original } : (stated ?? { reference: original }),
	);
	const artwork = useArtwork(
		isAvailableReference(reference) ? reference.origin.provider : undefined,
	);
	const workspace = use(WorkWorkspace);
	const scope = useRefScope();
	const View = artwork?.workSummary;
	const Source = artwork?.sourceSummary;
	if (!isAvailableReference(reference)) {
		return <ItemReference to={reference} interactive={false} />;
	}
	// Removed or disconnected work, and a name that two items in view share, do not open.
	const { active, href } = describeRef(reference, "placed", scope);
	const id = active ? (itemId ?? listed?.id ?? activity?.itemId ?? reference.itemId) : undefined;
	const type = typeOfReference(reference);
	const given = hasText(id) ? itemLink?.(id, type) : undefined;
	let link = given;
	if (!link && hasText(id) && workspace !== undefined) {
		link = <WorkLink itemId={id} itemType={type} />;
	} else if (!link && hasText(href)) {
		// Outside a workspace there is no page for the work here, so the row opens it in its tool.
		link = <InlineLink href={href} external revealArrowOnIntent tone="inherit" />;
	}
	const named = (
		<InlineLink render={link} tone="inherit">
			<ItemReference to={reference} level="named" interactive={false} />
		</InlineLink>
	);
	const shared = { ...props, reference, link, size };
	// What the row can draw without its tool's view. It also stays there while that view loads.
	const plain =
		size === "reference" ? (
			named
		) : (
			<Plain
				reference={reference}
				author={authorOf(item)}
				title={
					given ? (
						<InlineLink render={given}>
							<ItemReference to={reference} level="named" interactive={false} />
						</InlineLink>
					) : (
						// Without a link from the list, the reference opens the item and previews it itself.
						<ItemReference itemId={id ?? undefined} to={reference} level="named" quiet />
					)
				}
				hidePlace={props.hidePlace}
				aside={props.aside}
			/>
		);
	// The tool draws work that is there. The reference says in its own words what is not.
	let summary = plain;
	const code = listed ?? work;
	if (active && code && View) {
		summary = <View {...shared} item={code} />;
	} else if (active && Source) {
		summary = <Source {...shared} activity={activity} listed={listed} />;
	}
	return <Suspense fallback={plain}>{summary}</Suspense>;
}

/**
 * The row of work that brings no summary of its own: a tool without one, or a read that gives only
 * the reference. It shows what the reference says and nothing more.
 */
function Plain({
	reference,
	author,
	title,
	hidePlace = false,
	aside,
}: {
	reference: VisibleReference;
	author: ProviderReference | undefined;
	title: ReactElement;
	hidePlace?: boolean;
	aside?: ReactNode;
}) {
	const ref = describeRef(reference, "named", useRefScope());
	const Mark = ref.visual.mark;
	return (
		<div className="@container/work-row grid min-w-0 gap-1 text-sm">
			<div className="min-w-0 font-medium wrap-anywhere *:first:ps-5 *:first:-indent-5 @max-[12rem]/work-row:*:first:ps-0 @max-[12rem]/work-row:*:first:indent-0">
				{title}
			</div>
			<div className="min-w-0 ps-5 text-xs text-muted-foreground @max-[12rem]/work-row:ps-0">
				<MetaRow
					captions={[
						!hidePlace && hasText(ref.extra) && (
							<span key="source" className="inline-flex min-w-0 items-center gap-1">
								{Mark && (
									<Mark
										aria-hidden
										size={14}
										className="shrink-0 text-foreground @max-[9rem]/work-row:hidden forced-colors:hidden"
									/>
								)}
								<bdi>{ref.extra}</bdi>
							</span>
						),
						<span key="state" className="text-balance">
							{[
								capitalise(ref.to.noun.one),
								...richDetails(ref).flatMap(({ kind, text }) => (kind === "time" ? [] : [text])),
							].join("\u00A0·\u00A0")}
						</span>,
						isAvailableReference(author) && (
							<span key="author" className="inline-flex min-w-0 items-center gap-1">
								<span className="shrink-0">by</span>{" "}
								<ItemReference to={author} level="named" quiet />
							</span>
						),
						aside != null && aside !== false && <span key="aside">{aside}</span>,
					]}
				/>
			</div>
		</div>
	);
}

/** One piece of work in a list, in its tool's own shape. */
export function WorkRow(props: WorkRowProps) {
	return <Summary {...props} size="row" />;
}

/** One piece of work in a line of text or a narrow cell. */
export function WorkReference(props: Omit<WorkRowProps, "aside">) {
	return <Summary {...props} size="reference" />;
}
