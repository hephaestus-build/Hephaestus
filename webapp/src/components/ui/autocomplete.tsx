import {
	AutocompleteClear as AutocompleteClearPrimitive,
	AutocompleteContent as AutocompleteContentPrimitive,
	AutocompleteEmpty as AutocompleteEmptyPrimitive,
	AutocompleteGroup as AutocompleteGroupPrimitive,
	AutocompleteGroupLabel as AutocompleteGroupLabelPrimitive,
	AutocompleteInput as AutocompleteInputPrimitive,
	AutocompleteItem as AutocompleteItemPrimitive,
	AutocompleteItemText as AutocompleteItemTextPrimitive,
	AutocompleteList as AutocompleteListPrimitive,
	Autocomplete as AutocompletePrimitive,
	type AutocompleteProps,
	AutocompleteStatus as AutocompleteStatusPrimitive,
} from "@ui-sdk/react/autocomplete";
import { XIcon } from "lucide-react";
import type * as React from "react";

import { cn } from "cn";
import type { AccessibleNameProps } from "@/components/ui/accessible-name";
import { buttonVariants } from "@/components/ui/button";
import { entryControl } from "@/components/ui/part-class";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

/**
 * A text field that suggests ways to finish the text. The value is the text, whether or not a suggestion matches it.
 *
 * **Use it** when any text is valid and common answers save typing, such as a search, a branch name or a label.
 * **Not for** a value that must come from the list. Use Combobox. For text with nothing useful to suggest, use Input.
 *
 * Choosing a suggestion fills in its text. Typing on, Escape and leaving the field all keep the text as typed.
 * Leave `autoHighlight` off, so that Enter submits the typed text and not a suggestion that the person did not choose.
 * Set `openOnFocus` only for a short list, such as recent searches.
 *
 * Put AutocompleteEmpty after the list so a search with no matches explains what happens to the text.
 * For suggestions from a server, set `status` and `filter={false}`, and render AutocompleteStatus. A failure must not stop the person from typing.
 *
 * Do: say in the description that other text is fine. Don't: show an error only because no suggestion matches.
 *
 * [APG combobox](https://www.w3.org/WAI/ARIA/apg/patterns/combobox/) · [UI SDK](https://ui-sdk.dev/docs/react/components/autocomplete)
 */
function Autocomplete(props: AutocompleteProps) {
	return <AutocompletePrimitive {...props} />;
}

/** Lays AutocompleteClear over the end of the field. The field comes first inside it. */
function AutocompleteControl({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="autocomplete-control"
			className={cn(
				"grid w-full min-w-0 grid-cols-[minmax(0,1fr)_auto] items-center *:first:col-span-full *:first:row-start-1 has-data-[slot=autocomplete-clear]:*:first:pe-8",
				className,
			)}
			{...props}
		/>
	);
}

/** The text field. It takes the `name`, `disabled` and `required` of its Autocomplete. */
function AutocompleteInput({
	className,
	variant = "default",
	...props
}: Styled<React.ComponentProps<typeof AutocompleteInputPrimitive>> & {
	/** `grouped` inside an InputGroup, which draws the frame and the focus ring. */
	variant?: "default" | "grouped";
}) {
	return (
		<AutocompleteInputPrimitive
			className={cn(
				entryControl,
				"h-9 py-1 text-ellipsis",
				variant === "grouped" &&
					"h-full flex-1 rounded-none border-0 bg-transparent shadow-none focus-visible:ring-0 dark:bg-transparent [&::-webkit-search-cancel-button]:appearance-none",
				className,
			)}
			{...props}
		/>
	);
}

/** Empties the field with a pointer and keeps focus in it. Shown while there is text. Tab skips it: a keyboard deletes the text in the field. */
function AutocompleteClear({
	className,
	children,
	...props
}: Omit<
	Styled<React.ComponentProps<typeof AutocompleteClearPrimitive>>,
	"aria-label" | "aria-labelledby"
> &
	AccessibleNameProps) {
	return (
		<AutocompleteClearPrimitive
			className={cn(
				buttonVariants({ variant: "quiet", size: "icon-xs" }),
				"col-start-2 row-start-1 me-1.5",
				className,
			)}
			{...props}
		>
			{children ?? <XIcon aria-hidden className="size-3.5" />}
		</AutocompleteClearPrimitive>
	);
}

