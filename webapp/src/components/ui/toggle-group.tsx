import {
	Toggle as TogglePrimitive,
	ToggleGroup as ToggleGroupPrimitive,
} from "@ui-sdk/react/toggle";
import type { VariantProps } from "class-variance-authority";
import { type ComponentProps, createContext, type ReactNode, useContext } from "react";

import { cn } from "cn";
import { toggleVariants } from "@/components/ui/toggle";

const ToggleGroupContext = createContext<
	VariantProps<typeof toggleVariants> & {
		spacing?: number;
		orientation?: "horizontal" | "vertical";
	}
>({
	size: "default",
	variant: "default",
	spacing: 0,
	orientation: "horizontal",
});

function ToggleGroup<Value extends string>({
	className,
	variant,
	size,
	spacing = 0,
	orientation = "horizontal",
	role,
	children,
	...props
}: Omit<ComponentProps<typeof ToggleGroupPrimitive<Value>>, "className" | "children"> &
	VariantProps<typeof toggleVariants> & {
		className?: string;
		children?: ReactNode;
		spacing?: number;
		orientation?: "horizontal" | "vertical";
	}) {
	return (
		<ToggleGroupPrimitive
			// UI SDK keeps its own `role="group"` over a prop. A caller's role, such as `toolbar`, reaches the
			// element only through `render`.
			render={role === undefined ? undefined : <div role={role} />}
			data-variant={variant}
			data-size={size}
			data-spacing={spacing}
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
	...props
}: Omit<ComponentProps<typeof TogglePrimitive>, "className"> &
	VariantProps<typeof toggleVariants> & { className?: string }) {
	const context = useContext(ToggleGroupContext);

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
				}),
				className,
			)}
			{...props}
		>
			{children}
		</TogglePrimitive>
	);
}

export { ToggleGroup, ToggleGroupItem };
