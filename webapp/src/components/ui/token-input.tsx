import {
	type Token,
	TokenInputEditor as TokenInputEditorPrimitive,
	TokenInput as TokenInputPrimitive,
	type TokenInputProps,
	TokenInputToken as TokenInputTokenPrimitive,
	TokenInputTokenRemove,
	type TokenInputTokenState,
} from "@ui-sdk/react/token-input";
import {
	type TriggerDefinition,
	TriggerMenu,
	TriggerMenuContent,
	type TriggerMenuData,
	type TriggerMenuDataItem,
	TriggerMenuEmpty,
	TriggerMenuItem,
	TriggerMenuList,
	type TriggerMenuProps,
	TriggerMenuStatus,
} from "@ui-sdk/react/trigger-menu";
import { CircleAlertIcon, XIcon } from "lucide-react";
import type * as React from "react";

import { cn } from "cn";
import { highlightedItem } from "@/components/ui/part-class";
import { Spinner } from "@/components/ui/spinner";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

const tokenStatus = {
	pending: { words: "loading", icon: <Spinner /> },
	unresolved: { words: "not found", icon: <CircleAlertIcon aria-hidden /> },
};

const describeToken = ({ type, status }: Token) =>
	status === undefined ? type : `${type}, ${tokenStatus[status].words}`;

const renderTokenByDefault = () => <TokenInputToken />;

/**
 * Text with references in it. Each reference moves, copies and deletes as one piece, so a person cannot break it by editing inside it.
 *
 * **Use it** for a message or a prompt that names people, files or practices that the app must resolve.
 * **Not for** a set of choices from a list. Use Combobox with `multiple`. For plain text, use Textarea.
 *
 * The value is an array of strings and tokens. A token's `value` is the id for the app, and its `label` is what people read.
 * Give each reference another way in than typing, such as a TokenInputSuggestions list or a button that calls `controller.insert()`.
 *
 * Enter submits and Shift+Enter starts a line when the field has `onSubmit` or is in a form. For long text, set `submitShortcut="mod+enter"`.
 * Set `tokenDeletion="select"` when a reference is costly to add again: the first Backspace selects it, and the second removes it. Undo restores it.
 *
 * Do: set a token's `status` while it loads or when it no longer exists. Don't: remove such a token for the person.
 *
 * [UI SDK](https://ui-sdk.dev/docs/react/components/token-input)
 */
function TokenInput({
	renderToken = renderTokenByDefault,
	getTokenDescription = describeToken,
	...props
}: TokenInputProps) {
	return (
		<TokenInputPrimitive
			renderToken={renderToken}
			getTokenDescription={getTokenDescription}
			{...props}
		/>
	);
}

/** The editable text. It grows with its content, then scrolls. */
function TokenInputEditor({
	className,
	...props
}: Styled<React.ComponentProps<typeof TokenInputEditorPrimitive>>) {
	return (
		<TokenInputEditorPrimitive
			className={cn(
				"field-surface max-h-60 min-h-16 w-full min-w-0 cursor-text overflow-y-auto px-2.5 py-1 text-base leading-7 transition-colors outline-none focus-visible:border-ring focus-visible:ring-2 focus-visible:ring-focus-halo aria-invalid:border-destructive data-empty:before:pointer-events-none data-empty:before:text-muted-foreground data-empty:before:content-[attr(aria-placeholder)] md:text-sm md:leading-7 data-disabled:cursor-not-allowed data-disabled:bg-input/50 data-disabled:opacity-50 dark:data-disabled:bg-input/80",
				className,
			)}
			{...props}
		/>
	);
}

const tokenClass = ({ selected, pending, unresolved }: TokenInputTokenState) =>
	cn(
		"inline-flex h-6 max-w-full items-center gap-1 rounded-sm border border-transparent bg-secondary px-1.5 leading-5.5 font-medium whitespace-nowrap text-secondary-foreground [&_svg]:pointer-events-none [&_svg]:size-3.5 [&_svg]:shrink-0",
		pending && "text-muted-foreground",
		unresolved && "border-dashed border-warning bg-badge-warning text-warning",
		selected && "outline-2 outline-ring",
	);

/**
 * The look of one reference, for `renderToken`. A spinner replaces `icon` while the reference loads, and an alert icon when it is not found.
 * `removable` adds a remove control for a pointer. The keyboard uses Backspace or Delete.
 */
