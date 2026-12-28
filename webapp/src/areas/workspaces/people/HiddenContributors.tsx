import { Section } from "@/components/patterns/page/Section";

import type { UserInfo } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { PersonAvatar } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import {
	ItemGroup,
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemTitle,
} from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

export type WorkspaceHiddenPeopleState = PanelState<{
	people: readonly Pick<UserInfo, "id" | "login" | "name" | "avatarUrl">[];
	/** Set when the latest read failed, so `people` are the last known ones. */
	refreshFailure?: RefreshFailure;
}>;

export interface HiddenContributorsProps {
	state: WorkspaceHiddenPeopleState;
	/** The person being shown again, if any. */
	restoring: number | undefined;
	onShowAgain: (userId: number) => void;
}

export function HiddenContributors({ state, restoring, onShowAgain }: HiddenContributorsProps) {
	return (
		<Section
			title="Hidden contributors"
			description={
				<>
					Hidden nonmembers stay out of Work and the public activity page until you show them again.
				</>
			}
		>
			{state.status === "loading" && (
				<ItemGroup variant="outline" render={<ul />} aria-busy="true" aria-hidden="true">
					<Item render={<li />} variant="row">
						<Skeleton className="size-8 rounded-full" />
						<ItemContent>
							<Skeleton className="h-4 w-32" />
							<Skeleton className="h-3 w-20" />
						</ItemContent>
						<ItemActions>
							<Skeleton className="h-8 w-24" />
						</ItemActions>
					</Item>
				</ItemGroup>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					error={state.error}
					title="We could not load hidden people"
					onRetry={state.onRetry}
					pending={state.pending}
				/>
			)}
			{state.status === "ready" && state.refreshFailure !== undefined && (
				<QueryErrorAlert title="Hidden contributors may be out of date" {...state.refreshFailure} />
			)}
			{state.status === "ready" && state.people.length === 0 && (
				<p className="text-sm text-muted-foreground">No hidden nonmembers.</p>
			)}
			{state.status === "ready" && state.people.length > 0 && (
				<ItemGroup variant="outline" render={<ul />}>
					{state.people.map((person) => (
						<Item key={person.id} render={<li />} variant="row">
							<PersonAvatar person={person} />
							<ItemContent>
								<ItemTitle>{person.name}</ItemTitle>
								<ItemDescription>{person.login}</ItemDescription>
							</ItemContent>
							<ItemActions>
								<Button
									pending={restoring === person.id}
									variant="outline"
									size="sm"
									disabled={restoring !== undefined}
									focusableWhenDisabled
									onClick={() => onShowAgain(person.id)}
								>
									Show again
								</Button>
							</ItemActions>
						</Item>
					))}
				</ItemGroup>
			)}
		</Section>
	);
}
