import {
	ComboboxChip as ComboboxChipPrimitive,
	ComboboxChipRemove,
	ComboboxChips as ComboboxChipsPrimitive,
	ComboboxClear as ComboboxClearPrimitive,
	ComboboxContent as ComboboxContentPrimitive,
	ComboboxEmpty as ComboboxEmptyPrimitive,
	ComboboxGroup as ComboboxGroupPrimitive,
	ComboboxGroupLabel as ComboboxGroupLabelPrimitive,
	ComboboxInput as ComboboxInputPrimitive,
	ComboboxItem as ComboboxItemPrimitive,
	ComboboxItemIndicator,
	ComboboxItemText as ComboboxItemTextPrimitive,
	ComboboxList as ComboboxListPrimitive,
	Combobox as ComboboxPrimitive,
	type ComboboxProps,
	ComboboxStatus as ComboboxStatusPrimitive,
	ComboboxTrigger as ComboboxTriggerPrimitive,
} from "@ui-sdk/react/combobox";
import { CheckIcon, ChevronDownIcon, XIcon } from "lucide-react";
import type * as React from "react";

import { cn } from "cn";
import type { AccessibleNameProps } from "@/components/ui/accessible-name";
import { buttonVariants } from "@/components/ui/button";
import { entryControl } from "@/components/ui/entry-class";
import { highlightedItem } from "@/components/ui/part-class";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

type Named<P> = Omit<Styled<P>, "aria-label" | "aria-labelledby"> & AccessibleNameProps;

/**
 * Finds a known option by typing part of its name. The value is always one of the options.
 *
 * **Use it** for a long list that people know by name, such as people, repositories or practices. Set `multiple` to keep several.
 * **Not for** text that need not match an option. Use Autocomplete. For a short list that people read before they choose, use Select.
 *
 * The typed text is only a search. Closing the list without a choice puts the chosen option's name back. Deleting all the text clears the choice.
 * Pass `items` so the field can show that name before the list first opens. A cleared value is `null`, or an empty array with `multiple`.
 *
 * For results from a server, set `status` and `filter={false}`, and render ComboboxStatus, so a delay or a failure cannot look like an empty result.
 *
 * Do: put it in a Field with a visible label. Don't: use the placeholder as the label. It goes away when a person types.
 *
 * [APG combobox](https://www.w3.org/WAI/ARIA/apg/patterns/combobox/) · [UI SDK](https://ui-sdk.dev/docs/react/components/combobox)
 */
function Combobox<T = string, Multiple extends boolean | undefined = false>(
	props: ComboboxProps<T, Multiple>,
) {
	return <ComboboxPrimitive<T, Multiple> {...props} />;
}

/**
 * Lays ComboboxClear and ComboboxTrigger over the end of the field. The field comes first inside it.
 */
function ComboboxControl({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="combobox-control"
			className={cn(
				"grid w-full min-w-0 grid-cols-[minmax(0,1fr)_auto_auto] items-start *:first:col-span-full *:first:row-start-1 has-data-[slot=combobox-clear]:*:first:pe-8 has-data-[slot=combobox-trigger]:*:first:pe-8 has-data-[slot=combobox-clear]:has-data-[slot=combobox-trigger]:*:first:pe-14",
				className,
			)}
			{...props}
		/>
	);
}

/** The search field. It shows the chosen option's name while the list is closed. */
function ComboboxInput({
	className,
	...props
}: Styled<React.ComponentProps<typeof ComboboxInputPrimitive>>) {
	return (
		<ComboboxInputPrimitive
			className={cn(entryControl, "h-9 py-1 text-ellipsis", className)}
			{...props}
		/>
	);
}

/** Opens and closes the list with a pointer. The arrow keys do it from the field, so Tab skips this button. */
function ComboboxTrigger({
	className,
	children,
	...props
}: Named<React.ComponentProps<typeof ComboboxTriggerPrimitive>>) {
	return (
		<ComboboxTriggerPrimitive
			className={cn(
				buttonVariants({ variant: "quiet", size: "icon-xs" }),
				"col-start-3 row-start-1 me-1.5 mt-1.5 aria-expanded:bg-transparent [input:enabled:read-only~&]:hidden",
				className,
			)}
			{...props}
		>
			{children ?? <ChevronDownIcon aria-hidden className="size-4" />}
		</ComboboxTriggerPrimitive>
	);
}

