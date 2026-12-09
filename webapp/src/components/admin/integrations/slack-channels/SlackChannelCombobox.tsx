import { ChevronsUpDownIcon, LockIcon } from "lucide-react";
import type { ReactNode } from "react";

import type { SlackChannelCandidate } from "@tumaet/hephaestus-sdk/generated/types.gen";
import { cn } from "cn";
import { Badge } from "@/components/ui/badge";
import {
	Combobox,
	ComboboxContent,
	ComboboxEmpty,
	ComboboxIcon,
	ComboboxItem,
	ComboboxItemIndicator,
	ComboboxList,
	ComboboxSearchInput,
	ComboboxTrigger,
} from "@/components/ui/combobox";
import { hasText } from "@/lib/text";

export interface SlackChannelComboboxProps {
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

function searchTextOf(candidate: SlackChannelCandidate) {
	return `${candidate.channelName} ${candidate.slackChannelId}`;
}

export function SlackChannelCombobox({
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
}: SlackChannelComboboxProps) {
	const selected = candidates.find((candidate) => candidate.slackChannelId === selectedChannelId);
	const selectedLabel = selected?.channelName ?? selectedChannelName;

	let triggerLabel: ReactNode;
	if (hasText(selectedLabel)) {
		triggerLabel = <span className="truncate">#{selectedLabel}</span>;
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
		<Combobox
			items={candidates}
			value={selected ?? null}
			onValueChange={(candidate) => {
				if (candidate) {
					onSelect(candidate);
				}
			}}
			disabled={disabled}
			itemToSearchText={searchTextOf}
			itemToStringLabel={(candidate) => candidate.channelName}
		>
			<ComboboxTrigger
				id={id}
				aria-invalid={invalid}
				className={cn("w-full justify-between font-normal", className)}
			>
				{/* The visible value stays in the name, so a voice command that reads it finds the control. */}
				{!hasText(id) && <span className="sr-only">Slack channel </span>}
				{triggerLabel}
				<ComboboxIcon>
					<ChevronsUpDownIcon className="size-4 shrink-0 opacity-50" />
				</ComboboxIcon>
			</ComboboxTrigger>

			<ComboboxContent align="start" className="min-w-72" aria-label="Slack channels">
				<ComboboxSearchInput placeholder="Search channels…" aria-label={ariaLabel} />
				<ComboboxEmpty>No channels found.</ComboboxEmpty>
				<ComboboxList aria-label="Slack channels">
					{(candidate: SlackChannelCandidate) => {
						const disabledReason = getDisabledReason?.(candidate);
						return (
							<ComboboxItem
								key={candidate.slackChannelId}
								value={candidate}
								disabled={disabledReason != null}
							>
								<div className="min-w-0 flex-1">
									<div className="flex flex-wrap items-center gap-2">
										<span className="truncate font-medium">#{candidate.channelName}</span>
										{candidate.privateChannel === true && (
											<LockIcon className="size-3.5" role="img" aria-label="Private" />
										)}
										{renderBadges?.(candidate)}
										{hasText(disabledReason) && <Badge variant="outline">{disabledReason}</Badge>}
									</div>
									<div className="font-mono text-xs text-muted-foreground">
										{candidate.slackChannelId}
									</div>
								</div>
								<ComboboxItemIndicator />
							</ComboboxItem>
						);
					}}
				</ComboboxList>
			</ComboboxContent>
		</Combobox>
	);
}
