import {
	Radio as RadioPrimitive,
	RadioGroup as RadioGroupPrimitive,
	RadioIndicator,
} from "@ui-sdk/react/radio";
import { CircleIcon } from "lucide-react";
import type { ComponentProps, ReactNode } from "react";

import { cn } from "cn";

/* A press always checks a radio, so `onValueChange` never receives the `null` of "none checked". */
/**
 * **Use it** for a short list of choices when only one can apply.
 * **Not for** independent choices. Use Checkbox for those, or Select for a long list.
 *
 * Do: name the group and give each RadioGroupItem a visible label.
 * Don't: use a radio button as a toggle. A press selects it and cannot clear it.
 *
 * A group can start without a selection. The form supplies validation messages and decides what to show when no options exist.
 *
 * [APG radio group](https://www.w3.org/WAI/ARIA/apg/patterns/radio/) · [UI SDK](https://ui-sdk.dev/docs/react/components/radio)
 */
function RadioGroup<Value extends string>({
	className,
	onValueChange,
	...props
}: Omit<ComponentProps<typeof RadioGroupPrimitive<Value>>, "className" | "onValueChange"> & {
	className?: string;
	onValueChange?: (
		value: Value,
		details: Parameters<
			NonNullable<ComponentProps<typeof RadioGroupPrimitive<Value>>["onValueChange"]>
		>[1],
	) => void;
}) {
	return (
		<RadioGroupPrimitive<Value>
			className={cn("group/radio-group grid w-full gap-2", className)}
			onValueChange={(value, details) => {
				if (value !== null) {
					onValueChange?.(value, details);
				}
			}}
			{...props}
		/>
	);
}

/** Selects one value and clears the previous choice. */
function RadioGroupItem({
	className,
	...props
}: Omit<ComponentProps<typeof RadioPrimitive>, "className"> & { className?: string }) {
	return (
		<RadioPrimitive
			// `data-disabled:`, not `disabled:`: the group or a disabled `<fieldset>` disables the radio
			// too, and only `data-disabled` follows all three.
			// In a choice card the card takes the focus ring, so a valid radio drops its own and returns to
			// its rest border. The resets are spelled as in `checkbox.tsx`, for the reason there. The rest
			// border is `border-control-edge` whether the radio is checked or not, so one class replaces
			// upstream's checked and unchecked pair.
			className={cn(
				"group/radio-group-item peer relative flex aspect-square size-4 shrink-0 rounded-full border border-control-edge text-primary outline-none after:absolute after:-inset-1.5 focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-focus-halo group-has-[>[data-slot=field]]/field-label:focus-visible:ring-0 group-has-[>[data-slot=field]]/field-label:focus-visible:not-aria-invalid:border-control-edge aria-invalid:border-destructive dark:bg-input/30 data-disabled:cursor-not-allowed data-disabled:opacity-50",
				className,
			)}
			{...props}
		>
			<RadioIndicator className="absolute inset-0 grid choice-mark place-items-center text-primary group-aria-invalid/radio-group-item:text-destructive">
				<CircleIcon aria-hidden className="size-2 fill-current" />
			</RadioIndicator>
		</RadioPrimitive>
	);
}

/**
 * A radio item rendered as a whole card: the children are the card's content, and a press anywhere
 * on it selects. The card draws its own radio mark in the top end corner, keeps the text clear of it,
 * takes the focus ring, and shows the group's invalid state on its border. The children stack beside
 * the optional `icon`. They are the card's accessible name, so start with the name of the choice.
 *
 * **Use it** for a few choices that need a description or facts to compare.
 * **Not for** a plain label. Use RadioGroupItem for that.
 */
function RadioGroupCard({
	className,
	icon,
	children,
	...props
}: Omit<ComponentProps<typeof RadioPrimitive>, "children" | "className" | "render"> & {
	/** Decorative. It aligns with the first line of the text. */
	icon?: ReactNode;
	children?: ReactNode;
	className?: string;
}) {
	return (
		<RadioPrimitive
			render={
				<button
					type="button"
					className={cn(
						"group/radio-card relative flex min-h-11 min-w-0 cursor-pointer items-start gap-3 rounded-lg border border-input bg-transparent py-3 ps-4 pe-11 text-start text-sm select-none dark:bg-input/20",
						"not-data-disabled:hover:bg-muted/50 focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-focus-halo focus-visible:outline-hidden motion-safe:transition-colors data-disabled:cursor-not-allowed data-disabled:opacity-50",
						"group-aria-invalid/radio-group:border-destructive data-checked:border-primary/40 data-checked:bg-muted dark:data-checked:bg-muted",
						className,
					)}
				/>
			}
			{...props}
		>
			<RadioIndicator
				keepMounted
				className="absolute end-4 top-3.5 flex size-4 items-center justify-center rounded-full border border-control-edge dark:bg-input/30 data-checked:border-primary data-checked:bg-primary data-checked:after:size-2 data-checked:after:rounded-full data-checked:after:bg-primary-foreground dark:data-checked:bg-primary"
			/>
			<span
				aria-hidden="true"
				className="pointer-events-none absolute -inset-px rounded-lg opacity-0 ring-2 ring-primary group-data-checked/radio-card:opacity-100 motion-safe:transition-opacity"
			/>
			{icon !== undefined && (
				<span
					aria-hidden="true"
					className="flex h-5 shrink-0 items-center text-muted-foreground [&_svg]:size-4"
				>
					{icon}
				</span>
			)}
			<span className="grid min-w-0 flex-1 gap-0.5 wrap-anywhere">{children}</span>
		</RadioPrimitive>
	);
}

export { RadioGroup, RadioGroupCard, RadioGroupItem };
