import {
	type SelectProps,
	SelectContent as SelectContentPrimitive,
	SelectGroup as SelectGroupPrimitive,
	SelectGroupLabel,
	SelectItem as SelectItemPrimitive,
	SelectItemIndicator,
	Select as SelectPrimitive,
	SelectSeparator as SelectSeparatorPrimitive,
	SelectTrigger as SelectTriggerPrimitive,
	SelectValue as SelectValuePrimitive,
} from "@ui-sdk/react/select";
import { CheckIcon, ChevronDownIcon } from "lucide-react";
import { createContext, useContext } from "react";
import type * as React from "react";

import { cn } from "cn";

import type { AccessibleNameProps } from "@/components/ui/accessible-name";
import { highlightedItem } from "@/components/ui/part-class";
import { Spinner } from "@/components/ui/spinner";
import { usePendingSpinner } from "@/lib/use-pending-spinner";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

/** A value and the text the closed trigger shows for it. `keywords` are more words a search matches. */
interface SelectOption<Value extends string | number> {
	value: Value;
	label: string;
	keywords?: string[];
	disabled?: boolean;
}

/** The root's `id` names its trigger, so a `FieldLabel htmlFor` reaches the control it labels. */
const SelectContext = createContext<{
	id?: string;
	items: readonly SelectOption<string | number>[];
}>({ items: [] });

type SelectDetails<Value, Multiple extends boolean> = Parameters<
	NonNullable<SelectProps<Value, Multiple>["onValueChange"]>
>[1];

type SelectRootProps<Value extends string | number> = Omit<
	SelectProps<Value>,
	"items" | "value" | "defaultValue" | "onValueChange" | "multiple" | "itemToValue"
> & {
	id?: string;
	items: readonly SelectOption<Value>[];
};

interface SingleSelectProps<Value extends string | number> extends SelectRootProps<Value> {
	multiple?: false;
	value?: Value | null;
	defaultValue?: Value | null;
	/** `details` is UI SDK's: its `source` says how the change came, and `cancel()` refuses it. */
	onValueChange?: (value: NoInfer<Value> | null, details: SelectDetails<Value, false>) => void;
}

interface MultipleSelectProps<Value extends string | number> extends SelectRootProps<Value> {
	multiple: true;
	value: Value[];
	/** `details` is UI SDK's: its `source` says how the change came, and `cancel()` refuses it. */
	onValueChange: (value: NoInfer<Value>[], details: SelectDetails<Value, true>) => void;
}

/**
 * **Use it** to choose from a known set of values when space is limited.
 * **Not for** commands. Use DropdownMenu. For a few visible choices, use RadioGroup.
 *
 * Pass `items` once. SelectValue shows the selected label and SelectContent renders
 * those options. Add SelectItem children only for custom rows or groups.
 *
 * Set `multiple` and supply an array for several choices. SelectClear sets a single
 * value to `null` and a multiple value to an empty array.
 *
 * Use SelectInput for a long list. If the results come from a server, set `status` and
 * render SelectStatus so a delay or failure cannot look like an empty result.
 *
 * [APG combobox](https://www.w3.org/WAI/ARIA/apg/patterns/combobox/) · [UI SDK](https://ui-sdk.dev/docs/react/components/select)
 */
function Select<Value extends string | number>(
	props: SingleSelectProps<Value> | MultipleSelectProps<Value>,
) {
	const { id, items, ...options } = props;
	const shared = { items: [...items], itemToValue: String };
	return (
		<SelectContext value={{ id, items }}>
			{options.multiple === true ? (
				<SelectPrimitive<Value, true> {...options} {...shared} />
			) : (
				<SelectPrimitive<Value> {...options} {...shared} />
			)}
		</SelectContext>
	);
}

/**
 * Groups related options. Add a SelectLabel to name the group.
 */
function SelectGroup({
	className,
	...props
}: Styled<React.ComponentProps<typeof SelectGroupPrimitive>>) {
	return <SelectGroupPrimitive className={cn("scroll-my-1 p-1", className)} {...props} />;
}

/**
 * Shows the selected label or the placeholder inside the trigger.
 */
function SelectValue({
	className,
	...props
}: Styled<React.ComponentProps<typeof SelectValuePrimitive>>) {
	return (
		<SelectValuePrimitive
			className={cn(
				"min-w-0 flex-1 truncate text-start has-[>*]:flex has-[>*]:items-center has-[>*]:gap-1.5",
				className,
			)}
			{...props}
		/>
	);
}

const chevron = (
	<ChevronDownIcon aria-hidden className="pointer-events-none size-4 text-muted-foreground" />
);

/**
 * Opens the list. While pending it reports progress and accepts another selection. Pass null for icon to omit the chevron.
 */
