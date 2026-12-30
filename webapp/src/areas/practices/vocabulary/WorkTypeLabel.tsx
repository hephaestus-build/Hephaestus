import { cn } from "cn";
import { useWorkGlyph } from "@/integrations/registry";
import { itemKindLabel } from "@/lib/item-kinds";
import { useWorkOptions } from "@/lib/work-options";

export interface WorkTypeLabelProps {
	/** The wire value. An unknown kind gets a neutral glyph. */
	itemKind: string | undefined;
	/** The authoring catalog can offer kinds that have no source in this workspace. */
	fallbackLabel?: string;
	className?: string;
}

/**
 * The kind of work a practice reviews, as one glyph and one phrase.
 *
 * Not a `StatusBadge`: the work type is not a status, it is what the practice is *about*, and a chip
 * would compete with the badges that report an exception. It reads as caption text.
 */
export function WorkTypeLabel({ itemKind, fallbackLabel, className }: WorkTypeLabelProps) {
	const options = useWorkOptions().filter((option) => option.kind === itemKind);
	const provider = options.length === 1 ? options[0]?.provider : undefined;
	const Icon = useWorkGlyph(itemKind ?? "", provider);
	return (
		<span className={cn("inline-flex items-center gap-1.5", className)}>
			<Icon className="size-3.5 shrink-0 text-muted-foreground" aria-hidden />
			{options.length === 0 && fallbackLabel !== undefined
				? fallbackLabel
				: itemKindLabel(itemKind, 1, options)}
		</span>
	);
}
