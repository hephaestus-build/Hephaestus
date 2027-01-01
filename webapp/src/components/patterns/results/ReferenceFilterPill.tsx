import type { ReactNode } from "react";
import { RemovableToken } from "@/components/patterns/results/RemovableToken";

export type ReferenceFilterPillProps = {
	label: string;
	/** Noninteractive display of the label. Keep the text for search and accessible names. */
	content?: ReactNode;
	onClear: () => void;
} & ({ id: number; name?: string; value?: never } | { value: string; id?: never; name?: never });

/**
 * A filter that came with the address and names one thing, such as "Practice: Small pull requests", with a button that clears it.
 *
 * **Use it** above a list that a link opened for one practice, one person or one piece of work.
 * **Not for** a filter that the person chooses on the page: use `FacetMultiSelect` or `FilterToggle`. Not for a token that is not a filter: use `RemovableToken`.
 *
 * Without a name, it shows the ID as "#12". The button says which filter it clears.
 */
export function ReferenceFilterPill({
	label,
	content,
	id,
	name,
	value,
	onClear,
}: ReferenceFilterPillProps) {
	const shown = value ?? name ?? `#${id}`;
	return (
		<RemovableToken
			label={`${label}: ${shown}`}
			content={
				content == null ? undefined : (
					<>
						{label}: {content}
					</>
				)
			}
			removeLabel={`Clear ${label.toLowerCase()} filter (${shown})`}
			onRemove={onClear}
		/>
	);
}