function SelectTrigger({
	className,
	size = "default",
	pending = false,
	icon = chevron,
	children,
	...props
}: Styled<React.ComponentProps<typeof SelectTriggerPrimitive>> & {
	size?: "sm" | "default";
	pending?: boolean;
	icon?: React.ReactNode;
	children?: React.ReactNode;
}) {
	const showSpinner = usePendingSpinner(pending);
	const { id } = useContext(SelectContext);
	return (
		<SelectTriggerPrimitive
			id={id}
			// Safari otherwise skips buttons in the default Tab order.
			tabIndex={0}
			aria-busy={pending || undefined}
			data-size={size}
			className={cn(
				"field-surface flex w-fit max-w-full min-w-0 items-center justify-between gap-1.5 py-2 ps-2.5 pe-2 text-sm whitespace-nowrap transition-colors outline-none select-none focus-visible:border-ring focus-visible:ring-2 focus-visible:ring-focus-halo disabled:cursor-not-allowed disabled:opacity-50 aria-invalid:border-destructive data-[placeholder]:text-muted-foreground data-[size=default]:h-9 data-[size=sm]:h-7 data-[size=sm]:rounded-[min(var(--radius-md),10px)] [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
				className,
			)}
			{...props}
		>
			{showSpinner && <Spinner data-slot="spinner" />}
			{children}
			{icon}
		</SelectTriggerPrimitive>
	);
}

type SelectContentProps = Omit<
	Styled<React.ComponentProps<typeof SelectContentPrimitive>>,
	"aria-label" | "aria-labelledby"
> &
	AccessibleNameProps;

/** SelectContent and SelectList render these rows by default. Allow wrapping when the full label matters. */
function SelectItems({ wrap = false }: { wrap?: boolean }) {
	const { items } = useContext(SelectContext);
	return items.map(({ value, label, disabled }) => (
		<SelectItem key={value} value={value} disabled={disabled}>
			{wrap ? <span className="min-w-0 wrap-anywhere whitespace-normal">{label}</span> : label}
		</SelectItem>
	));
}

/** Omit children for plain options. Add SelectList to keep a search field above the scrolling list. */
function SelectContent({
	children,
	className,
	side = "bottom",
	sideOffset = 4,
	align = "center",
	alignOffset = 0,
	alignItemWithTrigger = true,
	...props
}: SelectContentProps) {
	return (
		<SelectContentPrimitive
			side={side}
			sideOffset={sideOffset}
			align={align}
			alignOffset={alignOffset}
			alignItemWithTrigger={alignItemWithTrigger}
			className={cn(
				"relative isolate z-50 max-h-(--available-height) w-(--anchor-width) min-w-36 origin-(--transform-origin) overflow-x-hidden overflow-y-auto rounded-lg bg-popover p-1 text-popover-foreground shadow-lg ring-1 ring-foreground/10 outline-none has-data-[slot=select-list]:flex has-data-[slot=select-list]:flex-col has-data-[slot=select-list]:overflow-hidden",
				className,
			)}
			{...props}
		>
			{children ?? <SelectItems />}
		</SelectContentPrimitive>
	);
}

/**
 * Names a section of options. Use FieldLabel for the control itself.
 */
function SelectLabel({
	className,
	...props
}: Styled<React.ComponentProps<typeof SelectGroupLabel>>) {
	return (
		<SelectGroupLabel
			className={cn("px-1.5 py-1 text-xs text-muted-foreground", className)}
			{...props}
		/>
	);
}

/**
 * Use the same value as in items. The check marks the selection while the outline follows keyboard focus.
 */
function SelectItem({
	className,
	children,
	...props
}: Styled<React.ComponentProps<typeof SelectItemPrimitive>> & { children?: React.ReactNode }) {
	return (
		<SelectItemPrimitive
			className={cn(
				"relative flex w-full cursor-default items-center gap-1.5 rounded-md py-1 ps-1.5 pe-8 text-sm outline-hidden select-none focus:bg-accent focus:text-accent-foreground not-data-[variant=destructive]:focus:**:text-accent-foreground data-highlighted:bg-accent data-highlighted:text-accent-foreground data-highlighted:**:text-accent-foreground data-[disabled]:pointer-events-none data-[disabled]:opacity-50 [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4 *:[span]:last:flex *:[span]:last:items-center *:[span]:last:gap-2",
				highlightedItem,
				className,
			)}
			{...props}
		>
			<span className="flex min-w-0 flex-1 items-center gap-2 whitespace-nowrap">
				{/* Text directly in a flex row cannot end in "…", so it gets its own span. */}
				{typeof children === "string" ? <span className="truncate">{children}</span> : children}
			</span>
			<SelectItemIndicator className="pointer-events-none absolute end-2 flex size-4 items-center justify-center">
				<CheckIcon aria-hidden className="pointer-events-none" />
			</SelectItemIndicator>
		</SelectItemPrimitive>
	);
}

/**
 * Separates groups of options without adding a tab stop.
 */
function SelectSeparator({
	className,
	...props
}: Styled<React.ComponentProps<typeof SelectSeparatorPrimitive>>) {
	return (
		<SelectSeparatorPrimitive
			className={cn("pointer-events-none -mx-1 my-1 h-px bg-border", className)}
			{...props}
		/>
	);
}

/** Refuse a clear request when the setting must always have a value. */
function requireSelection<Value>(
	change: (value: Value, details: SelectDetails<Value, false>) => void,
) {
	return (value: Value | null, details: SelectDetails<Value, false>) => {
		if (value === null) {
			details.cancel();
			return;
		}
		change(value, details);
	};
}

export {
	requireSelection,
	Select,
	SelectContent,
	SelectGroup,
	SelectItem,
	SelectItems,
	SelectLabel,
	SelectSeparator,
	SelectTrigger,
	SelectValue,
};
