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

import { highlightedItem } from "@/components/ui/part-class";
import {
	InstantProvider,
	POPUP_MOTION,
	useInstant,
	useInstantOpenChange,
} from "@/components/ui/popup-motion";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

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
				"z-50 max-h-(--available-height) max-w-(--available-width) min-w-32 origin-(--transform-origin) overflow-x-hidden overflow-y-auto rounded-lg bg-popover p-1 text-popover-foreground shadow-raised ring-1 ring-foreground/10 outline-none",
				POPUP_MOTION,
				className,
			)}
			{...props}
		/>
	);
}

function DropdownMenuGroup(props: React.ComponentProps<typeof MenuGroup>) {
	return <MenuGroup {...props} />;
}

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
			className={cn(
				"px-1.5 py-1 text-xs font-medium text-muted-foreground data-[inset]:pl-8",
				className,
			)}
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
	variant?: "default" | "destructive";
}) {
	return (
		<MenuItem
			data-inset={inset}
			data-variant={variant}
			className={cn(
				"group/dropdown-menu-item relative flex cursor-default items-center gap-1.5 rounded-md px-1.5 py-1 text-sm outline-hidden select-none focus:bg-accent focus:text-accent-foreground not-data-[variant=destructive]:focus:**:text-accent-foreground data-highlighted:bg-accent data-highlighted:text-accent-foreground data-[inset]:pl-8 data-[variant=destructive]:text-destructive data-[variant=destructive]:focus:bg-destructive/10 data-[variant=destructive]:focus:text-destructive dark:data-[variant=destructive]:focus:bg-destructive/20 data-disabled:pointer-events-none data-disabled:opacity-50 [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4 data-[variant=destructive]:*:[svg]:text-destructive",
				highlightedItem,
				className,
			)}
			{...props}
		/>
	);
}

function DropdownMenuSub(props: React.ComponentProps<typeof MenuSub>) {
	return <MenuSub {...props} />;
}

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
				"flex cursor-default items-center gap-1.5 rounded-md px-1.5 py-1 text-sm outline-hidden select-none focus:bg-accent focus:text-accent-foreground not-data-[variant=destructive]:focus:**:text-accent-foreground data-highlighted:bg-accent data-highlighted:text-accent-foreground data-[inset]:pl-8 data-open:bg-accent data-open:text-accent-foreground [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
				highlightedItem,
				className,
			)}
			{...props}
		>
			{children}
			<ChevronRightIcon className="ml-auto" />
		</MenuSubTrigger>
	);
}

/** A submenu opens at once, with no animation (`webapp/DESIGN.md` § Motion). */
function DropdownMenuSubContent({
	align = "start",
	alignOffset = -3,
	side = "right",
	sideOffset = 0,
	className,
	...props
}: Styled<React.ComponentProps<typeof MenuSubContent>>) {
	return (
		<MenuSubContent
			className={cn(
				"z-50 max-h-(--available-height) w-auto min-w-[96px] overflow-y-auto rounded-md bg-popover p-1 text-popover-foreground shadow-raised ring-1 ring-foreground/10 outline-none",
				className,
			)}
			align={align}
			alignOffset={alignOffset}
			side={side}
			sideOffset={sideOffset}
			{...props}
		/>
	);
}

function DropdownMenuCheckboxItem({
	className,
	children,
	...props
}: Styled<React.ComponentProps<typeof MenuCheckboxItem>> & { children?: React.ReactNode }) {
	return (
		<MenuCheckboxItem
			className={cn(
				"relative flex cursor-default items-center gap-1.5 rounded-md py-1 pr-8 pl-1.5 text-sm outline-hidden select-none focus:bg-accent focus:text-accent-foreground focus:**:text-accent-foreground data-highlighted:bg-accent data-highlighted:text-accent-foreground data-[disabled]:pointer-events-none data-[disabled]:opacity-50 [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
				highlightedItem,
				className,
			)}
			{...props}
		>
			<span className="pointer-events-none absolute right-2 flex items-center justify-center">
				<MenuItemIndicator>
					<CheckIcon />
				</MenuItemIndicator>
			</span>
			{children}
		</MenuCheckboxItem>
	);
}

/** The parameter carries the items' type to `onValueChange`; a press always selects a value. */
function DropdownMenuRadioGroup<Value extends string>({
	value,
	defaultValue,
	onValueChange,
	...props
}: Omit<React.ComponentProps<typeof MenuRadioGroup>, "value" | "defaultValue" | "onValueChange"> & {
	value?: Value;
	defaultValue?: Value;
	onValueChange?: (value: Value) => void;
}) {
	return (
		<MenuRadioGroup<Value>
			value={value}
			defaultValue={defaultValue}
			onValueChange={(next) => onValueChange?.(next)}
			{...props}
		/>
	);
}

function DropdownMenuRadioItem({
	className,
	children,
	...props
}: Styled<React.ComponentProps<typeof MenuRadioItem>> & { children?: React.ReactNode }) {
	return (
		<MenuRadioItem
			className={cn(
				"relative flex cursor-default items-center gap-1.5 rounded-md py-1 pr-8 pl-1.5 text-sm outline-hidden select-none focus:bg-accent focus:text-accent-foreground focus:**:text-accent-foreground data-highlighted:bg-accent data-highlighted:text-accent-foreground data-[disabled]:pointer-events-none data-[disabled]:opacity-50 [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
				highlightedItem,
				className,
			)}
			{...props}
		>
			<span className="pointer-events-none absolute right-2 flex items-center justify-center">
				<MenuItemIndicator>
					<CheckIcon />
				</MenuItemIndicator>
			</span>
			{children}
		</MenuRadioItem>
	);
}

function DropdownMenuSeparator({
	className,
	...props
}: Styled<React.ComponentProps<typeof MenuSeparator>>) {
	return <MenuSeparator className={cn("-mx-1 my-1 h-px bg-border", className)} {...props} />;
}

function DropdownMenuShortcut({ className, ...props }: React.ComponentProps<"span">) {
	return (
		<span
			data-slot="dropdown-menu-shortcut"
			className={cn(
				"ml-auto text-xs tracking-widest text-muted-foreground group-focus/dropdown-menu-item:text-accent-foreground",
				className,
			)}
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
