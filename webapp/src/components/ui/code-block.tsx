import { cva, type VariantProps } from "class-variance-authority";
import { cn } from "cn";
import type * as React from "react";

const codeBlockVariants = cva(
	"group/code-block relative flex w-full min-w-0 flex-col overflow-hidden rounded-lg border bg-code text-sm text-foreground [--code-inset:--spacing(3)] has-[>[data-slot=code-block-content]:focus-visible]:ring-3 has-[>[data-slot=code-block-content]:focus-visible]:ring-focus-halo data-[size=sm]:text-xs data-[size=sm]:[--code-inset:--spacing(2.5)]",
	{
		variants: {
			variant: {
				default: "border-input has-[>[data-slot=code-block-content]:focus-visible]:border-ring",
				destructive: "border-destructive/30 dark:border-destructive/40",
			},
		},
		defaultVariants: {
			variant: "default",
		},
	},
);

/**
 * **Use it** for a passage of source code, a diff or diagnostic output.
 * **Not for** editing text. Use Textarea. Use inline code for one identifier.
 *
 * Show the file path in the header. Wrap logs at narrow widths. Keep horizontal scrolling when
 * line breaks matter. Give CopyButton the original text without line numbers.
 */
function CodeBlock({
	className,
	variant = "default",
	size = "default",
	...props
}: React.ComponentProps<"div"> &
	VariantProps<typeof codeBlockVariants> & { size?: "default" | "sm" }) {
	return (
		<div
			data-slot="code-block"
			data-variant={variant}
			data-size={size}
			className={cn(codeBlockVariants({ variant }), className)}
			{...props}
		/>
	);
}

/** A bar that keeps the source path and its actions above the scrollable text. */
function CodeBlockHeader({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="code-block-header"
			className={cn(
				"flex min-h-10 min-w-0 shrink-0 items-center gap-2 border-b border-input bg-code-header px-(--code-inset) py-2 text-muted-foreground group-data-[size=sm]/code-block:min-h-8 group-data-[size=sm]/code-block:py-1.5 group-data-[variant=destructive]/code-block:border-destructive/20 group-data-[variant=destructive]/code-block:bg-badge-destructive group-data-[variant=destructive]/code-block:text-destructive last:border-b-0 *:has-[>[data-slot=code-block-title]]:min-w-0 [[data-slot=code-block-content]+&]:border-t",
				className,
			)}
			{...props}
		/>
	);
}

/** The file path or other source identifier. */
function CodeBlockTitle({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="code-block-title"
			className={cn(
				"min-w-0 truncate font-sans text-sm font-medium text-foreground group-data-[size=sm]/code-block:text-xs group-data-[variant=destructive]/code-block:text-destructive [&_svg]:pointer-events-none [&_svg]:inline-block [&_svg]:align-middle [&_svg:not([class*='size-'])]:size-3.5 *:[svg]:me-1.5",
				className,
			)}
			{...props}
		/>
	);
}

/** Place actions in the header to keep them visible, or directly in the block for hover and focus. */
function CodeBlockActions({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="code-block-actions"
			className={cn(
				"-my-1 ms-auto -me-1.5 flex shrink-0 items-center gap-1 [[data-slot=code-block]>&]:absolute [[data-slot=code-block]>&]:end-2 [[data-slot=code-block]>&]:top-2 [[data-slot=code-block]>&]:z-10 [[data-slot=code-block]>&]:m-0 [[data-slot=code-block]>&]:opacity-0 [[data-slot=code-block]>&]:transition-opacity [[data-slot=code-block]>&]:group-focus-within/code-block:opacity-100 [[data-slot=code-block]>&]:group-hover/code-block:opacity-100 group-data-[size=sm]/code-block:[[data-slot=code-block]>&]:end-1.5 group-data-[size=sm]/code-block:[[data-slot=code-block]>&]:top-1.5 [[data-slot=code-block]>&]:no-hover:opacity-100 [[data-slot=code-block]>&]:*:[button]:bg-background [[data-slot=code-block]>&]:*:[button]:ring-1 [[data-slot=code-block]>&]:*:[button]:ring-foreground/10",
				className,
			)}
			{...props}
		/>
	);
}