function TokenInputToken({
	icon,
	removable = false,
	className,
	...props
}: Omit<Styled<React.ComponentProps<typeof TokenInputTokenPrimitive>>, "children"> & {
	icon?: React.ReactNode;
	removable?: boolean;
}) {
	return (
		<TokenInputTokenPrimitive
			className={(state) =>
				cn(
					tokenClass(state),
					removable && "pe-0 data-readonly:pe-1.5 data-disabled:pe-1.5",
					className,
				)
			}
			{...props}
		>
			{({ token }) => (
				<>
					{token.status === undefined ? icon : tokenStatus[token.status].icon}
					<bdi className="self-baseline truncate">{token.label}</bdi>
					{removable && (
						<TokenInputTokenRemove className="-ms-1 flex size-6 shrink-0 cursor-default items-center justify-center rounded-sm hover:bg-foreground/10 data-readonly:hidden data-disabled:hidden">
							<XIcon aria-hidden />
						</TokenInputTokenRemove>
					)}
				</>
			)}
		</TokenInputTokenPrimitive>
	);
}

/** A reference that a trigger can suggest. `value` and `label` become those of the token. */
type TokenSuggestion = TriggerMenuDataItem;

type TokenTrigger = Omit<TriggerDefinition, "items"> & {
	/** Every suggestion, which typing filters, or a function that loads those for a query. */
	items:
		| TokenSuggestion[]
		| ((query: string, context: { signal: AbortSignal }) => Promise<TokenSuggestion[]>);
};

/**
 * Suggests references at the caret after a trigger such as `@`. Put it in TokenInput after the editor.
 * A trigger's `type` is the type of the token that it inserts.
 */
function TokenInputSuggestions({
	triggers,
	children,
	...props
}: Omit<TriggerMenuProps, "triggers" | "editor"> & { triggers: TokenTrigger[] }) {
	return (
		<TriggerMenu triggers={triggers} {...props}>
			<TriggerMenuContent
				sideOffset={4}
				className="isolate z-50 flex max-h-(--available-height) w-64 max-w-(--available-width) flex-col overflow-hidden rounded-lg bg-popover text-popover-foreground shadow-lg ring-1 ring-foreground/10 outline-none"
			>
				{children}
			</TriggerMenuContent>
		</TriggerMenu>
	);
}

const isSuggestion = (entry: TriggerMenuData<unknown>[number]): entry is TokenSuggestion =>
	typeof entry === "object" && "value" in entry && typeof entry.value === "string";

const suggestionLabel = ({ label }: TokenSuggestion) => label;

/** The listbox of suggestions. Its child is a function that returns the content of one suggestion. */
function TokenInputSuggestionList({
	className,
	children = suggestionLabel,
	...props
}: Omit<Styled<React.ComponentProps<typeof TriggerMenuList>>, "children"> & {
	children?: (suggestion: TokenSuggestion) => React.ReactNode;
}) {
	return (
		<TriggerMenuList
			className={cn(
				"max-h-72 min-h-0 scroll-py-1 overflow-x-hidden overflow-y-auto p-1 outline-none not-has-[[role=option]:not([hidden])]:p-0",
				className,
			)}
			{...props}
		>
			{({ items }) =>
				items.filter(isSuggestion).map((suggestion) => (
					<TriggerMenuItem
						key={suggestion.value}
						value={suggestion.value}
						label={suggestion.label}
						disabled={suggestion.disabled}
						className={cn(
							"flex cursor-default items-center gap-2 rounded-md px-2 py-1.5 text-sm wrap-anywhere outline-hidden select-none data-highlighted:bg-accent data-highlighted:text-accent-foreground data-disabled:pointer-events-none data-disabled:opacity-50 [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
							highlightedItem,
						)}
					>
						{children(suggestion)}
					</TriggerMenuItem>
				))
			}
		</TriggerMenuList>
	);
}

/** The message for a query that matches nothing. Without it, the list closes. */
function TokenInputSuggestionEmpty({
	className,
	...props
}: Styled<React.ComponentProps<typeof TriggerMenuEmpty>>) {
	return (
		<TriggerMenuEmpty
			className={cn("px-3 py-2 text-sm wrap-anywhere text-muted-foreground empty:p-0", className)}
			{...props}
		/>
	);
}

/** Put after the list when suggestions come from a server, in place of TokenInputSuggestionEmpty. It says that they load, that they failed, or how many match, also when none do. */
function TokenInputSuggestionStatus({
	className,
	...props
}: Styled<React.ComponentProps<typeof TriggerMenuStatus>>) {
	return (
		<>
			{/* UI SDK closes a list without items, also after a failure, unless it has an empty part. */}
			<TriggerMenuEmpty />
			<TriggerMenuStatus
				className={cn(
					"flex items-center gap-2 px-3 py-2 text-sm wrap-anywhere text-muted-foreground empty:p-0",
					className,
				)}
				{...props}
			/>
		</>
	);
}

export {
	TokenInput,
	TokenInputEditor,
	TokenInputSuggestionEmpty,
	TokenInputSuggestionList,
	TokenInputSuggestions,
	TokenInputSuggestionStatus,
	TokenInputToken,
	type TokenSuggestion,
	type TokenTrigger,
};

export {
	createTokenInputController,
	toLabel,
	type Token,
	type TokenInputValue,
	toText,
} from "@ui-sdk/react/token-input";
