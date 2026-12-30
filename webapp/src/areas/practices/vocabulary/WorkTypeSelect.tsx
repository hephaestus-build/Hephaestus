import type { ItemEventOption } from "@/api/types.gen";
import { WorkTypeLabel } from "@/components/practice-vocabulary/WorkTypeLabel";
import type { AccessibleNameProps } from "@/components/ui/accessible-name";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";

interface Choice {
	value: string;
	label: string;
	events?: readonly ItemEventOption[];
}

function display(choice: Choice) {
	return choice.value === "ALL" ? (
		choice.label
	) : (
		<WorkTypeLabel
			itemKind={choice.value}
			label={choice.label}
			events={choice.events}
			className="whitespace-normal"
		/>
	);
}

export function WorkTypeSelect({
	items,
	value,
	onChange,
	id,
	className,
	...name
}: AccessibleNameProps & {
	items: readonly Choice[];
	value: string;
	onChange: (value: string) => void;
	id?: string;
	className?: string;
}) {
	const selected = items.find((item) => item.value === value);
	return (
		<Select items={items} value={value} onValueChange={requireSelection(onChange)}>
			<SelectTrigger id={id} className={className} {...name}>
				<SelectValue>{selected && display(selected)}</SelectValue>
			</SelectTrigger>
			<SelectContent {...name}>
				{items.map((item) => (
					<SelectItem key={item.value} value={item.value} label={item.label}>
						{display(item)}
					</SelectItem>
				))}
			</SelectContent>
		</Select>
	);
}
