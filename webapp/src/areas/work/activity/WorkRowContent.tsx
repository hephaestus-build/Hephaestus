import type { ReactNode } from "react";
import { MetaRow } from "@/components/patterns/content/MetaRow";
import { InlineLink } from "@/components/ui/inline-link";
import { ItemDescription, ItemTitle } from "@/components/ui/item";
import type { ItemLinks } from "@/integrations/define-integration";
import { ItemReference, useRefScope } from "@/integrations/items/ItemReference";
import { describeRef, richDetails } from "@/integrations/items/ladder";
import { useWorkReference, type ReferencedWork } from "@/integrations/items/work-reference";
import { isAvailableReference, isVisibleReference } from "@/lib/item-reference";
import { capitalise, hasText } from "@/lib/text";

/** One reference with its source and the facts the reader can see in this list. */
export function WorkRowContent({
	work,
	itemId,
	itemLink,
	inPlace = false,
	captions,
}: Pick<ItemLinks, "itemLink"> & {
	work: ReferencedWork;
	itemId?: string | null;
	/** The enclosing group already names the source and place. */
	inPlace?: boolean;
	captions: readonly ReactNode[];
}) {
	const scope = useRefScope();
	const reference = useWorkReference(work);
	const author = work.author?.reference;
	const ref = isVisibleReference(reference) ? describeRef(reference, "named", scope) : undefined;
	const Mark = ref?.visual.mark;
	const id = isAvailableReference(reference) ? (itemId ?? reference.itemId) : undefined;
	return (
		<>
			<ItemTitle className="*:first:ps-5 *:first:-indent-5 @max-[12rem]/last-work:*:first:ps-0 @max-[12rem]/last-work:*:first:indent-0">
				{itemLink && hasText(id) ? (
					<InlineLink render={itemLink(id)}>
						<ItemReference to={reference} level="named" interactive={false} />
					</InlineLink>
				) : (
					<ItemReference itemId={itemId ?? undefined} to={reference} level="named" quiet />
				)}
			</ItemTitle>
			<ItemDescription className="ps-5 text-xs @max-[12rem]/last-work:ps-0">
				<MetaRow
					captions={[
						!inPlace && ref && hasText(ref.extra) && (
							<span key="source" className="inline-flex min-w-0 items-center gap-1">
								{Mark && (
									<Mark
										aria-hidden
										size={14}
										className="shrink-0 text-foreground @max-[9rem]/last-work:hidden forced-colors:hidden"
									/>
								)}
								<bdi>{ref.extra}</bdi>
							</span>
						),
						ref && (
							<span key="state" className="text-balance">
								{[
									capitalise(ref.to.noun.one),
									...richDetails(ref).flatMap(({ kind, text }) => (kind === "time" ? [] : [text])),
								].join("\u00A0·\u00A0")}
							</span>
						),
						isAvailableReference(reference) && isAvailableReference(author) && (
							<span key="author" className="inline-flex min-w-0 items-center gap-1">
								<span className="shrink-0">by</span>{" "}
								<ItemReference to={author} level="named" quiet />
							</span>
						),
						...captions,
					]}
				/>
			</ItemDescription>
		</>
	);
}
