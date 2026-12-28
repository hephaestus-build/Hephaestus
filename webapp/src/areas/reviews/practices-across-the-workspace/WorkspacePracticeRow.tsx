import { ClipboardCheckIcon } from "lucide-react";
import type { ReactNode } from "react";

import type { WorkspaceSplit } from "@/api/types.gen";
import { Checkbox } from "@/components/ui/checkbox";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { rendersContent } from "@/lib/react-node";
import { hasText } from "@/lib/text";

import { WorkspaceSplitBar } from "./WorkspaceSplitBar";

interface WorkspacePracticeRowProps {
	name: string;
	/** A link whose visible text is the practice name. */
	link: ReactNode;
	description?: string | null;
	/** Workspace standing as admitted by the server's small-count policy. */
	split?: WorkspaceSplit;
	state?: ReactNode;
	actions?: ReactNode;
	selection?: { checked: boolean; onChange: (checked: boolean) => void };
}

/** A practice in its workspace group, with optional management controls. */
export function WorkspacePracticeRow({
	name,
	link,
	description,
	split,
	state,
	actions,
	selection,
}: WorkspacePracticeRowProps) {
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
					<ClipboardCheckIcon aria-hidden />
				)}
			</ItemMedia>
			<ItemContent>
				<ItemTitle>{link}</ItemTitle>
				{hasText(description) && <ItemDescription>{description}</ItemDescription>}
			</ItemContent>
			{!selection && split && (
				<div className="order-last min-w-0 basis-full sm:order-none sm:basis-1/4">
					{split.people === null || split.people < 5 ? (
						<p className="text-xs text-muted-foreground">Fewer than 5 people</p>
					) : (
						<WorkspaceSplitBar split={split} />
					)}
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