/** The popup under the field. It opens at once, as wide as the field, and only AutocompleteList scrolls in it. */
function AutocompleteContent({
	className,
	sideOffset = 4,
	...props
}: Styled<React.ComponentProps<typeof AutocompleteContentPrimitive>>) {
	return (
		<AutocompleteContentPrimitive
			sideOffset={sideOffset}
			className={cn(
				"isolate z-50 flex max-h-(--available-height) w-(--anchor-width) max-w-(--available-width) min-w-36 flex-col overflow-hidden rounded-lg bg-popover text-popover-foreground shadow-lg ring-1 ring-foreground/10 outline-none",
				className,
			)}
			{...props}
		/>
	);
}

/** The listbox. Its children are AutocompleteItem parts. UI SDK hides those that the text does not match. */
function AutocompleteList({
	className,
	...props
}: Styled<React.ComponentProps<typeof AutocompleteListPrimitive>> & { children: React.ReactNode }) {
	return (
		<AutocompleteListPrimitive
			className={cn(
				"max-h-72 min-h-0 scroll-py-1 overflow-x-hidden overflow-y-auto p-1 outline-none not-has-[[role=option]:not([hidden])]:p-0",
				className,
			)}
			{...props}
		/>
	);
}

/**
 * A suggestion. `value` is the text that it puts in the field, and its content. The active one has a
 * fill and no outline: focus stays in the field, which has the ring.
 * Add children, with an AutocompleteItemText among them, for an icon or a detail.
 */
function AutocompleteItem({
	className,
	children,
	...props
}: Omit<Styled<React.ComponentProps<typeof AutocompleteItemPrimitive>>, "children"> & {
	children?: React.ReactNode;
}) {
	return (
		<AutocompleteItemPrimitive
			className={cn(
				"flex cursor-default items-center gap-2 rounded-md px-2 py-1.5 text-sm outline-hidden select-none data-highlighted:bg-accent data-highlighted:text-accent-foreground data-disabled:pointer-events-none data-disabled:opacity-50 [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
				className,
			)}
			{...props}
		>
			{children ?? <AutocompleteItemText />}
		</AutocompleteItemPrimitive>
	);
}

/** The suggestion's text. The part that the person has not typed is in bold, because that is what differs between suggestions. */
function AutocompleteItemText({
	className,
	...props
}: Styled<React.ComponentProps<typeof AutocompleteItemTextPrimitive>>) {
	return (
		<AutocompleteItemTextPrimitive
			className={cn(
				"min-w-0 flex-1 wrap-anywhere has-[mark]:font-semibold [&_mark]:bg-transparent [&_mark]:font-normal [&_mark]:text-inherit",
				className,
			)}
			{...props}
		/>
	);
}

/** Related suggestions under an AutocompleteGroupLabel. The group hides when none of them match. */
function AutocompleteGroup({
	className,
	...props
}: Styled<React.ComponentProps<typeof AutocompleteGroupPrimitive>>) {
	return (
		<AutocompleteGroupPrimitive
			className={cn("not-first:mt-1 not-has-[[role=option]:not([hidden])]:hidden", className)}
			{...props}
		/>
	);
}

/** Names the group. */
function AutocompleteGroupLabel({
	className,
	...props
}: Styled<React.ComponentProps<typeof AutocompleteGroupLabelPrimitive>>) {
	return (
		<AutocompleteGroupLabelPrimitive
			className={cn("px-2 py-1.5 text-xs font-medium text-muted-foreground", className)}
			{...props}
		/>
	);
}

/** Place after the list to explain that unmatched text is valid. The SDK keeps the popup open while typing. */
function AutocompleteEmpty({
	className,
	...props
}: Styled<React.ComponentProps<typeof AutocompleteEmptyPrimitive>>) {
	return (
		<AutocompleteEmptyPrimitive
			className={cn("px-3 py-2 text-sm wrap-anywhere text-muted-foreground empty:p-0", className)}
			{...props}
		/>
	);
}

/** Put after AutocompleteList to say that suggestions load, that they failed, or how many there are. */
function AutocompleteStatus({
	className,
	...props
}: Styled<React.ComponentProps<typeof AutocompleteStatusPrimitive>>) {
	return (
		<AutocompleteStatusPrimitive
			className={cn(
				"flex items-center gap-2 px-3 py-2 text-sm wrap-anywhere text-muted-foreground empty:p-0",
				className,
			)}
			{...props}
		/>
	);
}

export {
	Autocomplete,
	AutocompleteClear,
	AutocompleteContent,
	AutocompleteControl,
	AutocompleteEmpty,
	AutocompleteGroup,
	AutocompleteGroupLabel,
	AutocompleteInput,
	AutocompleteItem,
	AutocompleteItemText,
	AutocompleteList,
	AutocompleteStatus,
};
