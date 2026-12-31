import { FilterIcon, Maximize2Icon } from "lucide-react";
import type { ReactElement } from "react";

import { ConversationIcon, WorkIcon } from "@/components/icons/concept-icons";
import type { Glyph } from "@/components/patterns/status/status-def";
import { Button } from "@/components/ui/button";
import { OutboundMark } from "@/components/ui/inline-link";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { address } from "@/lib/external-address";

export interface LevelActionsProps {
	/** Opens the conversation with this record as the subject of the next question. */
	onAsk?: () => void;
	/** The Work page with this record as its filter: a link without content. */
	work?: ReactElement;
	/** Shows only this record in the list under the level. */
	only?: {
		/** The tool's word for the record, in lower case: "team", "channel". */
		kind: string;
		onSelect: () => void;
	};
	/** The record in its tool. `name` is the tool's own word: "GitHub", "FigJam". */
	tool?: { name: string; href: string; mark: Glyph };
	/** The page of the record: a link without content. */
	page?: ReactElement;
}

/**
 * The actions of a level, at the end of its path row. Each level takes those that its record has,
 * and they stand in one order: Ask Hephaestus, Work, Show only this, Open in the tool, Open as page. A wide header
 * shows each in words. A narrow header shows the icons, and each icon has its words as a label.
 *
 * The width is the header's: the nearest container, `drawer-heading` in a level and `page-header`
 * on a page.
 */
export function LevelActions({ onAsk, work, only, tool, page }: LevelActionsProps) {
	const href = address(tool?.href)?.href;
	return (
		<>
			{onAsk !== undefined && (
				<Action label="Ask Hephaestus" icon={ConversationIcon} onSelect={onAsk} />
			)}
			{work !== undefined && <Action label="Work" icon={WorkIcon} render={work} />}
			{only !== undefined && (
				<Action label={`Show only this ${only.kind}`} icon={FilterIcon} onSelect={only.onSelect} />
			)}
			{tool !== undefined && href !== undefined && (
				<Action label={`Open in ${tool.name}`} icon={tool.mark} outbound={href} />
			)}
			{page !== undefined && <Action label="Open as page" icon={Maximize2Icon} render={page} />}
		</>
	);
}

/** Two controls, and the width shows one: a control that only hides its words keeps their padding. */
function Action({
	label,
	icon: Icon,
	render,
	onSelect,
	outbound,
}: {
	label: string;
	icon: Glyph;
	render?: ReactElement;
	onSelect?: () => void;
	/** An address on another site. It replaces `render`. */
	outbound?: string;
}) {
	return (
		<>
			<Button
				variant="ghost"
				size="sm"
				className="hidden @2xl:inline-flex"
				render={
					outbound === undefined ? (
						render
					) : (
						<a href={outbound} target="_blank" rel="noopener noreferrer" />
					)
				}
				onClick={onSelect}
			>
				<Icon data-icon="inline-start" aria-hidden />
				{label}
				{outbound !== undefined && <OutboundMark />}
			</Button>
			<Tooltip type="label">
				<TooltipTrigger
					render={
						<Button
							variant="ghost"
							size="icon-sm"
							className="@2xl:hidden"
							render={
								outbound === undefined ? (
									render
								) : (
									<a href={outbound} target="_blank" rel="noopener noreferrer" />
								)
							}
							onClick={onSelect}
						/>
					}
				>
					<Icon aria-hidden />
					{outbound !== undefined && <OutboundMark wordsOnly />}
				</TooltipTrigger>
				{/* The hint is the name of the control, so it says the words of the mark too. */}
				<TooltipContent side="bottom">
					{label}
					{outbound !== undefined && <OutboundMark wordsOnly />}
				</TooltipContent>
			</Tooltip>
		</>
	);
}
