"use client";

import {
	Field as FieldPrimitive,
	FieldDescription as FieldDescriptionPrimitive,
	FieldError as FieldErrorPrimitive,
	FieldGroup as FieldGroupPrimitive,
	FieldLabel as FieldLabelPrimitive,
	FieldLegend as FieldLegendPrimitive,
	FieldSet as FieldSetPrimitive,
} from "@ui-sdk/react/field";
import { cva, type VariantProps } from "class-variance-authority";

import { cn } from "cn";
import { Separator } from "@/components/ui/separator";
import { rendersContent } from "@/lib/react-node";

type Styled<P> = Omit<P, "className"> & { className?: string };

/**
 * Groups related controls. A disabled set also disables its form controls.
 */
function FieldSet({ className, ...props }: Styled<React.ComponentProps<typeof FieldSetPrimitive>>) {
	return (
		<FieldSetPrimitive
			className={cn(
				"flex min-w-0 flex-col gap-4 has-[>[data-slot=checkbox-group]]:gap-3 has-[>[data-slot=radio-group]]:gap-3",
				className,
			)}
			{...props}
		/>
	);
}

/**
 * Names the set. Use the label variant for a group beside other fields.
 */
function FieldLegend({
	className,
	variant = "legend",
	...props
}: Styled<React.ComponentProps<typeof FieldLegendPrimitive>> & { variant?: "legend" | "label" }) {
	return (
		<FieldLegendPrimitive
			data-variant={variant}
			className={cn(
				"mb-1.5 font-medium data-[variant=label]:text-sm data-[variant=legend]:text-base",
				className,
			)}
			{...props}
		/>
	);
}

/**
 * Stacks fields and provides the width for responsive rows.
 */
function FieldGroup({
	className,
	...props
}: Styled<React.ComponentProps<typeof FieldGroupPrimitive>>) {
	return (
		<FieldGroupPrimitive
			className={cn(
				"group/field-group @container/field-group flex w-full flex-col gap-5 data-[slot=checkbox-group]:gap-3 [&>[data-slot=field-group]]:gap-4",
				className,
			)}
			{...props}
		/>
	);
}

// `:not([popover])`: an open select or popover renders in place in the top layer, so it is a child
// here too, and `w-full` on a top-layer element is the width of the viewport.
const fieldVariants = cva("group/field flex w-full min-w-0 gap-2", {
	variants: {
		// `field` colors every child while the field is invalid. `error` leaves the color to the error
		// alone, for a field that wraps content with its own colors, such as choice cards.
		invalidTint: {
			field: "data-[invalid]:text-destructive",
			error: "",
		},
		orientation: {
			vertical: "flex-col [&>*:not([popover])]:w-full [&>.sr-only]:w-auto",
			horizontal:
				"flex-row items-center has-[>[data-slot=field-content]]:items-start [&>[data-slot=field-label]]:flex-auto has-[>[data-slot=field-content]]:[&>[role=checkbox],[role=radio]]:mt-px",
			responsive:
				"flex-col @md/field-group:flex-row @md/field-group:items-center @md/field-group:has-[>[data-slot=field-content]]:items-start [&>*:not([popover])]:w-full @md/field-group:[&>*:not([popover])]:w-auto [&>.sr-only]:w-auto @md/field-group:[&>[data-slot=field-label]]:flex-auto @md/field-group:has-[>[data-slot=field-content]]:[&>[role=checkbox],[role=radio]]:mt-px",
		},
	},
	defaultVariants: {
		orientation: "vertical",
	},
});

/**
 * **Use it** to connect one control with its label, description, and validation error.
 * **Not for** a group of related controls. Use FieldSet with FieldLegend for the group.
 *
 * Keep the label visible. Use FieldError to say how to correct the value.
 *
 * [UI SDK](https://ui-sdk.dev/docs/react/components/field)
 */
function Field({
	className,
	orientation = "vertical",
	invalidTint = "field",
	...props
}: Omit<Styled<React.ComponentProps<typeof FieldPrimitive>>, "children"> &
	VariantProps<typeof fieldVariants> & { children?: React.ReactNode }) {
	return (
		<FieldPrimitive
			data-orientation={orientation}
			className={cn(fieldVariants({ orientation, invalidTint }), className)}
			{...props}
		/>
	);
}

