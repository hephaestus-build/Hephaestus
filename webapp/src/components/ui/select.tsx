import {
	type SelectProps,
	SelectClear as SelectClearPrimitive,
	SelectContent as SelectContentPrimitive,
	SelectEmpty as SelectEmptyPrimitive,
	SelectGroup as SelectGroupPrimitive,
	SelectGroupLabel,
	SelectInput as SelectInputPrimitive,
	SelectItem as SelectItemPrimitive,
	SelectItemIndicator,
	SelectList as SelectListPrimitive,
	Select as SelectPrimitive,
	SelectSeparator as SelectSeparatorPrimitive,
	SelectTrigger as SelectTriggerPrimitive,
	SelectValue as SelectValuePrimitive,
} from "@ui-sdk/react/select";
import { CheckIcon, ChevronDownIcon, SearchIcon } from "lucide-react";
import { createContext, useContext } from "react";
import type * as React from "react";

import { cn } from "cn";

import type { AccessibleNameProps } from "@/components/ui/accessible-name";
import { buttonVariants } from "@/components/ui/button";
import { InputGroup, InputGroupAddon } from "@/components/ui/input-group";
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
const SelectId = createContext<string | undefined>(undefined);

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
	onValueChange?: (value: NoInfer<Value>, details: SelectDetails<Value, false>) => void;
}

interface MultipleSelectProps<Value extends string | number> extends SelectRootProps<Value> {
	multiple: true;
	value: Value[];
	/** `details` is UI SDK's: its `source` says how the change came, and `cancel()` refuses it. */
	onValueChange: (value: NoInfer<Value>[], details: SelectDetails<Value, true>) => void;
}

/**
 * `items` is required here, where UI SDK leaves it optional.
 *
 * A closed trigger shows the label of the selected value by finding it in `items`; with no `items`
 * it shows nothing until the list has opened once, so a select over a wire enum reads as empty.
 * Required rather than documented, because the failure is invisible while the list is open — which
 * is the state a play function opens and a screenshot captures, so it survives review. The items
 * keep their own `SelectItem` parts for styling, as UI SDK documents.
 *
 * The value type follows `items`, and a press always chooses one, so a single `onValueChange` never
 * sees `null`. `multiple` makes the value a list. A number value works too: UI SDK identifies a value
 * by its string, which `itemToValue` gives. `id` goes to the trigger, which UI SDK would otherwise
 * name itself.
 */
function Select<Value extends string | number>(
	props: SingleSelectProps<Value> | MultipleSelectProps<Value>,
) {
	const { id, items, ...options } = props;
	const shared = { items: [...items], itemToValue: String };
	return (
		<SelectId value={id}>
			{options.multiple === true ? (
				<SelectPrimitive<Value, true> {...options} {...shared} />
			) : (
				<SelectPrimitive<Value>
					{...options}
					{...shared}
					onValueChange={(next, details) => {
						if (next !== null) {
							options.onValueChange?.(next, details);
						}
					}}
				/>
			)}
		</SelectId>
	);
}

function SelectGroup({
	className,
	...props
}: Styled<React.ComponentProps<typeof SelectGroupPrimitive>>) {
	return <SelectGroupPrimitive className={cn("scroll-my-1 p-1", className)} {...props} />;
}

function SelectValue({
	className,
	...props
}: Styled<React.ComponentProps<typeof SelectValuePrimitive>>) {
	return <SelectValuePrimitive className={cn("flex flex-1 text-left", className)} {...props} />;
}

const chevron = (
	<ChevronDownIcon aria-hidden className="pointer-events-none size-4 text-muted-foreground" />
);

/**
 * `icon` replaces the chevron after the value, and `null` leaves it out. UI SDK's Select ships no
 * trigger icon part: its docs draw the chevron as the trigger's own child.
 *
 * `pending` diverges from the registry: a `<Spinner />` shows before the value once the change has
 * taken `usePendingSpinner`'s second, as `Button`'s `pending` does and for the reason `webapp/DESIGN.md`
 * § Loading and errors gives. It shows progress only and does not block a new choice: the `Select`
 * root owns `disabled`.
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
	const id = useContext(SelectId);
	return (
		<SelectTriggerPrimitive
			id={id}
			data-size={size}
			className={cn(
				"flex w-fit items-center justify-between gap-1.5 rounded-lg border border-control-edge bg-transparent py-2 pr-2 pl-2.5 text-sm whitespace-nowrap transition-colors outline-none select-none focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-focus-halo disabled:cursor-not-allowed disabled:opacity-50 aria-invalid:border-destructive aria-invalid:ring-3 aria-invalid:ring-destructive/20 data-[placeholder]:text-muted-foreground data-[size=default]:h-8 data-[size=sm]:h-7 data-[size=sm]:rounded-[min(var(--radius-md),10px)] *:data-[slot=select-value]:line-clamp-1 *:data-[slot=select-value]:flex *:data-[slot=select-value]:items-center *:data-[slot=select-value]:gap-1.5 dark:bg-input/30 dark:hover:bg-input/50 dark:aria-invalid:border-destructive/50 dark:aria-invalid:ring-destructive/40 [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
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

/**
 * The list, and its accessible name. UI SDK names the listbox after its trigger; the name stays
 * required here so a list never reads as an anonymous set of options when the trigger is unnamed.
 * A select opens at once, with no animation (`webapp/DESIGN.md` § Motion).
 */
