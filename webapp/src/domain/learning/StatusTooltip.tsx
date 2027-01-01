import { type ReactElement, type ReactNode, useRef } from "react";

import { cn } from "cn";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";

import { type StatusDef, statusToneClass } from "@/components/patterns/status/status-def";
import { FOCUS_RING, HIT_AREA_24 } from "@/components/ui/focus";

export interface StatusTooltipProps {
	/** The registry entry the trigger stands for; the tooltip says its words and its sentence. */
	def: Pick<StatusDef, "label" | "description">;
	/**
	 * The trigger element. A `<button>` when the icon stands alone, so a keyboard reaches the
	 * sentence; a `<span role="img">` named by its words when it sits inside a control that is
	 * already a button, where the words are visible beside it and the sentence is the pointer's bonus.
	 */
	render: ReactElement;
	className?: string;
	/** What the trigger shows; left out when the rendered element draws itself, as a badge does. */
	children?: ReactNode;
	/**
	 * A tap opens and closes the sentence too, for a trigger a touch screen must explain. Left off
	 * where the trigger sits inside another control that a tap belongs to.
	 */
	openOnTap?: boolean;
	/** The tooltip says the sentence alone, where the trigger already shows the label. */
	bare?: boolean;
}

/**
 * The label and the sentence of a status, in a tooltip over the element in `render`.
 * `StatusTooltip.stories.tsx` says which of its forms to use.
 */
export function StatusTooltip({
	def,
	render,
	className,
	children,
	openOnTap = false,
	bare = false,
}: StatusTooltipProps) {
	const pointer = useRef("mouse");
	return (
		<Tooltip toggleable={openOnTap} type="description">
			<TooltipTrigger
				render={render}
				className={className}
				// Not every browser reports the pointer on the click, so the press before it does.
				onPointerDown={(event) => {
					pointer.current = event.pointerType;
				}}
				// In a row that opens on a press, a mouse has read the sentence on hover, so its press is
				// the row's. A tap is how touch reads the sentence, so it stops here.
				onClick={(event) => {
					if (openOnTap && event.detail > 0 && pointer.current !== "mouse") {
						event.stopPropagation();
					}
				}}
			>
				{children}
			</TooltipTrigger>
			<TooltipContent>
				{/* The trigger's name says the label already. */}
				{!bare && (
					<span aria-hidden>
						<span className="font-semibold">{def.label}</span> ·{" "}
					</span>
				)}
				{def.description}
			</TooltipContent>
		</Tooltip>
	);
}

export interface StatusIconProps {
	/** The registry entry the icon stands for: its glyph, in its tone, named by its label. */
	def: StatusDef;
	className?: string;
}

/**
 * The icon of a status alone, as a button without a frame. A keyboard reaches the sentence, and the
 * label of the status is the name of the button, because only the icon tells one status from another.
 */
export function StatusIcon({ def, className }: StatusIconProps) {
	const Icon = def.icon;
	return (
		<StatusTooltip
			// The glyph alone tells the values apart, so a touch screen must reach the sentence too.
			openOnTap
			def={def}
			render={
				<button
					type="button"
					aria-label={def.label}
					// The icon is 14 px, so the hit area is widened a step beyond the constant's.
					className={cn(
						HIT_AREA_24,
						"inline-flex cursor-help items-center before:-inset-1.5",
						FOCUS_RING,
						className,
					)}
				/>
			}
		>
			<Icon className={cn("size-3.5 shrink-0", statusToneClass(def.badgeVariant))} aria-hidden />
		</StatusTooltip>
	);
}

/**
 * The icon of a status as plain content, so a row keeps one control: it takes no focus. A screen
 * reader hears the label, and a pointer gets it as a native title.
 */
export function StatusGlyph({ def, className }: StatusIconProps) {
	const Icon = def.icon;
	return (
		<span title={def.label} className={cn("inline-flex items-center", className)}>
			<Icon className={cn("size-3.5 shrink-0", statusToneClass(def.badgeVariant))} aria-hidden />
			<span className="sr-only">{def.label}</span>
		</span>
	);
}

/** The icon of a status with its words as plain text, for a status that is not an exception. */
export function StatusLabel({ def, className }: StatusIconProps) {
	const Icon = def.icon;
	return (
		<span className={cn("inline-flex min-w-0 items-center gap-1.5 text-sm", className)}>
			<Icon className={cn("size-3.5 shrink-0", statusToneClass(def.badgeVariant))} aria-hidden />
			<span className="min-w-0 break-words">{def.label}</span>
		</span>
	);
}
