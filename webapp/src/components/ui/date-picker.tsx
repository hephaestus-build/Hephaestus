import {
	DatePickerClear as DatePickerClearPrimitive,
	DatePickerContent as DatePickerContentPrimitive,
	DatePickerHint as DatePickerHintPrimitive,
	DatePickerInput as DatePickerInputPrimitive,
	DatePickerPreset as DatePickerPresetPrimitive,
	DatePicker as DatePickerPrimitive,
	DatePickerTrigger as DatePickerTriggerPrimitive,
} from "@ui-sdk/react/date-picker";
import { CalendarIcon, XIcon } from "lucide-react";
import type { ComponentProps } from "react";

import { cn } from "cn";
import { buttonVariants } from "@/components/ui/button";
import { CalendarMonth, CalendarNavigation, calendarDefaults } from "@/components/ui/calendar";
import { partClass } from "@/components/ui/part-class";
import {
	InstantProvider,
	POPUP_MOTION,
	useInstant,
	useInstantOpenChange,
} from "@/components/ui/popup-motion";

const fieldButton = cn(
	buttonVariants({ variant: "ghost", size: "icon-xs" }),
	"text-muted-foreground hover:text-foreground disabled:opacity-100",
);

/**
 * A day, or a first and a last day, that a person types or picks from a calendar. The value is an ISO string such as `2026-11-02`, with no time zone.
 *
 * **Use it** when the weekday or the nearby days help someone decide, such as a due date or a reporting window.
 * **Not for** a day that people know by heart, such as an expiry printed on a contract: use `DateInput`. Not for a calendar that stays on the page: use `Calendar`.
 *
 * Put `DatePickerInput` and `DatePickerTrigger` in a `DatePickerField`, and `DatePickerContent` after it.
 * `mode="range"` takes a second input with `end`, and its value stays `null` until both days are set.
 *
 * Typing is as good as picking. Enter or leaving the field reads `2 Nov`, `02112026` or `2026-11-02` and writes it in the format of the locale.
 * Text that is not a date stays as typed and is marked invalid. Dates are day-first and weeks start on Sunday, as in `Calendar`. `locale` and `weekStartsOn` change that.
 *
 * Keep `DatePickerHint` visible so people know the date order. Explain which dates are unavailable.
 *
 * [APG date picker dialog](https://www.w3.org/WAI/ARIA/apg/patterns/dialog-modal/examples/datepicker-dialog/) · [UI SDK](https://ui-sdk.dev/docs/react/components/date-picker)
 */
function DatePicker({
	className,
	onOpenChange,
	onOpenChangeComplete,
	...props
}: ComponentProps<typeof DatePickerPrimitive>) {
	const motion = useInstantOpenChange(onOpenChange, onOpenChangeComplete);
	return (
		<InstantProvider instant={motion.instant}>
			<DatePickerPrimitive
				{...calendarDefaults}
				onOpenChange={motion.onOpenChange}
				onOpenChangeComplete={motion.onOpenChangeComplete}
				className={partClass("flex w-full min-w-0 flex-col gap-1.5", className)}
				{...props}
			/>
		</InstantProvider>
	);
}

/** The frame that the inputs share with Clear and the calendar button. It draws the edge, the focus ring and the error. */
function DatePickerField({ className, ...props }: ComponentProps<"div">) {
	return (
		<div
			data-slot="date-picker-field"
			className={cn(
				"field-surface flex h-9 w-full min-w-0 items-center gap-0.5 pe-1 transition-colors has-[input:disabled]:cursor-not-allowed has-[input:disabled]:bg-input/50 has-[input:disabled]:opacity-50 has-[input:focus-visible]:border-ring has-[input:focus-visible]:ring-2 has-[input:focus-visible]:ring-focus-halo has-[input[aria-invalid=true]]:border-destructive dark:has-[input:disabled]:bg-input/80",
				className,
			)}
			{...props}
		/>
	);
}

