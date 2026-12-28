import { ClipboardCheckIcon } from "lucide-react";
import type { ReactNode } from "react";

import type { Standing, WorkspaceSplit } from "@/api/types.gen";
import { Checkbox } from "@/components/ui/checkbox";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { itemKindIcon, itemKindLabel } from "@/lib/item-kinds";
import { rendersContent } from "@/lib/react-node";
import { hasText } from "@/lib/text";

import { splitTotalText } from "./across-workspace-copy";
import { WorkspaceSplitBar } from "./WorkspaceSplitBar";

interface WorkspacePracticeRowProps {
	sending?: ReactNode;
	version?: ReactNode;
	outcomes?: ReactNode;
	name: string;
	kind?: string;
	/** A link whose visible text is the practice name. */
	link: ReactNode;
	description?: string | null;
	metadata?: ReactNode;
	yourStanding?: Standing;
	/** Workspace standing as admitted by the server's small-count policy. */
	split?: WorkspaceSplit;
	quietSplit?: boolean;
	state?: ReactNode;
	actions?: ReactNode;
	selection?: { checked: boolean; onChange: (checked: boolean) => void };
}

/** A practice in its workspace group, with optional management controls. */
export function WorkspacePracticeRow({
	name,
	sending,
	version,
	outcomes,
	kind,
	link,
	description,
	metadata,
	yourStanding,
	split,
	quietSplit,
	state,
	actions,
	selection,
}: WorkspacePracticeRowProps) {
	const Icon = kind === undefined ? ClipboardCheckIcon : itemKindIcon(kind);
	return (
		<Item
			variant="row"
			size="xs"
			role="listitem"
			className="grid grid-cols-[auto_minmax(0,1fr)] items-start gap-y-1 sm:grid-cols-[auto_minmax(0,3fr)_minmax(0,2fr)_minmax(0,2fr)] xl:grid-cols-[auto_minmax(0,4fr)_minmax(0,2fr)_minmax(0,2.7fr)_minmax(0,1.3fr)_minmax(0,1fr)_minmax(0,1.4fr)]"
		>
			<ItemMedia variant="icon">
				{selection ? (
					<Checkbox
						aria-label={`Choose ${name}`}
						checked={selection.checked}
						onCheckedChange={(checked) => selection.onChange(checked)}
					/>
				) : (
					<Icon aria-hidden />
				)}
			</ItemMedia>
			<ItemContent>
				<ItemTitle>{link}</ItemTitle>
				{hasText(description) && description.trim() !== name.trim() && (
					<ItemDescription>{description}</ItemDescription>
				)}
				{kind !== undefined && (
					<span className="text-xs text-muted-foreground">{itemKindLabel(kind)}</span>
				)}
				{metadata}
			</ItemContent>
			{!selection && split && (
				<div className="col-start-2 text-xs text-muted-foreground sm:col-start-3 sm:row-start-1">
					{split.people === null || split.people === 0 ? (
						<span>{splitTotalText(split)}</span>
					) : (
						<WorkspaceSplitBar split={split} yourStanding={yourStanding} quiet={quietSplit} />
					)}
				</div>
			)}
			{rendersContent(outcomes) && (
				<div className="col-start-2 min-w-0 sm:col-start-4 sm:row-start-1">{outcomes}</div>
			)}
			{rendersContent(sending) && (
				<div className="col-start-2 text-xs text-muted-foreground xl:col-start-5 xl:row-start-1">
					{sending}
				</div>
			)}
			{rendersContent(version) && (
				<div className="col-start-2 text-xs text-muted-foreground xl:col-start-6 xl:row-start-1">
					{version}
				</div>
			)}
			{(rendersContent(state) || rendersContent(actions)) && (
				<ItemActions className="col-start-2 justify-start xl:col-start-7 xl:row-start-1 xl:justify-end">
					{state}
					{actions}
				</ItemActions>
			)}
		</Item>
	);
}
