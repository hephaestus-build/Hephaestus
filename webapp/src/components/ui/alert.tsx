import { cva, type VariantProps } from "class-variance-authority";
import { createContext, use } from "react";
import type * as React from "react";

import { cn } from "cn";

const alertVariants = cva(
	"group/alert @container/alert grid w-full min-w-0 grid-cols-1 gap-x-2.5 gap-y-0.5 rounded-lg border bg-card px-4 py-3 text-start text-sm wrap-anywhere has-[>svg]:grid-cols-[auto_minmax(0,1fr)] *:[svg]:row-start-1 *:[svg]:mt-0.5 *:[svg]:text-current *:[svg:not([class*='size-'])]:size-4",
	{
		variants: {
			variant: {
				default: "text-card-foreground",
				destructive: "text-destructive",
				success: "text-success",
				warning: "text-warning",
			},
		},
		defaultVariants: {
			variant: "default",
		},
	},
);

/** True inside an `AlertRegion`, whose own role announces the alert: a live region in a live region is read twice. */
const InRegion = createContext(false);

/**
 * A live region that is in the page before its message. A screen reader announces text that arrives
 * in a region it already knows, and can miss a region that mounts together with its text. Render the
 * message, usually an `Alert`, conditionally inside it. Empty, it takes no space.
 */
function AlertRegion({
	priority = "polite",
	className,
	...props
}: React.ComponentProps<"div"> & { priority?: "polite" | "assertive" }) {
	return (
		<InRegion value>
			<div
				data-slot="alert-region"
				role={priority === "assertive" ? "alert" : "status"}
				className={cn("empty:sr-only", className)}
				{...props}
			/>
		</InRegion>
	);
}

/**
 * **Use it** to explain a change, warning or failure where the reader can act on it.
 * **Not for** a decision that blocks work. Use AlertDialog.
 *
 * Use a title for the outcome and a description for what to do next. Put one recovery action in AlertAction.
 * A destructive alert interrupts by default. Use `urgent={false}` for a static warning in that tone.
 * Mount AlertRegion before the message arrives to announce a change once.
 *
 * [APG alert](https://www.w3.org/WAI/ARIA/apg/patterns/alert/)
 */
function Alert({
	className,
	variant = "default",
	urgent,
	...props
}: React.ComponentProps<"div"> &
	VariantProps<typeof alertVariants> & {
		/** Announce a new failure immediately. Inside AlertRegion the region sets the priority. */
		urgent?: boolean;
	}) {
	const inRegion = use(InRegion);
	return (
		<div
			data-slot="alert"
			data-variant={variant}
			role={(urgent ?? variant === "destructive") && !inRegion ? "alert" : undefined}
			className={cn(alertVariants({ variant }), className)}
			{...props}
		/>
	);
}

/** State the outcome in one line. The tone alone cannot convey it. */
function AlertTitle({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="alert-title"
			className={cn(
				"min-w-0 font-medium group-has-[>svg]/alert:col-start-2 [&_a]:underline [&_a]:underline-offset-3 [&_a]:hover:text-foreground",
				className,
			)}
			{...props}
		/>
	);
}

/** Explain the cause and practical next step. */
function AlertDescription({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="alert-description"
			className={cn(
				"min-w-0 text-pretty group-has-[>[data-slot=alert-title]]/alert:text-muted-foreground group-has-[>svg]/alert:col-start-2 [&_a]:underline [&_a]:underline-offset-3 [&_a]:hover:text-foreground [&_p:not(:last-child)]:mb-2",
				className,
			)}
			{...props}
		/>
	);
}

/** A recovery action beside the text, or below it in a narrow container. */
function AlertAction({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="alert-action"
			className={cn(
				"mt-1.5 min-w-0 justify-self-start text-foreground group-has-[>svg]/alert:col-start-2 @md/alert:col-start-2 @md/alert:row-span-2 @md/alert:row-start-1 @md/alert:ms-1.5 @md/alert:mt-0 @md/alert:max-w-[38cqi] @md/alert:self-center @md/alert:group-has-[>svg]/alert:col-start-3",
				className,
			)}
			{...props}
		/>
	);
}

export { Alert, AlertAction, AlertDescription, AlertRegion, AlertTitle };
