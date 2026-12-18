import {
	ComboboxContent as ComboboxContentPrimitive,
	ComboboxEmpty as ComboboxEmptyPrimitive,
	ComboboxInput as ComboboxInputPrimitive,
	ComboboxItem as ComboboxItemPrimitive,
	ComboboxItemIndicator as ComboboxItemIndicatorPrimitive,
	ComboboxList as ComboboxListPrimitive,
	Combobox as ComboboxPrimitive,
	ComboboxSeparator as ComboboxSeparatorPrimitive,
	ComboboxTrigger as ComboboxTriggerPrimitive,
} from "@ui-sdk/react/combobox";
import { Field, useFieldControl } from "@ui-sdk/react/field";
import { CheckIcon, SearchIcon } from "lucide-react";
import {
	type ComponentProps,
	createContext,
	type ReactElement,
	type ReactNode,
	useContext,
	useState,
} from "react";

import { cn } from "cn";

import type { AccessibleNameProps } from "@/components/ui/accessible-name";
import { InputGroup, InputGroupAddon } from "@/components/ui/input-group";
import { highlightedItem } from "@/components/ui/part-class";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

/** Registers the trigger, for the popup to anchor to and for focus to return to. */
const ComboboxTriggerContext = createContext<((trigger: HTMLButtonElement | null) => void) | null>(
	null,
);

/** The trigger element, once it has mounted. */
const ComboboxAnchor = createContext<HTMLButtonElement | null>(null);

interface ComboboxBaseProps<Item> {
	items: readonly Item[];
	/** The text an item shows. Typing matches it, ignoring case and accents. */
	itemToStringLabel: (item: Item) => string;
	/** More text typing matches, such as a description beside the label. */
	itemToSearchText?: (item: Item) => string;
	/** Whether two items are the same option, for values that are not the same object. */
	isItemEqualToValue?: (item: Item, value: Item) => boolean;
	disabled?: boolean;
	children?: ReactNode;
}

interface SingleComboboxProps<Item> extends ComboboxBaseProps<Item> {
	multiple?: false;
	value: NoInfer<Item> | null;
	onValueChange: (
		value: NoInfer<Item> | null,
		details: Parameters<
			NonNullable<ComponentProps<typeof ComboboxPrimitive<Item>>["onValueChange"]>
		>[1],
	) => void;
}

interface MultipleComboboxProps<Item> extends ComboboxBaseProps<Item> {
	multiple: true;
	value: NoInfer<Item>[];
	onValueChange: (
		value: NoInfer<Item>[],
		details: Parameters<
			NonNullable<ComponentProps<typeof ComboboxPrimitive<Item, true>>["onValueChange"]>
		>[1],
	) => void;
}

/**
 * **Use it** to find one or more choices by typing.
 * **Not for** a short list without search. Use Select.
 *
 * **Do** give the search field and the list separate names.
 * **Don't** use the display name as an identifier when two options can share it.
 *
 * [UI SDK](https://ui-sdk.dev/docs/components/combobox) · [ARIA pattern](https://www.w3.org/WAI/ARIA/apg/patterns/combobox/)
 *
 * A button that opens a list with a search field in it, over object items.
 *
 * UI SDK's combobox is an input with a list; this is its "input in the popup" form, which its docs
 * build by hand: the list anchors to the button, each open starts with an empty search, and closing
 * returns focus to the button. An item is identified by its position in `items`, so two items with
 * the same label stay apart. The item type follows `items` alone.
 */
