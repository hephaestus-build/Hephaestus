import type { ActivityLastWork } from "@/api/types.gen";
import { MetaRow } from "@/components/patterns/content/MetaRow";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { InlineLink } from "@/components/ui/inline-link";
import { type ProviderType, workReference } from "@/lib/provider/provider-terms";

import { goneWork } from "./activity-kind-defs";
import { workStateVisual } from "./work-state-defs";

export interface PersonLastWorkProps {
	lastWork: ActivityLastWork;
	providerType: ProviderType;
}

/**
 * The pull request or issue that a person worked on last in the period, as a link to it at the
 * provider, with where it is and when that was. Work that is gone from the provider keeps its time.
 * On a phone it takes the room that the page and the pinned name leave in the table.
 */
export function PersonLastWork({
	lastWork: { work, occurredAt },
	providerType,
}: PersonLastWorkProps) {
	const state = work && workStateVisual(work, providerType);
	return (
		<div className="flex w-[calc(100vw-14.5rem)] items-start gap-1.5 sm:w-72 sm:gap-2">
			{state && (
				<state.icon
					size={16}
					aria-label={state.label}
					className={`mt-0.5 shrink-0 ${state.colorClass}`}
				/>
			)}
			<div className="min-w-0 flex-1">
				{work ? (
					<InlineLink href={work.htmlUrl} external className="wrap-anywhere whitespace-normal">
						<span className="line-clamp-3 text-pretty sm:line-clamp-2">{work.title}</span>
					</InlineLink>
				) : (
					<span className="whitespace-normal text-muted-foreground">
						{goneWork([], providerType)}
					</span>
				)}
				<MetaRow
					className="text-xs wrap-anywhere whitespace-normal text-muted-foreground"
					captions={[
						work && workReference(providerType, work),
						<RelativeTime key="time" value={occurredAt} />,
					]}
				/>
			</div>
		</div>
	);
}
