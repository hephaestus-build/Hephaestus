import { format } from "date-fns";
import { ArrowRightIcon, HistoryIcon } from "lucide-react";
import { ItemReference } from "@/integrations/items/ItemReference";
import type { PanelState } from "@/lib/panel-state";

import type { SlackChannelConsentEvent, SlackMonitoredChannel } from "@/api/types.gen";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Item, ItemContent, ItemDescription, ItemGroup, ItemTitle } from "@/components/ui/item";
import {
	Sheet,
	SheetBody,
	SheetContent,
	SheetDescription,
	SheetHeader,
	SheetTitle,
} from "@/components/ui/sheet";
import { Skeleton } from "@/components/ui/skeleton";
import { asDate } from "@/lib/dates";
import { hasText } from "@/lib/text";

import { ConsentStateBadge } from "./consent-terms";

/** The consent history of the channel whose sheet is open, as the route read it. */
export type ChannelHistory = PanelState<{ events: readonly SlackChannelConsentEvent[] }>;

export interface ChannelHistorySheetProps {
	channel: SlackMonitoredChannel | null;
	history: ChannelHistory;
	onOpenChange: (open: boolean) => void;
}

export function ChannelHistorySheet({ channel, history, onOpenChange }: ChannelHistorySheetProps) {
	const open = channel != null;
	const reference = channel && <ItemReference to={channel.reference} level="short" />;

	return (
		<Sheet open={open} onOpenChange={onOpenChange}>
			<SheetContent className="max-w-md">
				<SheetHeader>
					<SheetTitle>Consent history</SheetTitle>
					<SheetDescription>
						Every recorded consent change for {reference}, newest first.
					</SheetDescription>
				</SheetHeader>

				<SheetBody aria-label="Consent changes">
					{history.status === "loading" && (
						<div className="space-y-3">
							<Skeleton className="h-12 w-full" />
							<Skeleton className="h-12 w-full" />
							<Skeleton className="h-12 w-full" />
						</div>
					)}

					{history.status === "error" && (
						<QueryErrorAlert
							error={history.error}
							title="We could not load the consent history"
							pending={history.pending}
							onRetry={history.onRetry}
						/>
					)}

					{history.status === "ready" && history.events.length === 0 && (
						<EmptyState
							variant="plain"
							icon={<HistoryIcon />}
							title="No consent changes recorded yet"
							description="Each activation, pause, resume, and removal is recorded here. Entries cannot be edited."
						/>
					)}

					{history.status === "ready" && history.events.length > 0 && (
						<ItemGroup className="has-[[data-size=sm]]:gap-0">
							{history.events.map((event) => (
								<HistoryEntry key={event.id} event={event} />
							))}
						</ItemGroup>
					)}
				</SheetBody>
			</SheetContent>
		</Sheet>
	);
}

function HistoryEntry({ event }: { event: SlackChannelConsentEvent }) {
	// `null` drops the date and keeps the transition: a stand-in instant would read as a recorded one.
	const createdAt = asDate(event.createdAt);
	return (
		<Item render={<li />} size="sm" variant="row" className="items-start">
			<ItemContent>
				<ItemTitle className="gap-1.5">
					{event.fromState && (
						<>
							<ConsentStateBadge state={event.fromState} />
							<ArrowRightIcon className="size-3.5 text-muted-foreground" aria-hidden />
						</>
					)}
					<ConsentStateBadge state={event.toState} />
				</ItemTitle>
				{createdAt && <ItemDescription>{format(createdAt, "PPpp")}</ItemDescription>}
				{hasText(event.reason) && (
					<ItemDescription className="text-foreground">{event.reason}</ItemDescription>
				)}
			</ItemContent>
		</Item>
	);
}
