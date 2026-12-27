import { ArrowDownWideNarrowIcon } from "lucide-react";
import { useId } from "react";

import { Field, FieldLabel } from "@/components/ui/field";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";

/**
 * One of an endpoint's orderings in the operator's words. The label says what arrives at the *top*,
 * because that is the only part of an ordering a reader of the first screenful can check.
 */
export interface ReviewSortItem<T extends string> {
	value: T;
	label: string;
}

export interface ReviewSortSelectProps<T extends string> {
	/** The orderings the list offers, the server's default first. */
	items: readonly [ReviewSortItem<T>, ...ReviewSortItem<T>[]];
	value: T | undefined;
	onChange: (sort: T | undefined) => void;
}

/**
 * A list has no sortable column headers, so the ordering has to be offered explicitly.
 *
 * The first item is reported as `undefined` rather than as its value: it is the server's default,
 * so writing it into the URL would put a parameter in every link that changes nothing.
 */
export function ReviewSortSelect<T extends string>({
	items,
	value,
	onChange,
}: ReviewSortSelectProps<T>) {
	const sortLabelId = useId();
	const [byDefault] = items;
	return (
		<Field orientation="horizontal" className="w-auto max-w-full flex-wrap text-sm">
			<FieldLabel id={sortLabelId} className="text-muted-foreground">
				Sort
			</FieldLabel>
			<Select
				items={items}
				value={value ?? byDefault.value}
				onValueChange={requireSelection((next) =>
					onChange(next === byDefault.value ? undefined : next),
				)}
			>
				<SelectTrigger className="w-52 max-w-full sm:w-56">
					<ArrowDownWideNarrowIcon aria-hidden className="text-muted-foreground" />
					<SelectValue />
				</SelectTrigger>
				{/* Below the trigger and aligned to its end: drawn over it, the list was pushed sideways by
				    the trigger's icon and ran past the page's edge where the select ends a toolbar. */}
				<SelectContent aria-labelledby={sortLabelId} alignItemWithTrigger={false} align="end" />
			</Select>
		</Field>
	);
}