/** Reads a typed date on Enter or when focus leaves. In a range, `end` makes it the last day. */
function DatePickerInput({ className, ...props }: ComponentProps<typeof DatePickerInputPrimitive>) {
	return (
		<DatePickerInputPrimitive
			className={partClass(
				"h-full w-full min-w-0 flex-1 bg-transparent ps-2.5 pe-1 text-base tabular-nums outline-hidden placeholder:text-muted-foreground disabled:cursor-not-allowed md:text-sm",
				className,
			)}
			{...props}
		/>
	);
}

/** Opens the calendar. Its name says the chosen day. */
function DatePickerTrigger({
	className,
	children,
	...props
}: ComponentProps<typeof DatePickerTriggerPrimitive>) {
	return (
		<DatePickerTriggerPrimitive className={partClass(fieldButton, className)} {...props}>
			{children ?? <CalendarIcon aria-hidden className="size-4" />}
		</DatePickerTriggerPrimitive>
	);
}

/** Empties the value and puts focus in the input. It keeps its place while there is nothing to clear, so the inputs keep their width. */
function DatePickerClear({
	className,
	children,
	"aria-label": label = "Clear date",
	...props
}: ComponentProps<typeof DatePickerClearPrimitive>) {
	return (
		<DatePickerClearPrimitive
			aria-label={label}
			className={partClass(cn(fieldButton, "data-[empty]:invisible"), className)}
			{...props}
		>
			{children ?? <XIcon aria-hidden className="size-3.5" />}
		</DatePickerClearPrimitive>
	);
}

/** The format to type, such as DD/MM/YYYY, read out with the input. A function child gets `placeholder` and `example`. */
function DatePickerHint({ className, ...props }: ComponentProps<typeof DatePickerHintPrimitive>) {
	return (
		<DatePickerHintPrimitive
			className={partClass("ps-1 text-xs text-muted-foreground", className)}
			{...props}
		/>
	);
}

/**
 * The calendar, below the field. Without children it shows one month. For two, pass `months={2}` to the root
 * and compose `CalendarNavigation` with two `CalendarMonth` parts.
 */
function DatePickerContent({
	className,
	sideOffset = 6,
	alignOffset = -1,
	children,
	...props
}: ComponentProps<typeof DatePickerContentPrimitive>) {
	return (
		<DatePickerContentPrimitive
			data-instant={useInstant() ? "" : undefined}
			sideOffset={sideOffset}
			// The popup hangs from the input, which sits inside the 1px edge of the field.
			alignOffset={alignOffset}
			className={partClass(
				cn(
					"z-50 flex max-h-(--available-height) max-w-(--available-width) origin-(--transform-origin) flex-col gap-1 overflow-y-auto overscroll-contain rounded-xl bg-popover p-3 text-sm text-popover-foreground shadow-lg ring-1 ring-foreground/10 outline-hidden",
					POPUP_MOTION,
				),
				className,
			)}
			{...props}
		>
			{children ?? (
				<>
					<CalendarNavigation />
					<CalendarMonth />
				</>
			)}
		</DatePickerContentPrimitive>
	);
}

/** Chooses its `value` and closes the calendar. The application works out relative days, such as the last seven. */
function DatePickerPreset({
	className,
	...props
}: ComponentProps<typeof DatePickerPresetPrimitive>) {
	return (
		<DatePickerPresetPrimitive
			className={partClass(
				cn(
					buttonVariants({ variant: "ghost", size: "sm" }),
					"aria-pressed:bg-warm aria-pressed:text-warm-foreground",
				),
				className,
			)}
			{...props}
		/>
	);
}

export type { DatePickerValue } from "@ui-sdk/react/date-picker";
export {
	DatePicker,
	DatePickerClear,
	DatePickerContent,
	DatePickerField,
	DatePickerHint,
	DatePickerInput,
	DatePickerPreset,
	DatePickerTrigger,
};
