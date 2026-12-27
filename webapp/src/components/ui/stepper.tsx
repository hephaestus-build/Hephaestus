import {
	Stepper as Root,
	StepperList as List,
	StepperItem as Item,
	StepperTrigger as Trigger,
	StepperIndicator,
	StepperTitle,
	StepperSeparator,
	StepperPanel as Panel,
	StepperPrevious as Previous,
	StepperNext as Next,
} from "@ui-sdk/react/stepper";
import { CheckIcon } from "lucide-react";
import type { ComponentProps, ReactNode } from "react";

import { buttonVariants } from "@/components/ui/button";
import { partClass } from "@/components/ui/part-class";

/**
 * **Use it** for a task with named steps. Set `linear` when each step needs the one before it.
 * **Not for** related views of the same subject. Use Tabs. Use Progress for a running task.
 *
 * Arrow keys move focus. Space or Enter chooses a step. Keep a panel mounted if it holds
 * unsaved input. Refuse an invalid transition with `details.cancel()` and explain the error
 * in that panel. The final action belongs to the form.
 *
 * [UI SDK](https://ui-sdk.dev/docs/react/components/stepper)
 */
function Stepper({ className, ...props }: ComponentProps<typeof Root>) {
	return (
		<Root className={partClass("flex min-w-0 flex-col gap-4 text-sm", className)} {...props} />
	);
}

/** An ordered list. Set orientation on Stepper to change the layout and the arrow keys together. */
function StepperList({ className, ...props }: ComponentProps<typeof List>) {
	return (
		<List
			className={partClass("flex min-w-0 list-none data-vertical:flex-col", className)}
			{...props}
		/>
	);
}

/** One destination, named by its trigger. The connector ends before the next number. */
function StepperItem({
	className,
	children,
	...props
}: Omit<ComponentProps<typeof Item>, "children"> & { children: ReactNode }) {
	return (
		<Item
			className={partClass(
				"group/step-item relative min-w-0 data-horizontal:flex-1 data-vertical:not-last:pb-4",
				className,
			)}
			{...props}
		>
			{children}
			<StepperSeparator className="pointer-events-none absolute bg-border group-last/step-item:hidden data-complete:bg-highlight data-horizontal:start-[calc(50%+1rem)] data-horizontal:top-3.5 data-horizontal:h-px data-horizontal:w-[calc(100%-2rem)] data-vertical:start-3.5 data-vertical:top-8 data-vertical:bottom-1 data-vertical:w-px" />
		</Item>
	);
}

/** Give each step a short title. A check replaces the number on completed steps. */
function StepperTrigger({
	className,
	children,
	...props
}: Omit<ComponentProps<typeof Trigger>, "children"> & { children: ReactNode }) {
	return (
		<Trigger
			className={partClass(
				"group/step flex w-full min-w-0 items-center gap-1 rounded-lg text-xs font-medium text-muted-foreground outline-offset-2 data-horizontal:flex-col data-vertical:gap-2 data-vertical:text-start data-current:text-highlight data-current:font-semibold data-complete:text-foreground hover:text-foreground focus-visible:outline-2 focus-visible:outline-ring data-disabled:cursor-not-allowed",
				className,
			)}
			{...props}
		>
			<StepperIndicator className="grid size-7 shrink-0 place-items-center rounded-full border border-control-edge tabular-nums transition-colors group-hover/step:border-highlight data-complete:border-transparent data-complete:bg-muted data-current:border-highlight data-current:bg-highlight-wash">
				<span
					aria-hidden
					className="group-data-complete/step:hidden before:content-[counter(list-item)]"
				/>
				<CheckIcon aria-hidden className="hidden size-4 group-data-complete/step:block" />
			</StepperIndicator>
			<StepperTitle render={<span />} className="max-w-full wrap-anywhere">
				{children}
			</StepperTitle>
		</Trigger>
	);
}

/** The contents of one step. Match its value to StepperItem. */
function StepperPanel({ className, ...props }: ComponentProps<typeof Panel>) {
	return <Panel className={partClass("min-w-0 text-sm wrap-anywhere", className)} {...props} />;
}

/** Moves to the preceding enabled step. */
function StepperPrevious({ className, ...props }: ComponentProps<typeof Previous>) {
	return (
		<Previous
			className={partClass(
				buttonVariants({ variant: "outline", className: "data-disabled:opacity-50" }),
				className,
			)}
			{...props}
		/>
	);
}

/** Moves to the next enabled step. At the end it stays disabled. */
function StepperNext({ className, ...props }: ComponentProps<typeof Next>) {
	return (
		<Next
			className={partClass(buttonVariants({ className: "data-disabled:opacity-50" }), className)}
			{...props}
		/>
	);
}
export {
	Stepper,
	StepperList,
	StepperItem,
	StepperTrigger,
	StepperPanel,
	StepperPrevious,
	StepperNext,
};
