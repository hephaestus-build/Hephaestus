import type { VisibleReference } from "@/api/types.gen";
import { byProvider } from "@/domain/integrations/registry";
import { ItemReference, ItemScope } from "@/domain/items/ItemReference";
import { describeText, referenceScope } from "@/domain/items/ladder";

import { Button } from "@/components/ui/button";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemTitle,
} from "@/components/ui/item";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";

/**
 * Accounts of people, one row each with its tool and one action. Somebody with accounts in several
 * tools can have a row for each, so each row names its tool: the reference does, and the row does for
 * an account that the reader cannot open.
 */
export function AccountRows({
	rows,
	action,
	pending,
	onAction,
}: {
	rows: readonly { id: string; reference: VisibleReference }[];
	/** The label of the button on each row. */
	action: string;
	/** The row whose change is out. No other change starts before it is done. */
	pending?: string;
	onAction: (id: string) => void;
}) {
	const references = rows.map(({ reference }) => reference);
	const scope = referenceScope(references);
	return (
		<ItemScope items={references}>
			<ItemGroup variant="outline" render={<ul />}>
				{rows.map(({ id, reference }) => (
					<Item key={id} render={<li />} variant="row">
						<ItemContent>
							{/* The reference measures its own width, so the title must not shrink to its content. */}
							<ItemTitle className="w-full">
								<ItemReference to={reference} level="placed" />
							</ItemTitle>
							{!isAvailableReference(reference) && (
								<ItemDescription>{byProvider.get(reference.origin.provider)?.name}</ItemDescription>
							)}
						</ItemContent>
						{isAvailableReference(reference) && (
							<ItemActions>
								<Button
									aria-label={`${action} ${describeText(reference, "placed", undefined, scope)}`}
									pending={pending === id}
									variant="outline"
									size="sm"
									disabled={pending !== undefined}
									focusableWhenDisabled
									onClick={() => onAction(id)}
								>
									{action}
								</Button>
							</ItemActions>
						)}
					</Item>
				))}
			</ItemGroup>
		</ItemScope>
	);
}

export function AccountRowsLoading({ label }: { label: string }) {
	return (
		<LoadingRegion label={label}>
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
	);
}
