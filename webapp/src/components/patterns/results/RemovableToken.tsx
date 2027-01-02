import { cn } from "cn";
import { XIcon } from "lucide-react";
import type { ReactNode } from "react";
import { Button } from "@/components/ui/button";
import { ButtonGroup, ButtonGroupText } from "@/components/ui/button-group";

export interface RemovableTokenProps {
	label: string;
	/** Noninteractive display of the label. Keep the text for search and accessible names. */
	content?: ReactNode;
	removeLabel: string;
	onRemove: () => void;
	disabled?: boolean;
	className?: string;
}

/**
 * One chosen value as text, with a button that removes it.
 *
 * **Use it** for a value that a person added to a short list, such as a host or a filter in effect.
 * **Not for** a value that cannot be removed: use `Badge`. Not for a choice among options: use `ToggleGroup` or `FacetMultiSelect`.
 *
 * A long value wraps to two lines and its full text is the title. `removeLabel` names the value, so that
 * two buttons in one list do not have the same name. `content` replaces how the value looks, not its text.
 */
export function RemovableToken({
	label,
	content,
	removeLabel,
	onRemove,
	disabled = false,
	className,
}: RemovableTokenProps) {
	return (
		<ButtonGroup>
			<ButtonGroupText className={cn("min-h-8 max-w-xs min-w-0 py-1", className)}>
				<span className="line-clamp-2 wrap-anywhere whitespace-normal" title={label}>
					{content ?? label}
				</span>
			</ButtonGroupText>
			<Button
				variant="outline"
				size="sm"
				className="shrink-0!"
				aria-label={removeLabel}
				disabled={disabled}
				onClick={onRemove}
			>
				<XIcon aria-hidden />
			</Button>
		</ButtonGroup>
	);
}
