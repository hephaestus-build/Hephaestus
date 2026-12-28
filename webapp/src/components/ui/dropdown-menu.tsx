import {
	MenuCheckboxItem,
	MenuContent,
	MenuGroup,
	MenuGroupLabel,
	MenuItem,
	MenuItemIndicator,
	Menu as MenuPrimitive,
	MenuRadioGroup,
	MenuRadioItem,
	MenuSeparator,
	MenuSub,
	MenuSubContent,
	MenuSubTrigger,
	MenuTrigger,
} from "@ui-sdk/react/menu";
import { CheckIcon, ChevronRightIcon } from "lucide-react";
import type * as React from "react";

import { cn } from "cn";

import { listCheck, listFrame, listLabel, listRow } from "@/components/ui/part-class";
import {
	InstantProvider,
	POPUP_MOTION,
	useInstant,
	useInstantOpenChange,
} from "@/components/ui/popup-motion";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

/**
 * **Use it** to offer actions for one subject, such as Rename or Duplicate.
 * **Not for** a value that a form submits. Use Select.
 *
 * Give the trigger an accessible name. Put each action on its item's `onSelect`.
 * The arrow keys move focus between items. Escape returns focus to the trigger.
 *
 * [APG menu button](https://www.w3.org/WAI/ARIA/apg/patterns/menu-button/) · [UI SDK](https://ui-sdk.dev/docs/react/components/menu)
 */
function DropdownMenu({
	onOpenChange,
	onOpenChangeComplete,
	...props
}: React.ComponentProps<typeof MenuPrimitive>) {
	const motion = useInstantOpenChange(onOpenChange, onOpenChangeComplete);
	return (
		<InstantProvider instant={motion.instant}>
			<MenuPrimitive
				onOpenChange={motion.onOpenChange}
				onOpenChangeComplete={motion.onOpenChangeComplete}
				{...props}
			/>
		</InstantProvider>
	);
}

/** Use `render` for a styled button. Give an icon-only trigger an accessible name. */
function DropdownMenuTrigger(props: React.ComponentProps<typeof MenuTrigger>) {
	return <MenuTrigger {...props} />;
}

/**
 * Capped to `--available-width`, so a wide menu reflows inside the viewport
 * (`overlay-reflow.stories.tsx`). It scales from its trigger in 150 ms (`webapp/DESIGN.md` § Motion).
 */
function DropdownMenuContent({
	align = "start",
	alignOffset = 0,
	side = "bottom",
	sideOffset = 4,
	className,
	...props
}: Styled<React.ComponentProps<typeof MenuContent>>) {
	return (
		<MenuContent
			data-instant={useInstant() ? "" : undefined}
			align={align}
			alignOffset={alignOffset}
			side={side}
			sideOffset={sideOffset}
			className={cn(
				listFrame,
				"min-w-32 origin-(--transform-origin) wrap-anywhere",
				POPUP_MOTION,
				className,
			)}
			{...props}
		/>
	);
}

/** Keep related commands together. Add a DropdownMenuLabel inside the group to name it. */
function DropdownMenuGroup(props: React.ComponentProps<typeof MenuGroup>) {
	return <MenuGroup {...props} />;
}

/** Label a group. Use `inset` to align the text with items that reserve space for icons. */
function DropdownMenuLabel({
	className,
	inset,
	...props
}: Styled<React.ComponentProps<typeof MenuGroupLabel>> & {
	inset?: boolean;
}) {
	return (
		<MenuGroupLabel
			data-inset={inset}
			className={cn(listLabel, "data-[inset]:ps-8", className)}
			{...props}
		/>
	);
}

/**
 * An item runs its action in `onSelect`, which UI SDK calls for a press, Enter and Space alike. It
 * sends a click on Enter or Space only for a link or a submenu trigger, so the wrapper takes no
 * `onClick`.
 */
function DropdownMenuItem({
	className,
	inset,
	variant = "default",
	...props
}: Omit<Styled<React.ComponentProps<typeof MenuItem>>, "onClick"> & {
	inset?: boolean;
	/** `quiet` is for what has to be there and is rarely read, such as legal links. */
	variant?: "default" | "destructive" | "quiet";
}) {
	return (
		<MenuItem
			data-inset={inset}
			data-variant={variant}
			className={cn(
				listRow,
				"group/dropdown-menu-item not-data-[variant=destructive]:data-highlighted:**:text-accent-foreground data-[inset]:ps-8 data-[variant=destructive]:text-destructive data-[variant=destructive]:data-highlighted:bg-destructive/10 dark:data-[variant=destructive]:data-highlighted:bg-destructive/20 data-[variant=destructive]:*:[svg]:text-destructive",
				variant === "quiet" && "min-h-7 gap-1 px-1.5 text-xs text-muted-foreground",
				className,
			)}
			{...props}
		/>
	);
}