function Combobox<Item>(props: SingleComboboxProps<Item> | MultipleComboboxProps<Item>) {
	const {
		items,
		itemToStringLabel,
		itemToSearchText,
		isItemEqualToValue = Object.is,
		disabled,
		children,
	} = props;
	const [trigger, setTrigger] = useState<HTMLButtonElement | null>(null);
	const [query, setQuery] = useState("");
	const keyOf = (item: Item) => {
		const index = items.findIndex((candidate) => isItemEqualToValue(candidate, item));
		return index === -1 ? itemToStringLabel(item) : String(index);
	};
	const shared = {
		items: items.map((item) => ({
			value: item,
			label: itemToStringLabel(item),
			keywords: itemToSearchText ? [itemToSearchText(item)] : undefined,
		})),
		itemToValue: keyOf,
		itemToLabel: itemToStringLabel,
		isItemEqualToValue,
		disabled,
		query,
		onQueryChange: setQuery,
		onOpenChange: (open: boolean) => {
			if (open) {
				setQuery("");
			}
		},
		onOpenChangeComplete: (open: boolean) => {
			if (!open) {
				trigger?.focus();
			}
		},
		children,
	};
	return (
		<ComboboxTriggerContext value={setTrigger}>
			<ComboboxAnchor value={trigger}>
				{props.multiple === true ? (
					<ComboboxPrimitive<Item, true>
						{...shared}
						multiple
						value={props.value}
						onValueChange={props.onValueChange}
					/>
				) : (
					<ComboboxPrimitive<Item>
						{...shared}
						value={props.value}
						onValueChange={props.onValueChange}
					/>
				)}
			</ComboboxAnchor>
		</ComboboxTriggerContext>
	);
}

/** Decoration beside the trigger's text, such as a chevron. */
function ComboboxIcon({ className, ...props }: ComponentProps<"span">) {
	return (
		<span
			aria-hidden
			data-slot="combobox-icon"
			className={cn("pointer-events-none shrink-0 text-muted-foreground", className)}
			{...props}
		/>
	);
}

/** Opens the search field and displays the current selection. */
function ComboboxTrigger({
	className,
	size = "default",
	children,
	...props
}: Styled<ComponentProps<typeof ComboboxTriggerPrimitive>> & {
	size?: "sm" | "default";
	children?: ReactNode;
}) {
	const setTrigger = useContext(ComboboxTriggerContext);
	const field = useFieldControl(props);
	const trigger = { ref: setTrigger, ...props };
	return (
		<ComboboxTriggerPrimitive
			data-size={size}
			className={cn(
				"flex w-fit items-center justify-between gap-1.5 rounded-lg border border-control-edge bg-transparent py-2 pr-2 pl-2.5 text-sm whitespace-nowrap transition-colors outline-none select-none focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-focus-halo disabled:cursor-not-allowed disabled:opacity-50 aria-invalid:border-destructive aria-invalid:ring-3 aria-invalid:ring-destructive/20 data-[placeholder]:text-muted-foreground data-[size=default]:h-8 data-[size=sm]:h-7 data-[size=sm]:rounded-[min(var(--radius-md),10px)] dark:bg-input/30 dark:hover:bg-input/50 dark:aria-invalid:border-destructive/50 dark:aria-invalid:ring-destructive/40 [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
				className,
			)}
			{...(field ? field.props(trigger) : trigger)}
		>
			{children}
		</ComboboxTriggerPrimitive>
	);
}

/** A combobox opens at once, with no animation (`webapp/DESIGN.md` § Motion). */
function ComboboxContent({
	className,
	side = "bottom",
	sideOffset = 4,
	align = "center",
	alignOffset = 0,
	...props
}: Styled<ComponentProps<typeof ComboboxContentPrimitive>>) {
	const anchor = useContext(ComboboxAnchor);
	return (
		<ComboboxContentPrimitive
			anchor={anchor}
			side={side}
			sideOffset={sideOffset}
			align={align}
			alignOffset={alignOffset}
			className={cn(
				"relative isolate z-50 flex max-h-(--available-height) w-(--anchor-width) min-w-36 origin-(--transform-origin) flex-col overflow-hidden rounded-lg bg-popover p-1 text-popover-foreground shadow-md ring-1 ring-foreground/10",
				className,
			)}
			{...props}
		/>
	);
}

