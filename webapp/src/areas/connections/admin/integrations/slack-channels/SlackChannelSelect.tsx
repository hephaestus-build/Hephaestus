import { ChevronsUpDownIcon } from "lucide-react";
import type { ReactNode } from "react";
import { channelState } from "@/integrations/slack/components/states";
import { channelInfo, SlackChannel } from "@/integrations/slack/items/thread/Channel";
import { ChannelName } from "@/integrations/slack/items/thread/ChannelName";

import { cn } from "cn";
import type { SlackChannelCandidate } from "@/api/types.gen";
import { Badge } from "@/components/ui/badge";
import { Select, SelectContent, SelectItem, SelectTrigger } from "@/components/ui/select";
import { SelectEmpty, SelectInput, SelectList } from "@/components/ui/select-search";
import { hasText } from "@/lib/text";

export interface SlackChannelSelectProps {
	id?: string;
	candidates: readonly SlackChannelCandidate[];
	selectedChannelId?: string;
	selectedChannelName?: string;
	onSelect: (candidate: SlackChannelCandidate) => void;
	disabled?: boolean;
	invalid?: boolean;
	getDisabledReason?: (candidate: SlackChannelCandidate) => string | undefined;
	renderBadges?: (candidate: SlackChannelCandidate) => ReactNode;
	placeholder?: string;
	className?: string;
	"aria-label"?: string;
}

export function SlackChannelSelect({
	id,
	candidates,
	selectedChannelId,
	selectedChannelName,
	onSelect,
	disabled = false,
	invalid = false,
	getDisabledReason,
	renderBadges,
	placeholder = "Select a channel…",
	className,
	"aria-label": ariaLabel = "Search Slack channels",
}: SlackChannelSelectProps) {
	const selected = candidates.find((candidate) => candidate.slackChannelId === selectedChannelId);
	const selectedLabel = selected?.channelName ?? selectedChannelName;
	let triggerLabel: ReactNode;
	if (hasText(selectedLabel)) {
		triggerLabel = (
			<ChannelName
				channel={selected ? channelInfo(selected) : { name: selectedLabel }}
				register="compact"
			/>
		);
	} else if (hasText(selectedChannelId)) {
		triggerLabel = (
			<span className="truncate text-muted-foreground">
				Channel <span className="font-mono">{selectedChannelId}</span>
			</span>
		);
	} else {
		triggerLabel = <span className="truncate text-muted-foreground">{placeholder}</span>;
	}

	return (
		<Select
			id={id}
			items={candidates.map((candidate) => ({
				value: candidate.slackChannelId,
				label: candidate.channelName,
				keywords: [candidate.slackChannelId],
			}))}
			value={selectedChannelId ?? null}
			onValueChange={(channelId) => {
				const candidate = candidates.find((entry) => entry.slackChannelId === channelId);
				if (candidate) {
					onSelect(candidate);
				}
			}}
			disabled={disabled}
		>
			<SelectTrigger
				// A field's label names it; alone, it names itself.
				aria-label={hasText(id) ? undefined : "Slack channel"}
				aria-invalid={invalid}
				icon={
					<ChevronsUpDownIcon
						aria-hidden
						className="size-4 shrink-0 text-muted-foreground opacity-50"
					/>
				}
				className={cn("w-full justify-between font-normal", className)}
			>
				{triggerLabel}
			</SelectTrigger>

			<SelectContent
				align="start"
				alignItemWithTrigger={false}
				className="min-w-72"
				aria-label="Slack channels"
			>
				<SelectInput placeholder="Search channels…" aria-label={ariaLabel} />
				<SelectEmpty>No channels found.</SelectEmpty>
				<SelectList aria-label="Slack channels">
					{candidates.map((candidate) => {
						const disabledReason = getDisabledReason?.(candidate);
						return (
							<SelectItem
								key={candidate.slackChannelId}
								value={candidate.slackChannelId}
								disabled={disabledReason != null}
							>
								<div className="min-w-0 flex-1">
									<div className="flex flex-wrap items-center gap-2">
										<SlackChannel channel={channelInfo(candidate)} register="compact" />
										{renderBadges?.(candidate)}
										{hasText(disabledReason) &&
											!(
												candidate.archived === true &&
												disabledReason === channelState.archived.label
											) && <Badge variant="outline">{disabledReason}</Badge>}
									</div>
									<div className="font-mono text-xs text-muted-foreground">
										{candidate.slackChannelId}
									</div>
								</div>
							</SelectItem>
						);
					})}
				</SelectList>
			</SelectContent>
		</Select>
	);
}
