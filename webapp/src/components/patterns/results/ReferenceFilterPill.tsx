import type { ReactNode } from "react";
import { RemovableToken } from "@/components/patterns/results/RemovableToken";

export type ReferenceFilterPillProps = {
	label: string;
	/** Noninteractive display of the label. Keep the text for search and accessible names. */
	content?: ReactNode;
	onClear: () => void;
} & ({ id: number; name?: string; value?: never } | { value: string; id?: never; name?: never });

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
