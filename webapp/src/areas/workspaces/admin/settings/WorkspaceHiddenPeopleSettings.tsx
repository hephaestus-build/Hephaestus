import { Link } from "@tanstack/react-router";
import { Section } from "@/components/patterns/page/Section";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { LoadingRegion } from "@/components/ui/loading-region";
import { isAvailableReference } from "@/lib/item-reference";

import type { Person } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { describeText, referenceScope } from "@/integrations/items/ladder";
import { byProvider } from "@/integrations/registry";

import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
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
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

/** `refreshFailure` is set when the latest read failed, so `people` are the last known ones. */
export type WorkspaceHiddenPeopleState = PanelState<
	{ people: readonly Pick<Person, "key" | "accounts">[] } & MorePages
>;

export interface WorkspaceHiddenPeopleSettingsProps {
	workspaceSlug: string;
	state: WorkspaceHiddenPeopleState;
	/** The person being shown again, if any. */
	restoring: string | undefined;
	onShowAgain: (personKey: string) => void;
}

/**
 * The one place to show again a person without a membership whom an admin hid: they have no account
 * here to show themselves with, and no row under Members. Members and teams are shown again on the
 * page that hides them, so this names those pages instead of copying their controls. Somebody with
 * accounts in several tools has a row for each, so each row names its tool.
 */
export function WorkspaceHiddenPeopleSettings({
	workspaceSlug,
	state,
	restoring,
	onShowAgain,
}: WorkspaceHiddenPeopleSettingsProps) {
	const rows =
		state.status === "ready"
			? state.people.flatMap(({ key, accounts }) =>
					accounts.slice(0, 1).map(({ reference }) => ({ key, reference })),
				)
			: [];
	const references = rows.map(({ reference }) => reference);
	const scope = referenceScope(references);
	return (
		<Section
			size="lg"
			title="Hidden people"
			description={
				<>
					Hidden nonmembers stay out of Work until you show them again. Manage members in{" "}
					<InlineLink
						render={<Link to="/w/$workspaceSlug/admin/members" params={{ workspaceSlug }} />}
					>
						Members
					</InlineLink>{" "}
					and teams and groups in{" "}
					<InlineLink render={<Link to="/w/$workspaceSlug/people" params={{ workspaceSlug }} />}>
						People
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
			{state.status === "ready" && rows.length === 0 && !state.hasMore && (
				<p className="text-sm text-muted-foreground">No hidden nonmembers.</p>
			)}
			{rows.length > 0 && (
				<ItemScope items={references}>
					<ItemGroup variant="outline" render={<ul />}>
						{rows.map(({ key, reference }) => (
							<Item key={key} render={<li />} variant="row">
								<ItemContent>
									<ItemTitle>
										<ItemReference to={reference} level="placed" />
									</ItemTitle>
									<ItemDescription>
										{byProvider.get(reference.origin.provider)?.name}
									</ItemDescription>
								</ItemContent>
								{isAvailableReference(reference) && (
									<ItemActions>
										<Button
											aria-label={`Show again ${describeText(reference, "placed", undefined, scope)}`}
											pending={restoring === key}
											variant="outline"
											size="sm"
											disabled={restoring !== undefined}
											focusableWhenDisabled
											onClick={() => onShowAgain(key)}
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
			{state.status === "ready" && <LoadMore {...state} items="more hidden people" loadOnPress />}
		</Section>
	);
}