/** Empties the value and the search, and returns focus to the field. Shown while there is something to clear. */
function ComboboxClear({
	className,
	children,
	...props
}: Named<React.ComponentProps<typeof ComboboxClearPrimitive>>) {
	return (
		<ComboboxClearPrimitive
			// Safari skips a native button in the default Tab order without this.
			tabIndex={0}
			className={cn(
				buttonVariants({ variant: "quiet", size: "icon-xs" }),
				"col-start-2 row-start-1 mt-1.5 last:me-1.5",
				className,
			)}
			{...props}
		>
			{children ?? <XIcon aria-hidden className="size-3.5" />}
		</ComboboxClearPrimitive>
	);
}

/** The frame of a `multiple` field. Chips wrap onto new lines, with ComboboxChipsInput after the last one. */
function ComboboxChips({
	className,
	...props
}: Styled<React.ComponentProps<typeof ComboboxChipsPrimitive>>) {
	return (
		<ComboboxChipsPrimitive
			className={cn(
				"field-surface flex min-h-9 w-full min-w-0 cursor-text flex-wrap items-center gap-1 p-1.25 transition-colors has-[input:disabled]:cursor-not-allowed has-[input:disabled]:bg-input/50 has-[input:disabled]:opacity-50 has-[input:focus-visible]:border-ring has-[input:focus-visible]:ring-2 has-[input:focus-visible]:ring-focus-halo has-[input[aria-invalid=true]]:border-destructive dark:has-[input:disabled]:bg-input/80",
				className,
			)}
			{...props}
		/>
	);
}

/** The search field inside ComboboxChips, which draws the edge and the focus ring. */
function ComboboxChipsInput({
	className,
	...props
}: Styled<React.ComponentProps<typeof ComboboxInputPrimitive>>) {
	return (
		<ComboboxInputPrimitive
			className={cn(
				"h-6 min-w-24 flex-1 bg-transparent px-1.25 text-base outline-none placeholder:text-muted-foreground read-only:placeholder:text-transparent disabled:cursor-not-allowed md:text-sm",
				className,
			)}
			{...props}
		/>
	);
}

/**
 * One chosen option. `label` names the chip and its remove button. The arrow keys reach a chip from the
 * start of the field, and Backspace or Delete removes it.
 */
function ComboboxChip({
	value,
	label,
	className,
	...props
}: Omit<React.ComponentProps<"div">, "children" | "className" | "aria-label"> & {
	value: unknown;
	label: string;
	className?: string;
}) {
	return (
		<ComboboxChipPrimitive
			value={value}
			className={cn(
				"flex h-6 max-w-full min-w-0 cursor-default items-center rounded-sm bg-secondary ps-2 text-sm text-secondary-foreground outline-none focus-visible:outline-2 focus-visible:outline-ring focus-visible:outline-solid data-disabled:pe-2",
				className,
			)}
			{...props}
		>
			<bdi className="truncate">{label}</bdi>
			<ComboboxChipRemove
				aria-label={`Remove ${label}`}
				className={cn(
					buttonVariants({ variant: "quiet", size: "icon-xs" }),
					"rounded-sm hover:bg-foreground/10 data-disabled:hidden",
				)}
			>
				<XIcon aria-hidden />
			</ComboboxChipRemove>
		</ComboboxChipPrimitive>
	);
}

/** The list's popup. It opens at once, as wide as the field, and only ComboboxList scrolls in it. */
function ComboboxContent({
	className,
	sideOffset = 4,
	...props
}: Styled<React.ComponentProps<typeof ComboboxContentPrimitive>>) {
	return (
		<ComboboxContentPrimitive
			sideOffset={sideOffset}
			className={cn(
				"isolate z-50 flex max-h-(--available-height) w-(--anchor-width) max-w-(--available-width) min-w-36 flex-col overflow-hidden rounded-lg bg-popover text-popover-foreground shadow-lg ring-1 ring-foreground/10 outline-none",
				className,
			)}
			{...props}
		/>
	);
}