/**
 * Aligns the label and description beside a checkbox or switch.
 */
function FieldContent({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="field-content"
			className={cn(
				"group/field-content flex min-w-0 flex-1 flex-col gap-0.5 leading-snug",
				className,
			)}
			{...props}
		/>
	);
}

/**
 * Names the control and sends focus to it on press.
 */
function FieldLabel({
	className,
	...props
}: Styled<React.ComponentProps<typeof FieldLabelPrimitive>>) {
	return (
		<FieldLabelPrimitive
			className={cn(
				"group/field-label peer/field-label flex w-fit min-w-0 items-center gap-2 text-sm leading-snug font-medium wrap-anywhere select-none peer-disabled:cursor-not-allowed peer-disabled:opacity-50 peer-aria-disabled:cursor-not-allowed peer-aria-disabled:opacity-50 has-data-checked:border-primary/30 has-data-checked:bg-accent has-[>[data-slot=field]]:rounded-lg has-[>[data-slot=field]]:border has-[>[data-slot=field]]:not-has-[:disabled,[data-disabled]]:hover:bg-muted/50 has-[>[data-slot=field]]:has-[:focus-visible]:border-ring has-[>[data-slot=field]]:has-[:focus-visible]:ring-3 has-[>[data-slot=field]]:has-[:focus-visible]:ring-focus-halo data-[disabled]:opacity-50 dark:has-data-checked:border-primary/20 [&>*]:data-[slot=field]:p-2.5",
				"has-[>[data-slot=field]]:w-full has-[>[data-slot=field]]:flex-col",
				className,
			)}
			{...props}
		/>
	);
}

/**
 * Displays a title inside an existing label. It does not label a control by itself.
 */
function FieldTitle({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="field-label"
			className={cn(
				"flex w-fit min-w-0 items-center gap-2 text-sm leading-snug font-medium wrap-anywhere group-data-[disabled]/field:opacity-50",
				className,
			)}
			{...props}
		/>
	);
}

/**
 * Explains the format or effect before the person enters a value.
 */
function FieldDescription({
	className,
	...props
}: Styled<React.ComponentProps<typeof FieldDescriptionPrimitive>>) {
	return (
		<FieldDescriptionPrimitive
			className={cn(
				"text-start text-sm leading-normal font-normal wrap-anywhere text-muted-foreground group-has-[[data-orientation=horizontal]]/field:text-balance [[data-variant=legend]+&]:-mt-1.5",
				"last:mt-0 nth-last-2:-mt-1",
				"[&>a]:underline [&>a]:underline-offset-4 [&>a:hover]:text-highlight",
				className,
			)}
			{...props}
		/>
	);
}

/**
 * Divides related fields. Optional text sits on the dividing line.
 */
function FieldSeparator({
	children,
	className,
	...props
}: React.ComponentProps<"div"> & {
	children?: React.ReactNode;
}) {
	return (
		<div
			data-slot="field-separator"
			data-content={rendersContent(children)}
			className={cn(
				"relative -my-2 h-5 text-sm group-data-[variant=outline]/field-group:-mb-2",
				className,
			)}
			{...props}
		>
			<Separator className="absolute inset-0 top-1/2" />
			{rendersContent(children) && (
				<span
					className="relative mx-auto block w-fit bg-background px-2 text-muted-foreground"
					data-slot="field-separator-content"
				>
					{children}
				</span>
			)}
		</div>
	);
}

/**
 * Explains how to correct the input. Supply match for an error that the application detects.
 */
function FieldError({
	className,
	...props
}: Styled<React.ComponentProps<typeof FieldErrorPrimitive>>) {
	return (
		<FieldErrorPrimitive
			className={cn("text-sm leading-snug font-normal wrap-anywhere text-destructive", className)}
			{...props}
		/>
	);
}

export {
	Field,
	FieldContent,
	FieldDescription,
	FieldError,
	FieldGroup,
	FieldLabel,
	FieldLegend,
	FieldSeparator,
	FieldSet,
	FieldTitle,
};
