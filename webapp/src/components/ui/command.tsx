/* UI SDK handles filtering, highlighting, keyboard input and ARIA. CommandDialog owns the overlay.
 * Deliberate choices:
 * 1. `CommandItemText` marks the segments that the search matched, which cmdk cannot.
 * 2. `CommandShortcut` shows a key cap that the caller formats, such as `SIDEBAR_SHORTCUT_LABEL`. It
 *    registers nothing: an item's `shortcut` prop would run the command a second time beside the
 *    app's own listener for the same keys.
 * 3. `CommandDialog` opens and closes without animation (`motion="none"`): a palette is a tool the
 *    reader calls up many times a day, and it must be there at once.
 */
import {
	CommandEmpty as CommandEmptyPrimitive,
	CommandGroup as CommandGroupPrimitive,
	CommandGroupLabel as CommandGroupLabelPrimitive,
	CommandInput as CommandInputPrimitive,
	CommandItem as CommandItemPrimitive,
	CommandItemIcon as CommandItemIconPrimitive,
	CommandItemText as CommandItemTextPrimitive,
	CommandList as CommandListPrimitive,
	Command as CommandPrimitive,
	CommandSeparator as CommandSeparatorPrimitive,
	CommandStatus as CommandStatusPrimitive,
} from "@ui-sdk/react/command";
import { SearchIcon } from "lucide-react";
import type { ComponentProps, ReactNode } from "react";

import { cn } from "cn";

