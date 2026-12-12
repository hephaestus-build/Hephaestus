import { cva, type VariantProps } from "class-variance-authority";
import { createContext, use } from "react";
import type * as React from "react";

import { cn } from "cn";

const alertVariants = cva(
	"group/alert relative grid w-full gap-0.5 rounded-lg border px-2.5 py-2 text-left text-sm has-data-[slot=alert-action]:relative has-[>svg]:grid-cols-[auto_1fr] has-[>svg]:gap-x-2 sm:has-data-[slot=alert-action]:pr-20 *:[svg]:row-span-2 *:[svg]:translate-y-0.5 *:[svg]:text-current *:[svg:not([class*='size-'])]:size-4",
	{
		variants: {
			variant: {
				default: "bg-card text-card-foreground",
				destructive:
					"bg-card text-destructive *:data-[slot=alert-description]:text-destructive/90 *:[svg]:text-current",
				success:
					"bg-card text-success *:data-[slot=alert-description]:text-success/90 *:[svg]:text-current",
				warning:
					"bg-card text-warning *:data-[slot=alert-description]:text-warning/90 *:[svg]:text-current",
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
 * An urgent alert interrupts as `role="alert"`: by default a destructive one, and any alert that
 * reports a failed request, whatever its tone. Any other alert is part of the page and has no role.
 * To announce one, render it in an `AlertRegion`, which then speaks for every alert inside it.
 */
function Alert({
	className,
	variant,
	urgent,
	...props
}: React.ComponentProps<"div"> & VariantProps<typeof alertVariants> & { urgent?: boolean }) {
	const inRegion = use(InRegion);
	return (
		<div
			data-slot="alert"
			role={(urgent ?? variant === "destructive") && !inRegion ? "alert" : undefined}
			className={cn(alertVariants({ variant }), className)}
			{...props}
		/>
	);
}

function AlertTitle({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="alert-title"
			className={cn(
				"font-medium group-has-[>svg]/alert:col-start-2 [&_a]:underline [&_a]:underline-offset-3 [&_a]:hover:text-foreground",
				className,
			)}
			{...props}
		/>
	);
}

function AlertDescription({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="alert-description"
			className={cn(
				"text-sm text-balance text-muted-foreground md:text-pretty [&_a]:underline [&_a]:underline-offset-3 [&_a]:hover:text-foreground [&_p:not(:last-child)]:mb-4",
				className,
			)}
			{...props}
		/>
	);
}

function AlertAction({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="alert-action"
			className={cn(
				"mt-1 justify-self-start group-has-[>svg]/alert:col-start-2 sm:absolute sm:top-2 sm:right-2 sm:mt-0",
				className,
			)}
			{...props}
		/>
	);
}

export { Alert, AlertAction, AlertDescription, AlertRegion, AlertTitle };
