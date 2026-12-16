import {
	ListboxItem as ListboxItemPrimitive,
	Listbox as ListboxPrimitive,
} from "@ui-sdk/react/listbox";
import type { ComponentProps, ReactNode } from "react";

import { cn } from "cn";

import type { AccessibleNameProps } from "@/components/ui/accessible-name";
import { highlightedItem } from "@/components/ui/part-class";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

/**
 * A checklist that stays on the page, such as the options under a search field. Arrow keys move
 * between the options, and Space or a press toggles one. Keep the search field and the empty message
 * outside the list: its contents are options only.
 */
function Listbox<Value extends string>({
	className,
	value,
	onValueChange,
	disabled,
	id,
	children,
	...name
}: {
	className?: string;
	value: readonly Value[];
	onValueChange: (value: Value[]) => void;
	disabled?: boolean;
	id?: string;
	children?: ReactNode;
} & AccessibleNameProps) {
	return (
		<ListboxPrimitive<Value, true>
			id={id}
			multiple
			value={[...value]}
			onValueChange={onValueChange}
			disabled={disabled}
			className={cn(
				"max-h-72 scroll-py-1 overflow-x-hidden overflow-y-auto p-1 outline-none",
				className,
			)}
			{...name}
		>
			{children}
		</ListboxPrimitive>
	);
}

function ListboxItem<Value extends string>({
	className,
	...props
}: Styled<ComponentProps<typeof ListboxItemPrimitive<Value>>> & { children?: ReactNode }) {
	return (
		<ListboxItemPrimitive<Value>
			className={cn(
				"relative flex w-full cursor-default items-center gap-1.5 rounded-md px-1.5 py-1 text-sm outline-hidden select-none focus-visible:bg-accent focus-visible:text-accent-foreground data-highlighted:bg-accent data-highlighted:text-accent-foreground data-[disabled]:pointer-events-none data-[disabled]:opacity-50 [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
				highlightedItem,
				className,
			)}
			{...props}
		/>
	);
}

export { Listbox, ListboxItem };
