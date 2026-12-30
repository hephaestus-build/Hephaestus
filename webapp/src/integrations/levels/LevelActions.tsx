import { MoreHorizontalIcon } from "lucide-react";
import type { ReactElement } from "react";

import type { Glyph } from "@/components/patterns/status/status-def";
import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { OutboundMark } from "@/components/ui/inline-link";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { address } from "@/lib/external-address";

/** One thing to do with the record of a level. It goes somewhere or it runs, never both. */
export type LevelAction = {
	/** A verb and its object, such as "Copy link". It names the button and the menu entry. */
	label: string;
	icon: Glyph;
} & (
	| {
			/** A link without content, such as a router link to the record's page. */
			render: ReactElement;
			onSelect?: never;
	  }
	| { onSelect: () => void; render?: never }
);

export interface LevelActionsProps {
	/** The record in its tool. `name` is the tool's own word: "GitHub", "FigJam". */
	tool?: { name: string; href: string; mark: Glyph };
	/** In order of use. A wide header shows the first two as buttons, and a menu holds the rest. */
	actions?: readonly LevelAction[];
}

const SHOWN = 2;
const NO_ACTIONS: readonly LevelAction[] = [];

/**
 * The actions of a level, at the end of its path row. The link to the tool stays in view at every
 * width. A narrow header puts all other actions in one menu.
 *
 * The width is the header's: the nearest container, `drawer-heading` in a level and `page-header`
 * on a page.
 */
export function LevelActions({ tool, actions = NO_ACTIONS }: LevelActionsProps) {
	const href = address(tool?.href)?.href;
	return (
		<>
			{tool !== undefined && href !== undefined && (
				<>
					<Button
						variant="outline"
						size="sm"
						className="hidden @xl:inline-flex"
						render={<a href={href} target="_blank" rel="noopener noreferrer" />}
					>
						<tool.mark aria-hidden />
						Open in {tool.name}
						<OutboundMark />
					</Button>
					<Button
						variant="outline"
						size="icon-sm"
						className="@xl:hidden"
						title={`Open in ${tool.name}`}
						render={<a href={href} target="_blank" rel="noopener noreferrer" />}
					>
						<tool.mark aria-hidden />
						<span className="sr-only">Open in {tool.name}</span>
						<OutboundMark wordsOnly />
					</Button>
				</>
			)}
			{actions.slice(0, SHOWN).map(({ label, icon: Icon, render, onSelect }) => (
				<Tooltip key={label} type="label">
					<TooltipTrigger
						render={
							<Button
								variant="ghost"
								size="icon-sm"
								className="hidden @xl:inline-flex"
								render={render}
								onClick={onSelect}
							/>
						}
					>
						<Icon aria-hidden />
					</TooltipTrigger>
					<TooltipContent side="bottom">{label}</TooltipContent>
				</Tooltip>
			))}
			{/* Two menus, and the width shows one: a hidden entry would still take the arrow keys. */}
			<MoreActions actions={actions.slice(SHOWN)} className="hidden @xl:inline-flex" />
			<MoreActions actions={actions} className="@xl:hidden" />
		</>
	);
}

function MoreActions({
	actions,
	className,
}: {
	actions: readonly LevelAction[];
	className: string;
}) {
	if (actions.length === 0) {
		return null;
	}
	return (
		<DropdownMenu>
			<DropdownMenuTrigger
				render={
					<Button variant="ghost" size="icon-sm" aria-label="More actions" className={className} />
				}
			>
				<MoreHorizontalIcon aria-hidden />
			</DropdownMenuTrigger>
			<DropdownMenuContent align="end">
				{actions.map(({ label, icon: Icon, render, onSelect }) => (
					<DropdownMenuItem key={label} render={render} onSelect={onSelect}>
						<Icon aria-hidden />
						{label}
					</DropdownMenuItem>
				))}
			</DropdownMenuContent>
		</DropdownMenu>
	);
}