import {
	Dialog,
	DialogContent,
	DialogDescription,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";
import { highlightedItem } from "@/components/ui/part-class";

/** Only a string: UI SDK also takes a function of the part's state, which our parts do not. */
type Styled<P> = Omit<P, "className"> & { className?: string };

/**
 * **Use it** to find a page or run an action by name.
 * **Not for** choosing a form value. Use `Select`, with `SelectInput` for a long list.
 *
 * Give each action a unique value and a short verb or page name. CommandShortcut displays
 * keys that the application already handles. For remote results, pass `status` and use
 * CommandStatus to distinguish a request in progress or a failed search from no matches.
 *
 * [UI SDK](https://ui-sdk.dev/docs/react/components/command) · [ARIA pattern](https://www.w3.org/WAI/ARIA/apg/patterns/combobox/)
 */
function Command({ className, ...props }: Styled<ComponentProps<typeof CommandPrimitive>>) {
	return (
		<CommandPrimitive
			className={cn(
				"flex size-full flex-col overflow-hidden rounded-xl bg-popover text-popover-foreground",
				className,
			)}
			{...props}
		/>
	);
}

/**
 * The palette in a dialog. The title and the description name the dialog for a screen reader; the
 * search field is the visible heading.
 */
function CommandDialog({
	title,
	description,
	children,
	className,
	finalFocus,
	...props
}: Omit<ComponentProps<typeof Dialog>, "children"> & {
	title: string;
	description: string;
	children: ReactNode;
	className?: string;
	finalFocus?: ComponentProps<typeof DialogContent>["finalFocus"];
}) {
	return (
		<Dialog {...props}>
			<DialogContent
				showCloseButton={false}
				motion="none"
				finalFocus={finalFocus}
				className={cn("top-[15svh] translate-y-0 gap-0 overflow-hidden p-0 sm:max-w-xl", className)}
			>
				<DialogHeader className="sr-only">
					<DialogTitle>{title}</DialogTitle>
					<DialogDescription>{description}</DialogDescription>
				</DialogHeader>
				{children}
			</DialogContent>
		</Dialog>
	);
}

/** Filters commands and moves the highlight with the arrow keys. */
function CommandInput({
	className,
	...props
}: Styled<ComponentProps<typeof CommandInputPrimitive>>) {
	return (
		<div data-slot="command-input-wrapper" className="flex h-12 items-center gap-2 border-b px-3">
			<SearchIcon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
			<CommandInputPrimitive
				className={cn(
					"flex h-10 w-full min-w-0 rounded-md bg-transparent py-3 text-base outline-hidden placeholder:text-muted-foreground disabled:cursor-not-allowed disabled:opacity-50 md:text-sm",
					className,
				)}
				{...props}
			/>
		</div>
	);
}

/** Contains the matching commands and groups. */
function CommandList({ className, ...props }: Styled<ComponentProps<typeof CommandListPrimitive>>) {
	return (
		<CommandListPrimitive
			className={cn(
				"max-h-[min(24rem,60svh)] scroll-py-1 overflow-x-hidden overflow-y-auto overscroll-contain",
				className,
			)}
			{...props}
		/>
	);
}

/** Announce result counts, loading or failure without moving focus out of the search field. */
function CommandStatus({
	className,
	...props
}: Styled<ComponentProps<typeof CommandStatusPrimitive>>) {
	return (
		<CommandStatusPrimitive
			className={cn("px-3 py-2 text-sm text-muted-foreground empty:p-0", className)}
			{...props}
		/>
	);
}

/** Show a no-match message only after the search succeeds. */
function CommandEmpty({
	className,
	...props
}: Styled<ComponentProps<typeof CommandEmptyPrimitive>>) {
	return (
		<CommandEmptyPrimitive
			className={cn(
				// The live region stays in the tree, so a screen reader hears the message when it appears
				// (ARIA22); UI SDK renders the message only while nothing matches.
				"text-center text-sm text-muted-foreground data-empty:py-6",
				className,
			)}
			{...props}
		/>
	);
}

/** Collects related commands under one label. */
function CommandGroup({
	className,
	...props
}: Styled<ComponentProps<typeof CommandGroupPrimitive>>) {
	return (
		<CommandGroupPrimitive
			className={cn("overflow-hidden p-1 text-foreground", className)}
			{...props}
		/>
	);
}

/** Names the group of related commands. */
function CommandGroupLabel({
	className,
	...props
}: Styled<ComponentProps<typeof CommandGroupLabelPrimitive>>) {
	return (
		<CommandGroupLabelPrimitive
			className={cn("px-2 py-1.5 text-xs font-medium text-muted-foreground", className)}
			{...props}
		/>
	);
}

/** Divides groups visually. */
function CommandSeparator({
	className,
	...props
}: Styled<ComponentProps<typeof CommandSeparatorPrimitive>>) {
	return <CommandSeparatorPrimitive className={cn("-mx-1 h-px bg-border", className)} {...props} />;
}

/** An action with a unique value and a searchable label. */
function CommandItem({ className, ...props }: Styled<ComponentProps<typeof CommandItemPrimitive>>) {
	return (
		<CommandItemPrimitive
			className={cn(
				"relative flex cursor-default items-center gap-2 rounded-md px-2 py-1.5 text-sm outline-hidden select-none data-highlighted:bg-accent data-highlighted:text-accent-foreground data-disabled:pointer-events-none data-disabled:opacity-50 [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4 [&_svg:not([class*='text-'])]:text-muted-foreground",
				highlightedItem,
				className,
			)}
			{...props}
		/>
	);
}

/** Places an icon beside the command name. */
function CommandItemIcon({
	className,
	...props
}: Styled<ComponentProps<typeof CommandItemIconPrimitive>>) {
	return (
		<CommandItemIconPrimitive className={cn("flex shrink-0 items-center", className)} {...props} />
	);
}

/** The command's name, with what the search matched in bold. */
function CommandItemText({
	className,
	...props
}: Styled<ComponentProps<typeof CommandItemTextPrimitive>>) {
	return (
		<CommandItemTextPrimitive
			className={cn(
				"min-w-0 flex-1 truncate [&_mark]:bg-transparent [&_mark]:font-semibold [&_mark]:text-foreground",
				className,
			)}
			{...props}
		/>
	);
}

/** A key cap that names a shortcut the app already answers. It registers nothing. */
function CommandShortcut({ className, ...props }: ComponentProps<"kbd">) {
	return (
		<kbd
			data-slot="command-shortcut"
			className={cn("ms-auto font-sans text-xs tracking-wide text-muted-foreground", className)}
			{...props}
		/>
	);
}

export {
	Command,
	CommandDialog,
	CommandEmpty,
	CommandGroup,
	CommandGroupLabel,
	CommandInput,
	CommandItem,
	CommandItemIcon,
	CommandItemText,
	CommandList,
	CommandSeparator,
	CommandStatus,
	CommandShortcut,
};

export { createCommandController } from "@ui-sdk/react/command";