/** Nest a trigger and its submenu inside the parent menu content. */
function DropdownMenuSub(props: React.ComponentProps<typeof MenuSub>) {
	return <MenuSub {...props} />;
}

/** Name the branch with a short label. The chevron follows the reading direction. */
function DropdownMenuSubTrigger({
	className,
	inset,
	children,
	...props
}: Styled<React.ComponentProps<typeof MenuSubTrigger>> & {
	inset?: boolean;
	children?: React.ReactNode;
}) {
	return (
		<MenuSubTrigger
			data-inset={inset}
			className={cn(
				listRow,
				"data-highlighted:**:text-accent-foreground data-[inset]:ps-8 data-open:bg-accent data-open:text-accent-foreground",
				className,
			)}
			{...props}
		>
			{children}
			<ChevronRightIcon aria-hidden className="ms-auto text-muted-foreground rtl:rotate-180" />
		</MenuSubTrigger>
	);
}

/** A submenu opens at once, with no animation (`webapp/DESIGN.md` § Motion). */
function DropdownMenuSubContent({
	align = "start",
	alignOffset = -3,
	side,
	sideOffset = 0,
	className,
	...props
}: Styled<React.ComponentProps<typeof MenuSubContent>>) {
	return (
		<MenuSubContent
			className={cn(listFrame, "w-auto min-w-24 wrap-anywhere", className)}
			align={align}
			alignOffset={alignOffset}
			side={side}
			sideOffset={sideOffset}
			{...props}
		/>
	);
}

/** Toggle an independent option. Use radio items for mutually exclusive choices. */
function DropdownMenuCheckboxItem({
	className,
	children,
	...props
}: Styled<React.ComponentProps<typeof MenuCheckboxItem>> & { children?: React.ReactNode }) {
	return (
		<MenuCheckboxItem
			className={cn(listRow, "pe-8 data-highlighted:**:text-accent-foreground", className)}
			{...props}
		>
			<span className={listCheck}>
				<MenuItemIndicator>
					<CheckIcon />
				</MenuItemIndicator>
			</span>
			{children}
		</MenuCheckboxItem>
	);
}

/** Radio choices stay open by default. Call `details.cancel()` to keep the previous choice. */
function DropdownMenuRadioGroup<Value extends string>(
	props: React.ComponentProps<typeof MenuRadioGroup<Value>>,
) {
	return <MenuRadioGroup<Value> {...props} />;
}

/** Give each choice a unique value within its DropdownMenuRadioGroup. */
function DropdownMenuRadioItem({
	className,
	children,
	...props
}: Styled<React.ComponentProps<typeof MenuRadioItem>> & { children?: React.ReactNode }) {
	return (
		<MenuRadioItem
			className={cn(listRow, "pe-8 data-highlighted:**:text-accent-foreground", className)}
			{...props}
		>
			<span className={listCheck}>
				<MenuItemIndicator>
					<CheckIcon />
				</MenuItemIndicator>
			</span>
			{children}
		</MenuRadioItem>
	);
}

/** Separate sets of commands. Use a group label to explain what they do. */
function DropdownMenuSeparator({
	className,
	...props
}: Styled<React.ComponentProps<typeof MenuSeparator>>) {
	return <MenuSeparator className={cn("mx-2 my-1.5 h-px bg-border", className)} {...props} />;
}

/** Show a shortcut hint. Register the actual shortcut in the owning view. */
function DropdownMenuShortcut({ className, ...props }: React.ComponentProps<"span">) {
	return (
		<span
			data-slot="dropdown-menu-shortcut"
			className={cn("ms-auto text-xs text-muted-foreground", className)}
			{...props}
		/>
	);
}

export {
	DropdownMenu,
	DropdownMenuCheckboxItem,
	DropdownMenuContent,
	DropdownMenuGroup,
	DropdownMenuItem,
	DropdownMenuLabel,
	DropdownMenuRadioGroup,
	DropdownMenuRadioItem,
	DropdownMenuSeparator,
	DropdownMenuShortcut,
	DropdownMenuSub,
	DropdownMenuSubContent,
	DropdownMenuSubTrigger,
	DropdownMenuTrigger,
};
