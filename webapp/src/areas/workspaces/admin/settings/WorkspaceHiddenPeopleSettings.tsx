import { Link } from "@tanstack/react-router";
import { Section } from "@/components/patterns/page/Section";
import { LoadingRegion } from "@/components/ui/loading-region";
import { teamSetupLabel } from "@/integrations/items/team-noun";
import { isAvailableReference } from "@/lib/item-reference";

import type { UserInfo } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { describeText, referenceScope } from "@/integrations/items/ladder";

import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { ItemGroup, Item, ItemActions, ItemContent, ItemTitle } from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

export type WorkspaceHiddenPeopleState = PanelState<{
	people: readonly Pick<UserInfo, "id" | "reference">[];
	/** Set when the latest read failed, so `people` are the last known ones. */
	refreshFailure?: RefreshFailure;
}>;

export interface WorkspaceHiddenPeopleSettingsProps {
	workspaceSlug: string;
	state: WorkspaceHiddenPeopleState;
	/** The person being shown again, if any. */
	restoring: number | undefined;
	onShowAgain: (userId: number) => void;
}

/**
 * The one place to show again a person without a membership whom an admin hid: they have no account
 * here to show themselves with, and no row under Members. Members and teams are shown again on the
 * page that hides them, so this names those pages instead of copying their controls.
 */
export function WorkspaceHiddenPeopleSettings({
	workspaceSlug,
	state,
	restoring,
	onShowAgain,
}: WorkspaceHiddenPeopleSettingsProps) {
	const references = state.status === "ready" ? state.people.map(({ reference }) => reference) : [];
	const scope = referenceScope(references);
	return (
		<Section
			size="lg"
			title="Hidden people"
			description={
				<>
					Hidden nonmembers stay out of Work and the public activity page until you show them again.
					Manage members in{" "}
					<InlineLink
						render={<Link to="/w/$workspaceSlug/admin/members" params={{ workspaceSlug }} />}
					>
						Members
					</InlineLink>{" "}
					and teams, groups, repositories and projects in{" "}
					<InlineLink
						render={<Link to="/w/$workspaceSlug/admin/teams" params={{ workspaceSlug }} />}
					>
						{teamSetupLabel}
					</InlineLink>
					.
				</>
			}
		>
			{state.status === "loading" && (
				<LoadingRegion label="Loading hidden people…">
					<ItemGroup variant="outline" render={<ul />}>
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
				</LoadingRegion>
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
				<QueryErrorAlert title="Hidden people may be out of date" {...state.refreshFailure} />
			)}
			{state.status === "ready" && state.people.length === 0 && (
				<p className="text-sm text-muted-foreground">No hidden nonmembers.</p>
			)}
			{state.status === "ready" && state.people.length > 0 && (
				<ItemScope items={references}>
					<ItemGroup variant="outline" render={<ul />}>
						{state.people.map((person) => (
							<Item key={person.id} render={<li />} variant="row">
								<ItemContent>
									<ItemTitle>
										<ItemReference to={person.reference} level="placed" />
									</ItemTitle>
								</ItemContent>
								{isAvailableReference(person.reference) && (
									<ItemActions>
										<Button
											aria-label={`Show again ${describeText(person.reference, "placed", undefined, scope)}`}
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
								)}
							</Item>
						))}
					</ItemGroup>
				</ItemScope>
			)}
		</Section>
	);
}