/** Preserves line breaks and keeps source code left to right inside any surrounding text. */
function CodeBlockContent({
	className,
	children,
	style,
	wrap = false,
	lineNumbers = false,
	startLine = 1,
	...props
}: React.ComponentProps<"pre"> & {
	/** Break long lines within the available width. */
	wrap?: boolean;
	/** Number each line of a string, or each explicit CodeBlockLine. */
	lineNumbers?: boolean;
	/** The first line number when the block quotes part of a larger file. */
	startLine?: number;
}) {
	return (
		<pre
			data-slot="code-block-content"
			data-wrap={wrap || undefined}
			data-numbered={lineNumbers || undefined}
			dir="ltr"
			// oxlint-disable-next-line jsx-a11y/no-noninteractive-tabindex -- A scrollable region has to be keyboard-reachable; axe's `scrollable-region-focusable` fails without it.
			tabIndex={0}
			// oxlint-disable-next-line shadcn/no-inline-styles -- The counter starts at the caller's `startLine`, a runtime number.
			style={{ counterReset: `line ${startLine - 1}`, ...style }}
			className={cn(
				"min-h-0 min-w-0 scroll-fade-x scrollbar-thin overflow-auto p-(--code-inset) text-start font-mono leading-relaxed outline-hidden data-wrap:scroll-fade-y data-wrap:wrap-anywhere data-wrap:whitespace-pre-wrap",
				className,
			)}
			{...props}
		>
			<code
				data-slot="code-block-code"
				className="grid min-h-lh min-w-max content-start in-data-numbered:grid-cols-[auto_1fr] in-data-wrap:min-w-0"
			>
				{lineNumbers && typeof children === "string"
					? children
							.replace(/\n$/u, "")
							.split("\n")
							.map((line, index) => <CodeBlockLine key={index}>{line}</CodeBlockLine>)
					: children}
			</code>
		</pre>
	);
}

const codeBlockLineVariants = cva(
	"relative -mx-(--code-inset) block min-h-lh px-(--code-inset) before:min-w-6 before:text-end before:text-muted-foreground before:tabular-nums after:absolute after:start-(--code-inset) after:top-0 after:select-none in-data-numbered:col-span-2 in-data-numbered:grid in-data-numbered:grid-cols-subgrid in-data-numbered:gap-x-3 in-data-numbered:[counter-increment:line] in-data-numbered:before:content-[counter(line)] in-data-numbered:before:select-none in-[[data-slot=code-block-content]:has([data-variant=added],[data-variant=removed])]:ps-7 in-data-numbered:supports-[content:counter(line)_/_'']:before:content-[counter(line)_/_'']",
	{
		variants: {
			variant: {
				default: "",
				added: "bg-success/10 after:text-success after:content-['+']",
				removed: "bg-destructive/10 after:text-destructive after:content-['−']",
				highlighted: "bg-marked/50 after:inset-y-0 after:start-0 after:w-0.5 after:bg-brand",
			},
		},
		defaultVariants: {
			variant: "default",
		},
	},
);

/**
 * One line of a diff or a passage. Added and removed lines carry a sign and the highlighted line
 * carries an edge, so color is never the only mark.
 */
function CodeBlockLine({
	className,
	variant = "default",
	children,
	...props
}: React.ComponentProps<"span"> & VariantProps<typeof codeBlockLineVariants>) {
	// An empty line holds a newline so copying a selection keeps blank lines.
	const empty =
		children === undefined ||
		children === null ||
		children === "" ||
		(Array.isArray(children) && children.length === 0);

	return (
		<span
			data-slot="code-block-line"
			data-variant={variant}
			className={cn(codeBlockLineVariants({ variant }), className)}
			{...props}
		>
			<span data-slot="code-block-line-content" className="min-w-0">
				{empty ? "\n" : children}
			</span>
		</span>
	);
}

/** Shows the origin of a passage or a reason for omitting it. */
function CodeBlockFooter({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="code-block-footer"
			className={cn(
				"flex min-w-0 shrink-0 items-center gap-2 px-(--code-inset) py-2 text-muted-foreground [[data-slot=code-block-content]+&]:border-t [[data-slot=code-block-content]+&]:border-input",
				className,
			)}
			{...props}
		/>
	);
}

export {
	CodeBlock,
	CodeBlockHeader,
	CodeBlockTitle,
	CodeBlockActions,
	CodeBlockContent,
	CodeBlockLine,
	CodeBlockFooter,
};
