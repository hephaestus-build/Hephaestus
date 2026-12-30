import { cn } from "cn";
import { XIcon } from "lucide-react";
import { Button } from "@/components/ui/button";
import { ButtonGroup, ButtonGroupText } from "@/components/ui/button-group";

export interface RemovableTokenProps {
	label: string;
	removeLabel: string;
	onRemove: () => void;
	disabled?: boolean;
	className?: string;
}

export function RemovableToken({
	label,
	removeLabel,
	onRemove,
	disabled = false,
	className,
}: RemovableTokenProps) {
	return (
		<ButtonGroup>
			<ButtonGroupText className={cn("min-h-8 max-w-xs min-w-0 py-1", className)}>
				<span className="line-clamp-2 wrap-anywhere whitespace-normal" title={label}>
					{label}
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