type SelectContentProps = Omit<
	Styled<React.ComponentProps<typeof SelectContentPrimitive>>,
	"aria-label" | "aria-labelledby"
> &
	AccessibleNameProps;

function SelectContent({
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
				"relative isolate z-50 max-h-(--available-height) w-(--anchor-width) min-w-36 origin-(--transform-origin) overflow-x-hidden overflow-y-auto rounded-lg bg-popover p-1 text-popover-foreground shadow-md ring-1 ring-foreground/10 outline-none",
				className,
			)}
			{...props}
		/>
	);
}

/** The search field at the top of the list. Opening the list focuses it, and closing empties it. */
function SelectInput({
	className,
	...props
}: Styled<React.ComponentProps<typeof SelectInputPrimitive>>) {
	return (
		<InputGroup className="mx-1 mt-1 mb-0 h-8! w-auto! rounded-lg! border-input/30 bg-input/30 shadow-none! *:data-[slot=input-group-addon]:pl-2!">
			<SelectInputPrimitive
				data-input-group-control=""
				className={cn(
					"w-full flex-1 bg-transparent text-sm outline-hidden disabled:cursor-not-allowed disabled:opacity-50",
					className,
				)}
				{...props}
			/>
			<InputGroupAddon>
				<SearchIcon aria-hidden className="size-4 shrink-0 opacity-50" />
			</InputGroupAddon>
		</InputGroup>
	);
}

type SelectListProps = Omit<
	Styled<React.ComponentProps<typeof SelectListPrimitive>>,
	"aria-label" | "aria-labelledby"
> &
	AccessibleNameProps;

/**
 * The listbox under a `SelectInput`, which scrolls while the search field stays in view. UI SDK hides
 * the items the search does not match.
 */
function SelectList({ className, ...props }: SelectListProps) {
	return (
		<SelectListPrimitive
			className={cn(
				"max-h-72 scroll-py-1 overflow-x-hidden overflow-y-auto p-1 outline-none",
				className,
			)}
			{...props}
		/>
	);
}

/** Shows a message while the search matches nothing. */
function SelectEmpty({
	className,
	...props
}: Styled<React.ComponentProps<typeof SelectEmptyPrimitive>>) {
	return (
		<SelectEmptyPrimitive
			className={cn("py-6 text-center text-sm text-muted-foreground empty:hidden", className)}
			{...props}
		/>
	);
}

/** Selects nothing and returns focus to the trigger. Shown while something is selected. */
function SelectClear({
	className,
	...props
}: Styled<React.ComponentProps<typeof SelectClearPrimitive>>) {
	return (
		<SelectClearPrimitive
			className={cn(
				buttonVariants({ variant: "ghost", size: "sm" }),
				"w-full font-normal",
				className,
			)}
			{...props}
		/>
	);
}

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

function SelectItem({
	className,
	children,
	...props
}: Styled<React.ComponentProps<typeof SelectItemPrimitive>> & { children?: React.ReactNode }) {
	return (
		<SelectItemPrimitive
			className={cn(
				"relative flex w-full cursor-default items-center gap-1.5 rounded-md py-1 pr-8 pl-1.5 text-sm outline-hidden select-none focus:bg-accent focus:text-accent-foreground not-data-[variant=destructive]:focus:**:text-accent-foreground data-highlighted:bg-accent data-highlighted:text-accent-foreground data-[disabled]:pointer-events-none data-[disabled]:opacity-50 [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4 *:[span]:last:flex *:[span]:last:items-center *:[span]:last:gap-2",
				highlightedItem,
				className,
			)}
			{...props}
		>
			<span className="flex flex-1 shrink-0 gap-2 whitespace-nowrap">{children}</span>
			<SelectItemIndicator className="pointer-events-none absolute right-2 flex size-4 items-center justify-center">
				<CheckIcon className="pointer-events-none" />
			</SelectItemIndicator>
		</SelectItemPrimitive>
	);
}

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

export {
	Select,
	SelectClear,
	SelectContent,
	SelectEmpty,
	SelectGroup,
	SelectInput,
	SelectItem,
	SelectLabel,
	SelectList,
	SelectSeparator,
	SelectTrigger,
	SelectValue,
};
