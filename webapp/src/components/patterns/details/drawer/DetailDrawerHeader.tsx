import { ChevronDown, ChevronLeft, ChevronUp, XIcon } from "lucide-react";
import type { ReactElement, ReactNode } from "react";

import { cn } from "cn";
import { Button } from "@/components/ui/button";
import { DrawerClose, DrawerHeader } from "@/components/ui/drawer";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { rendersContent } from "@/lib/react-node";

import { DetailPath, type LevelPath } from "./DetailPath";
import { LevelTrail } from "./LevelTrail";

/** The neighbours of this level's record in the list under the stack. */
export interface LevelStep {
	/** What the list holds, in the singular: "pull request", "person". It names both controls. */
	noun: string;
	/** A link to the row before, without content, such as a `DetailStackLink` with `swap`. */
	previous?: ReactElement;
	/** A link to the row after, without content. */
	next?: ReactElement;
}

export interface DetailDrawerHeaderProps {
	nested?: boolean;
	path: LevelPath;
	current: string;
	/** Previous and next row of the list under the stack, at the end of the path row. */
	step?: LevelStep;
	/** The actions of the level, at the end of the path row, where they stay in view. */
	actions?: ReactNode;
	/** `current` names a person or their work, so the page tools do not read it (ADR 0170). */
	personal?: boolean;
	className?: string;
	children?: ReactNode;
}

/** Keep the dismiss action and the path together above the record, even when its title wraps. */
export function DetailDrawerHeader({
	nested = false,
	path: { trail, ...path },
	current,
	step,
	actions,
	personal = false,
	className,
	children,
}: DetailDrawerHeaderProps) {
	const hasActions = rendersContent(actions);
	// One control in the row has the shape of Back. With a way back, that is the way back.
	const closesToLevel = nested && trail === undefined;
	return (
		<DrawerHeader className={cn("gap-2", className)}>
			<div className="flex items-center gap-2">
				<DrawerClose
					data-tour-slot="level-close"
					render={<Button variant="ghost" size="icon-sm" />}
				>
					{closesToLevel ? <ChevronLeft className="rtl:rotate-180" /> : <XIcon />}
					<span className="sr-only">{closesToLevel ? "Back" : "Close"}</span>
				</DrawerClose>
				{trail !== undefined && <LevelTrail {...trail} />}
				<DetailPath {...path} current={current} currentPersonal={personal} />
				{(step !== undefined || hasActions) && (
					<div className="flex shrink-0 items-center gap-2">
						{step !== undefined && (
							<div className="flex items-center">
								<StepButton label={`Previous ${step.noun}`} link={step.previous}>
									<ChevronUp />
								</StepButton>
								<StepButton label={`Next ${step.noun}`} link={step.next}>
									<ChevronDown />
								</StepButton>
							</div>
						)}
						{hasActions && <div className="flex items-center gap-1">{actions}</div>}
					</div>
				)}
			</div>
			{children}
		</DrawerHeader>
	);
}

/** At the first and the last row, the absent side keeps its place, so the other side does not move. */
function StepButton({
	label,
	link,
	children,
}: {
	label: string;
	link: ReactElement | undefined;
	children: ReactNode;
}) {
	if (link === undefined) {
		return (
			<Button variant="ghost" size="icon-sm" aria-label={label} disabled>
				{children}
			</Button>
		);
	}
	return (
		<Tooltip type="label">
			<TooltipTrigger render={<Button variant="ghost" size="icon-sm" render={link} />}>
				{children}
			</TooltipTrigger>
			<TooltipContent side="bottom">{label}</TooltipContent>
		</Tooltip>
	);
}