/** The listbox. Its children are ComboboxItem parts. UI SDK hides those that the search does not match. */
function ComboboxList({
	className,
	...props
}: Styled<React.ComponentProps<typeof ComboboxListPrimitive>> & { children: React.ReactNode }) {
	return (
		<ComboboxListPrimitive
			className={cn(
				"max-h-72 min-h-0 scroll-py-1 overflow-x-hidden overflow-y-auto p-1 outline-none not-has-[[role=option]:not([hidden])]:p-0",
				className,
			)}
			{...props}
		/>
	);
}

/**
 * An option, with its `label` as the content. Add children, with a ComboboxItemText among them, for an icon or a detail.
 * The check marks the choice, and the outline follows the arrow keys.
 */
function ComboboxItem<T = string>({
	className,
	children,
	...props
}: Omit<Styled<React.ComponentProps<typeof ComboboxItemPrimitive<T>>>, "children"> & {
	label: string;
	children?: React.ReactNode;
}) {
	return (
		<ComboboxItemPrimitive<T>
			className={cn(
				"relative flex cursor-default items-center gap-2 rounded-md py-1.5 ps-2 pe-8 text-sm outline-hidden select-none data-highlighted:bg-accent data-highlighted:text-accent-foreground data-disabled:pointer-events-none data-disabled:opacity-50 [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
				highlightedItem,
				className,
			)}
			{...props}
		>
			{children ?? <ComboboxItemText />}
			<ComboboxItemIndicator className="absolute end-2 flex size-4 items-center justify-center">
				<CheckIcon aria-hidden />
			</ComboboxItemIndicator>
		</ComboboxItemPrimitive>
	);
}

/** The option's name, with what the search matched in bold. A long name wraps, so two names with the same start stay distinct. */
function ComboboxItemText({
	className,
	...props
}: Styled<React.ComponentProps<typeof ComboboxItemTextPrimitive>>) {
	return (
		<ComboboxItemTextPrimitive
			className={cn(
				"min-w-0 flex-1 wrap-anywhere [&_mark]:bg-transparent [&_mark]:font-semibold [&_mark]:text-inherit",
				className,
			)}
			{...props}
		/>
	);
}

/** Related options under a ComboboxGroupLabel. The group hides when none of its options match. */
function ComboboxGroup({
	className,
	...props
}: Styled<React.ComponentProps<typeof ComboboxGroupPrimitive>>) {
	return (
		<ComboboxGroupPrimitive
			className={cn("not-first:mt-1 not-has-[[role=option]:not([hidden])]:hidden", className)}
			{...props}
		/>
	);
}

/** Names the group. */
function ComboboxGroupLabel({
	className,
	...props
}: Styled<React.ComponentProps<typeof ComboboxGroupLabelPrimitive>>) {
	return (
		<ComboboxGroupLabelPrimitive
			className={cn("px-2 py-1.5 text-xs font-medium text-muted-foreground", className)}
			{...props}
		/>
	);
}

/** The message for a search that matches nothing. With server results, return null while they load or after they fail. */
function ComboboxEmpty({
	className,
	...props
}: Styled<React.ComponentProps<typeof ComboboxEmptyPrimitive>>) {
	return (
		<ComboboxEmptyPrimitive
			className={cn(
				"px-3 py-6 text-center text-sm wrap-anywhere text-muted-foreground empty:p-0",
				className,
			)}
			{...props}
		/>
	);
}

/** Put after ComboboxList to say that options load, that they failed, or how many there are. */
function ComboboxStatus({
	className,
	...props
}: Styled<React.ComponentProps<typeof ComboboxStatusPrimitive>>) {
	return (
		<ComboboxStatusPrimitive
			className={cn(
				"flex items-center gap-2 px-3 py-2 text-sm wrap-anywhere text-muted-foreground empty:p-0",
				className,
			)}
			{...props}
		/>
	);
}

export {
	Combobox,
	ComboboxChip,
	ComboboxChips,
	ComboboxChipsInput,
	ComboboxClear,
	ComboboxContent,
	ComboboxControl,
	ComboboxEmpty,
	ComboboxGroup,
	ComboboxGroupLabel,
	ComboboxInput,
	ComboboxItem,
	ComboboxItemText,
	ComboboxList,
	ComboboxStatus,
	ComboboxTrigger,
};

export { ComboboxValue } from "@ui-sdk/react/combobox";
