import type { ReactNode } from "react";
import type { UserInfo, WorkItem } from "@/api/types.gen";
import { MetaRow } from "@/components/patterns/content/MetaRow";
import { ItemDescription, ItemTitle } from "@/components/ui/item";
import { ItemReference, useRefScope } from "@/integrations/items/ItemReference";
import { describeRef, richDetails } from "@/integrations/items/ladder";
import { isVisibleReference } from "@/lib/item-reference";
import { capitalise, hasText } from "@/lib/text";

/** One reference with its source and the facts the reader can see in this list. */
export function WorkRowContent({
	reference,
	author,
	inPlace = false,
	latestEvent,
	captions,
}: {
	reference: WorkItem["reference"];
	author?: UserInfo;
	/** The enclosing group already names the source and place. */
	inPlace?: boolean;
	latestEvent?: string;
	captions: readonly ReactNode[];
}) {
	const scope = useRefScope();
	const ref = isVisibleReference(reference) ? describeRef(reference, "named", scope) : undefined;
	const Mark = ref?.visual.mark;
	return (
		<>
			<ItemTitle>
				<ItemReference to={reference} level="named" quiet />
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
									...richDetails(ref).flatMap(({ kind, text }) =>
										kind === "state" && text === latestEvent ? [] : [text],
									),
								].join("\u00A0·\u00A0")}
							</span>
						),
						author && ref && (
							<span key="author" className="inline-flex min-w-0 items-center gap-1">
								<span className="shrink-0">by</span>{" "}
								<ItemReference to={author.reference} level="named" quiet />
							</span>
						),
						...captions,
					]}
				/>
			</ItemDescription>
		</>
	);
}
