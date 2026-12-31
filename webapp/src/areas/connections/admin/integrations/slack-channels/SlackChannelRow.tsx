import { cn } from "cn";
import {
	HistoryIcon,
	MegaphoneIcon,
	MoreHorizontalIcon,
	PauseIcon,
	PlayIcon,
	RotateCcwIcon,
	Trash2Icon,
} from "lucide-react";
import { ItemReference } from "@/integrations/items/ItemReference";
import { refText } from "@/integrations/items/sentence";
import { isVisibleReference } from "@/lib/item-reference";

import type { SlackMonitoredChannel } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuSeparator,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { TableCell, TableRow } from "@/components/ui/table";

import { ConsentStateBadge } from "./consent-terms";
import { needsReadersNotice } from "./ReadersNoticeDialog";

/** Who can read the threads of a channel in Hephaestus, by the state of its notice. */
const READERS = {
	NOT_POSTED: "Thread authors can read",
	POSTING: "Posting the readers notice…",
	POSTED: "Everyone in the channel can read",
	FAILED: "Readers notice not posted",
} satisfies Record<SlackMonitoredChannel["readersNotice"], string>;

export interface SlackChannelRowProps {
	channel: SlackMonitoredChannel;
	/** Open the activation confirmation dialog for this channel (pending or failed activation). */
	onActivate: (channel: SlackMonitoredChannel) => void;
	/** Pause an ACTIVE channel (reversible, no confirm). */
	onPause: (channel: SlackMonitoredChannel) => void;
	/** Resume a PAUSED channel (reversible, no confirm). */
	onResume: (channel: SlackMonitoredChannel) => void;
	/** Open the type-to-confirm remove & erase dialog. */
	onRemove: (channel: SlackMonitoredChannel) => void;
	/** Set up a revoked channel for a new consent cycle. */
	onSetUpAgain: (channel: SlackMonitoredChannel) => void;
	/** Open the notice about who can read the channel, for a channel that can get it now. */
	onPostReadersNotice: (channel: SlackMonitoredChannel) => void;
	/** Open the consent-history sheet. */
	onViewHistory: (channel: SlackMonitoredChannel) => void;
}

/**
 * One allow-listed Slack channel: name/id, status badge, announcement
 * time and a state-gated row action menu. Pure — every transition is delegated upward.
 */
export function SlackChannelRow({
	channel,
	onActivate,
	onPause,
	onResume,
	onRemove,
	onSetUpAgain,
	onPostReadersNotice,
	onViewHistory,
}: SlackChannelRowProps) {
	const label = refText(channel.reference);
	const isTerminal = channel.consentState === "REVOKED";

	return (
		<TableRow>
			<TableCell>
				<div className="font-medium">
					<ItemReference to={channel.reference} level="short" interactive={false} />
				</div>
				{isVisibleReference(channel.reference) && label !== channel.slackChannelId && (
					<div className="font-mono text-xs text-muted-foreground">{channel.slackChannelId}</div>
				)}
			</TableCell>

			<TableCell>
				<ConsentStateBadge state={channel.consentState} />
				{channel.consentState === "ACTIVE" && (
					<div
						className={cn(
							"mt-1 text-xs",
							channel.readersNotice === "FAILED" ? "text-destructive" : "text-muted-foreground",
						)}
					>
						{READERS[channel.readersNotice]}
					</div>
				)}
			</TableCell>

			<TableCell className="text-sm text-muted-foreground">
				<RelativeTime value={channel.consentAnnouncedAt} fallback="Never" />
			</TableCell>

			<TableCell className="text-right">
				<DropdownMenu>
					<DropdownMenuTrigger
						render={
							<Button variant="ghost" size="icon-sm" aria-label={`Actions for ${label}`}>
								<MoreHorizontalIcon className="size-4" />
							</Button>
						}
					/>
					<DropdownMenuContent align="end">
						{channel.consentState === "PENDING" && (
							<DropdownMenuItem onSelect={() => onActivate(channel)}>
								<PlayIcon className="size-4" />
								Activate monitoring…
							</DropdownMenuItem>
						)}
						{channel.consentState === "FAILED" && (
							<DropdownMenuItem onSelect={() => onActivate(channel)}>
								<RotateCcwIcon className="size-4" />
								Retry activation…
							</DropdownMenuItem>
						)}
						{channel.consentState === "ACTIVE" && (
							<DropdownMenuItem onSelect={() => onPause(channel)}>
								<PauseIcon className="size-4" />
								Pause
							</DropdownMenuItem>
						)}
						{needsReadersNotice(channel) && (
							<DropdownMenuItem onSelect={() => onPostReadersNotice(channel)}>
								<MegaphoneIcon className="size-4" />
								Post the readers notice…
							</DropdownMenuItem>
						)}
						{channel.consentState === "PAUSED" && (
							<DropdownMenuItem onSelect={() => onResume(channel)}>
								<PlayIcon className="size-4" />
								Resume
							</DropdownMenuItem>
						)}
						{isTerminal && (
							<DropdownMenuItem onSelect={() => onSetUpAgain(channel)}>
								<RotateCcwIcon className="size-4" />
								Set up again
							</DropdownMenuItem>
						)}
						{channel.consentState !== "PENDING" && (
							<DropdownMenuItem onSelect={() => onViewHistory(channel)}>
								<HistoryIcon className="size-4" />
								View history
							</DropdownMenuItem>
						)}
						{!isTerminal && (
							<>
								<DropdownMenuSeparator />
								<DropdownMenuItem variant="destructive" onSelect={() => onRemove(channel)}>
									<Trash2Icon className="size-4" />
									Remove and erase…
								</DropdownMenuItem>
							</>
						)}
					</DropdownMenuContent>
				</DropdownMenu>
			</TableCell>
		</TableRow>
	);
}
