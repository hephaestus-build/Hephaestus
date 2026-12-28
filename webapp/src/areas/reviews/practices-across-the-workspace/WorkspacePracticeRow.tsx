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

import { WorkspaceSplitBar } from "./WorkspaceSplitBar";

interface WorkspacePracticeRowProps {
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
		<Item variant="row" role="listitem">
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
				{hasText(description) && <ItemDescription>{description}</ItemDescription>}
				{kind !== undefined && (
					<span className="text-xs text-muted-foreground">{itemKindLabel(kind)}</span>
				)}
				{metadata}
			</ItemContent>
			{!selection && split && (
				<div className="order-last min-w-0 basis-full sm:order-none sm:basis-1/4">
					<WorkspaceSplitBar split={split} yourStanding={yourStanding} quiet={quietSplit} />
				</div>
			)}
			{(rendersContent(state) || rendersContent(actions)) && (
				<ItemActions>
					{state}
					{actions}
				</ItemActions>
			)}
		</Item>
	);
}