/** The search field at the top of the list. The list's first open focuses it. */
function ComboboxSearchInput({
	className,
	containerClassName,
	...props
}: Styled<ComponentProps<typeof ComboboxInputPrimitive>> & { containerClassName?: string }) {
	return (
		// The popup search keeps its own name when the trigger belongs to a field.
		<Field className={cn("p-1 pb-0", containerClassName)}>
			<InputGroup className="h-8! rounded-lg! border-input/30 bg-input/30 shadow-none! *:data-[slot=input-group-addon]:pl-2!">
				<ComboboxInputPrimitive
					// oxlint-disable-next-line jsx-a11y/no-autofocus -- The field is the reason the list opened; UI SDK documents autofocus for a search field in the popup.
					autoFocus
					data-input-group-control=""
					className={cn(
						"w-full flex-1 bg-transparent text-sm outline-hidden disabled:cursor-not-allowed disabled:opacity-50",
						className,
					)}
					{...props}
				/>
				<InputGroupAddon>
					<SearchIcon className="size-4 shrink-0 opacity-50" />
				</InputGroupAddon>
			</InputGroup>
		</Field>
	);
}

/**
 * The listbox itself, which is why the accessible name is required here. `children` renders one
 * matching item; UI SDK filters `items` as the reader types.
 */
type ComboboxListProps<Item> = Omit<
	Styled<ComponentProps<typeof ComboboxListPrimitive>>,
	"aria-label" | "aria-labelledby" | "children"
> &
	AccessibleNameProps & { children: (item: Item) => ReactElement };

function ComboboxList<Item>({ className, children, ...props }: ComboboxListProps<Item>) {
	return (
		<ComboboxListPrimitive
			className={cn(
				"max-h-72 scroll-py-1 overflow-x-hidden overflow-y-auto p-1 outline-none",
				className,
			)}
			{...props}
		>
			{({ items }) =>
				items.map((entry) =>
					typeof entry === "object" && "value" in entry
						? // oxlint-disable-next-line typescript/no-unsafe-type-assertion -- `Combobox` builds every entry from an `Item`.
							children(entry.value as Item)
						: null,
				)
			}
		</ComboboxListPrimitive>
	);
}

/** Shows a message when the search has no matches. */
function ComboboxEmpty({
	className,
	...props
}: Styled<ComponentProps<typeof ComboboxEmptyPrimitive>>) {
	return (
		<ComboboxEmptyPrimitive
			className={cn("py-6 text-center text-sm text-muted-foreground empty:hidden", className)}
			{...props}
		/>
	);
}

/** One matching choice with its original item as the value. */
function ComboboxItem<Item>({
	className,
	children,
	...props
}: Styled<ComponentProps<typeof ComboboxItemPrimitive<Item>>> & { children?: ReactNode }) {
	return (
		<ComboboxItemPrimitive<Item>
			className={cn(
				"relative flex w-full cursor-default items-center gap-1.5 rounded-md py-1 pr-8 pl-1.5 text-sm outline-hidden select-none data-highlighted:bg-accent data-highlighted:text-accent-foreground data-highlighted:**:text-accent-foreground data-[disabled]:pointer-events-none data-[disabled]:opacity-50 [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
				highlightedItem,
				className,
			)}
			{...props}
		>
			{children}
		</ComboboxItemPrimitive>
	);
}

/** Shows a check beside a selected option. */
function ComboboxItemIndicator({
	className,
	...props
}: Styled<ComponentProps<typeof ComboboxItemIndicatorPrimitive>>) {
	return (
		<ComboboxItemIndicatorPrimitive
			className={cn(
				"pointer-events-none absolute right-2 flex size-4 items-center justify-center",
				className,
			)}
			{...props}
		>
			<CheckIcon className="pointer-events-none" />
		</ComboboxItemIndicatorPrimitive>
	);
}

/** Decorative: `separator` is not an allowed child of `listbox`, so UI SDK's part is presentational. */
function ComboboxSeparator({
	className,
	...props
}: Styled<ComponentProps<typeof ComboboxSeparatorPrimitive>>) {
	return (
		<ComboboxSeparatorPrimitive
			className={cn("pointer-events-none -mx-1 my-1 h-px bg-border", className)}
			{...props}
		/>
	);
}

export {
	Combobox,
	ComboboxContent,
	ComboboxEmpty,
	ComboboxIcon,
	ComboboxItem,
	ComboboxItemIndicator,
	ComboboxList,
	ComboboxSearchInput,
	ComboboxSeparator,
	ComboboxTrigger,
};
