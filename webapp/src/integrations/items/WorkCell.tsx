import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { InlineLink } from "@/components/ui/inline-link";
import type { WorkColumn } from "@/integrations/define-integration";
import { workType } from "@/integrations/registry";
import { isAvailableReference } from "@/lib/item-reference";
import { firstNonBlank, hasText } from "@/lib/text";
import { useRefScope } from "./ItemReference";
import { describeRef } from "./ladder";
import type { WorkListItem } from "./work-list-item";
import { workPeople } from "./work-list-links";
import { WorkReference, type WorkRowProps } from "./WorkRow";

export function workColumns(tool: string, kind: string) {
	return workType(tool, kind)?.columns;
}

interface WorkCellProps extends Pick<
	WorkRowProps,
	"hidePlace" | "itemLink" | "placeLink" | "personLink"
> {
	column: WorkColumn;
	item: WorkListItem;
}

/** One field in a list filtered to one tool and kind. The title keeps the tool’s own number and state. */
export function WorkCell({ column, item, ...links }: WorkCellProps) {
	const { reference } = item;
	const scope = useRefScope();
	const active = isAvailableReference(reference) && describeRef(reference, "placed", scope).active;
	if (!active) {
		return column.key === "title" ? <WorkReference item={item} {...links} /> : null;
	}
	return column.render({
		item,
		time: (value) => <RelativeTime value={value} />,
		people: (role) => {
			const people = workPeople(item, role, links.personLink);
			return people.length === 0 ? null : (
				<span className="flex flex-wrap gap-x-2 wrap-anywhere">{people}</span>
			);
		},
		title: () => {
			const { place } = reference;
			const name =
				links.hidePlace !== true && isAvailableReference(place)
					? firstNonBlank(place.path, place.nativeLabel, place.title)
					: undefined;
			return (
				<div className="grid min-w-0 justify-items-start gap-1">
					<WorkReference item={item} {...links} />
					{name !== undefined && (
						<InlineLink
							size="xs"
							tone="muted"
							render={hasText(item.place) ? links.placeLink?.(item.place) : undefined}
						>
							<bdi className="wrap-anywhere">{name}</bdi>
						</InlineLink>
					)}
				</div>
			);
		},
	});
}
