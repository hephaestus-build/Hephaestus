import {
	Toggle as TogglePrimitive,
	ToggleGroup as ToggleGroupPrimitive,
} from "@ui-sdk/react/toggle";
import type { VariantProps } from "class-variance-authority";
import { type ComponentProps, createContext, type ReactNode, useContext } from "react";

import { cn } from "cn";
import { Spinner } from "@/components/ui/spinner";
import { toggleVariants } from "@/components/ui/toggle";
import { usePendingSpinner } from "@/lib/use-pending-spinner";

const ToggleGroupContext = createContext<
	Pick<VariantProps<typeof toggleVariants>, "variant" | "size"> & {
		spacing?: number;
		orientation?: "horizontal" | "vertical";
	}
>({
	size: "default",
	variant: "default",
	spacing: 0,
	orientation: "horizontal",
});

/**
 * `pending` while the change of one toggle saves. The group then ignores presses, as `disabled` does,
 * and its toggles keep their look and their tooltips. Put `pending` on the toggle that saves too: it
 * shows a `<Spinner />` in place of its icon after a second. Its label stays (`webapp/DESIGN.md`
 * § Loading and errors).
 */
function ToggleGroup<Value extends string>({
	className,
	variant,
	size,
	spacing = 0,
	orientation = "horizontal",
	pending = false,
	disabled = false,
	children,
	...props
}: Omit<ComponentProps<typeof ToggleGroupPrimitive<Value>>, "className" | "children" | "role"> &
	Pick<VariantProps<typeof toggleVariants>, "variant" | "size"> & {
		className?: string;
		children?: ReactNode;
		spacing?: number;
		orientation?: "horizontal" | "vertical";
		pending?: boolean;
	}) {
	return (
		<ToggleGroupPrimitive
			data-variant={variant}
			data-size={size}
			data-spacing={spacing}
			data-pending={pending ? "" : undefined}
			disabled={disabled || pending}
			orientation={orientation}
			style={{ "--gap": spacing }}
			className={cn(
				// oxlint-disable-next-line shadcn/no-arbitrary-values -- Registry spacing is a runtime multiple of the theme scale, not an off-token gap.
				"group/toggle-group flex w-fit flex-row items-center gap-[--spacing(var(--gap))] rounded-lg data-[size=sm]:rounded-[min(var(--radius-md),10px)] data-vertical:flex-col data-vertical:items-stretch",
				className,
			)}
			{...props}
		>
			<ToggleGroupContext.Provider value={{ variant, size, spacing, orientation }}>
				{children}
			</ToggleGroupContext.Provider>
		</ToggleGroupPrimitive>
	);
}

function ToggleGroupItem({
	className,
	children,
	variant = "default",
	size = "default",
	pressedTone,
	pending = false,
	...props
}: Omit<ComponentProps<typeof TogglePrimitive>, "className" | "children"> &
	VariantProps<typeof toggleVariants> & {
		className?: string;
		children?: ReactNode;
		pending?: boolean;
	}) {
	const context = useContext(ToggleGroupContext);
	const showSpinner = usePendingSpinner(pending);

	return (
		<TogglePrimitive
			data-variant={context.variant ?? variant}
			data-size={context.size ?? size}
			data-spacing={context.spacing}
			// Joined segments overlap by a pixel rather than dropping a border, so a selected one keeps an
			// edge on all four sides.
			className={cn(
				"shrink-0 group-data-[spacing=0]/toggle-group:rounded-none group-data-[spacing=0]/toggle-group:px-2 focus:z-10 focus-visible:z-10 group-data-horizontal/toggle-group:data-[spacing=0]:first:rounded-l-lg group-data-vertical/toggle-group:data-[spacing=0]:first:rounded-t-lg group-data-horizontal/toggle-group:data-[spacing=0]:last:rounded-r-lg group-data-vertical/toggle-group:data-[spacing=0]:last:rounded-b-lg group-data-horizontal/toggle-group:data-[spacing=0]:data-[variant=outline]:not-first:-ml-px group-data-vertical/toggle-group:data-[spacing=0]:data-[variant=outline]:not-first:-mt-px",
				toggleVariants({
					variant: context.variant ?? variant,
					size: context.size ?? size,
					pressedTone,
				}),
				"group-data-pending/toggle-group:aria-disabled:pointer-events-auto group-data-pending/toggle-group:aria-disabled:opacity-100 [&>[data-slot=spinner]+svg]:hidden",
				className,
			)}
			{...props}
		>
			{showSpinner && <Spinner data-slot="spinner" data-icon="inline-start" />}
			{children}
		</TogglePrimitive>
	);
}

export { ToggleGroup, ToggleGroupItem };
