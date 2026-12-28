import type { ReactElement, ReactNode } from "react";

import type { ItemRef } from "@/api/types.gen";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { itemName } from "@/lib/item-kinds";
import type { PanelState } from "@/lib/panel-state";

export interface WorkPageProps {
	state: PanelState<{ item: ItemRef }>;
	back: ReactNode;
	action?: ReactElement;
	metadata?: ReactNode;
	feedback?: ReactNode;
	reviews?: ReactNode;
	history?: ReactNode;
}

export function WorkPage({
	state,
	back,
	action,
	metadata,
	feedback,
	reviews,
	history,
}: WorkPageProps) {
	const item = state.status === "ready" ? state.item : undefined;
	return (
		<PageLayout width="focused">
			<PageHeader
				back={back}
				title={item?.title ?? (item === undefined ? "Work" : itemName(item))}
				description={
					item && (
						<div className="space-y-2">
							<div className="flex flex-wrap gap-x-3 gap-y-1">
								{item.url === undefined ? (
									itemName(item)
								) : (
									<InlineLink href={item.url} external>
										{itemName(item)}
									</InlineLink>
								)}
								{item.container !== undefined && <span>{item.container}</span>}
							</div>
							{metadata}
						</div>
					)
				}
				actions={action}
			/>
			{state.status === "loading" && (
				<div aria-busy="true" className="space-y-2">
					<span className="sr-only">Loading work…</span>
					<Skeleton className="h-14 w-full" />
					<Skeleton className="h-14 w-full" />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert {...state} title="We could not load the work" />
			)}
			{item !== undefined && feedback !== undefined && (
				<Section title="Your feedback">{feedback}</Section>
			)}
			{item !== undefined && reviews !== undefined && <Section title="Reviews">{reviews}</Section>}
			{history}
		</PageLayout>
	);
}
