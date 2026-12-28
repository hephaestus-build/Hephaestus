import { Check, Search } from "lucide-react";
import { type ReactNode, useId, useState } from "react";

import { cn } from "cn";
import {
	DEFAULT_GROUP_ICON,
	ICON_NAMES,
	iconComponent,
	iconLabel,
	pickedGroupIcon,
} from "@/areas/practices/vocabulary/group-icons";
import {
	COLOR_KEYS,
	DEFAULT_GROUP_COLOR,
	getGroupVisual,
	PILL,
} from "@/components/practice-vocabulary/group-visuals";
import { Button } from "@/components/ui/button";
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover";
import { toggleVariants } from "@/components/ui/toggle";
import { humanizeToken } from "@/lib/humanize";
import { hasText } from "@/lib/text";

import { VisualGrid } from "./visual-grid";

const COLORS = COLOR_KEYS.map((value) => ({ value, label: humanizeToken(value) }));
const ICONS = ICON_NAMES.map((value) => ({ value, label: iconLabel(value) }));

export interface GroupVisualPickerProps {
	id?: string;
	describedBy?: string;
	name: string;
	icon?: string | null;
	color?: string | null;
	onChange: (patch: { icon?: string; color?: string }) => void;
	disabled?: boolean;
	savesOnChange?: boolean;
}

/** The label that names a grid, and the option under the pointer or the focus, for people who see it. */
function GridHeading({ id, children }: { id: string; children: ReactNode }) {
	return (
		<div className="flex justify-between gap-2 text-xs">
			<span id={id} className="text-muted-foreground">
				{children}
			</span>
			<VisualGrid.Name aria-hidden className="truncate">
				{({ label }) => label}
			</VisualGrid.Name>
		</div>
	);
}

export function GroupVisualPicker({
	id,
	describedBy,
	name,
	icon,
	color,
	onChange,
	disabled,
	savesOnChange = false,
}: GroupVisualPickerProps) {
	const activeIcon = icon ?? DEFAULT_GROUP_ICON;
	const activeColor = color ?? DEFAULT_GROUP_COLOR;
	const { pill } = getGroupVisual(icon, color);
	// The picker previews the icon an admin picks; the developer surfaces draw one icon for every group.
	const EffectiveIcon = pickedGroupIcon(icon);
	const [open, setOpen] = useState(false);
	const colorLabelId = useId();
	const iconLabelId = useId();
	const groupName = name || "practice group";

	return (
		<Popover
			open={disabled !== true && open}
			onOpenChange={(nextOpen) => {
				if (disabled !== true) {
					setOpen(nextOpen);
				}
			}}
		>
			<PopoverTrigger
				render={
					<Button
						id={id}
						variant="ghost"
						size="icon-sm"
						disabled={disabled}
						aria-describedby={describedBy}
						aria-label={hasText(id) ? undefined : `Edit the icon and color for ${groupName}`}
					>
						<span className={cn("flex size-6 items-center justify-center rounded-md", pill)}>
							<EffectiveIcon className="size-4" aria-hidden="true" />
						</span>
					</Button>
				}
			/>
			{disabled !== true && (
				<PopoverContent className="w-72 space-y-3" aria-label="Icon and color">
					<VisualGrid.Root
						items={COLORS}
						value={activeColor}
						onValueChange={(nextColor, details) => {
							if (savesOnChange) {
								details.cancel();
							}
							onChange({ color: nextColor });
						}}
						aria-labelledby={colorLabelId}
						data-agent-confirm={savesOnChange ? `Saves the color of ${groupName}.` : undefined}
						className="space-y-1.5"
					>
						<GridHeading id={colorLabelId}>Color</GridHeading>
						<VisualGrid.Items className="grid grid-cols-7 gap-1.5">
							{COLORS.map(({ value, label }) => (
								<VisualGrid.Item
									key={value}
									value={value}
									aria-label={label}
									className={cn(
										toggleVariants({ variant: "chip" }),
										"size-7 min-w-0 border-black/10 focus-visible:z-10 dark:border-white/15",
										PILL[value],
									)}
								>
									{activeColor === value && <Check className="size-3.5" aria-hidden="true" />}
								</VisualGrid.Item>
							))}
						</VisualGrid.Items>
					</VisualGrid.Root>

					<VisualGrid.Root
						items={ICONS}
						value={activeIcon}
						onValueChange={(nextIcon, details) => {
							if (savesOnChange) {
								details.cancel();
							}
							onChange({ icon: nextIcon });
						}}
						aria-labelledby={iconLabelId}
						data-agent-confirm={savesOnChange ? `Saves the icon of ${groupName}.` : undefined}
						className="space-y-1.5"
					>
						<GridHeading id={iconLabelId}>Icon</GridHeading>
						<div className="relative">
							<Search
								aria-hidden
								className="pointer-events-none absolute top-1/2 left-2.5 size-4 -translate-y-1/2 text-muted-foreground"
							/>
							<VisualGrid.Search
								placeholder="Search icons…"
								aria-label="Search icons"
								className="h-8 w-full min-w-0 rounded-lg border border-control-edge bg-transparent pr-2.5 pl-8 text-base placeholder:text-muted-foreground focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-focus-halo focus-visible:outline-hidden dark:bg-input/30 pointer-fine:text-sm"
							/>
						</div>
						<VisualGrid.Items className="grid max-h-44 grid-cols-7 gap-1 overflow-y-auto pr-1">
							{({ found, query }) =>
								found.length === 0 ? (
									<p className="col-span-full py-6 text-center text-xs text-muted-foreground">
										No icons match “{query}”.
									</p>
								) : (
									found.map(({ value, label }) => {
										const Icon = iconComponent(value);
										return (
											<VisualGrid.Item
												key={value}
												value={value}
												aria-label={label}
												className={cn(
													toggleVariants({ variant: "filled" }),
													"size-8 min-w-0 focus-visible:z-10 data-highlighted:bg-muted data-highlighted:text-foreground",
												)}
											>
												<Icon className="size-4" aria-hidden="true" />
											</VisualGrid.Item>
										);
									})
								)
							}
						</VisualGrid.Items>
					</VisualGrid.Root>
				</PopoverContent>
			)}
		</Popover>
	);
}
