import { useId, useState } from "react";

import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import {
	Card,
	CardContent,
	CardDescription,
	CardFooter,
	CardHeader,
	CardTitle,
} from "@/components/ui/card";
import { Checkbox } from "@/components/ui/checkbox";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldGroup,
	FieldLabel,
	FieldLegend,
	FieldSet,
} from "@/components/ui/field";
import { Skeleton } from "@/components/ui/skeleton";
import { cadenceText, type FirstAgreementItem } from "@/lib/first-agreement";

export type FirstAgreementCardState =
	| { status: "loading" }
	| { status: "error"; error: unknown; onRetry: () => void; pending: boolean }
	| {
			status: "ready";
			/** Only the items whose condition holds. `[]` says that nothing fits now. */
			items: readonly FirstAgreementItem[];
			/** The answer in flight. */
			pending?: "save" | "decline";
			/** The last answer failed, and nothing was answered. */
			failed?: unknown;
	  };

export interface FirstAgreementCardProps {
	state: FirstAgreementCardState;
	/** Writes every ticked item, then answers the card. */
	onSave: (accepted: readonly FirstAgreementItem[]) => void;
	/** Answers the card with nothing ticked. */
	onDecline: () => void;
}

/**
 * The choices Hephaestus offers after it helped once: each item starts unticked, and one save writes
 * every ticked item. **Not now** declines them all. Our work opens the card again.
 */
export function FirstAgreementCard({ state, onSave, onDecline }: FirstAgreementCardProps) {
	const titleId = useId();
	return (
		<Card aria-labelledby={titleId} role="region">
			<CardHeader>
				<CardTitle id={titleId} role="heading" aria-level={2}>
					What Hephaestus can do next
				</CardTitle>
				<CardDescription>Tick what you want. Nothing starts until you save.</CardDescription>
			</CardHeader>
			{state.status === "loading" && (
				<CardContent className="space-y-2">
					<Skeleton className="h-4 w-40" />
					<Skeleton className="h-10 w-full" />
				</CardContent>
			)}
			{state.status === "error" && (
				<CardContent>
					<QueryErrorAlert
						title="We could not load your choices"
						error={state.error}
						onRetry={state.onRetry}
						pending={state.pending}
					/>
				</CardContent>
			)}
			{state.status === "ready" &&
				(state.items.length === 0 ? (
					<CardContent>
						<p className="text-muted-foreground">
							Nothing to choose right now. Hephaestus offers a choice here when it fits your work.
						</p>
					</CardContent>
				) : (
					<FirstAgreementForm state={state} onSave={onSave} onDecline={onDecline} />
				))}
		</Card>
	);
}

type Ready = Extract<FirstAgreementCardState, { status: "ready" }>;

function FirstAgreementForm({
	state,
	onSave,
	onDecline,
}: Omit<FirstAgreementCardProps, "state"> & { state: Ready }) {
	const id = useId();
	const [ticked, setTicked] = useState<ReadonlySet<FirstAgreementItem["kind"]>>(new Set());
	const { items, pending, failed } = state;
	const busy = pending !== undefined;
	const accepted = items.filter((item) => ticked.has(item.kind));
	return (
		<form
			className="contents"
			onSubmit={(event) => {
				event.preventDefault();
				if (accepted.length > 0 && !busy) {
					onSave(accepted);
				}
			}}
		>
			<CardContent className="space-y-4">
				<FieldSet>
					<FieldLegend className="sr-only">Choices</FieldLegend>
					<FieldGroup>
						{items.map((item) => (
							<Field key={item.kind} orientation="horizontal">
								<Checkbox
									id={`${id}-${item.kind}`}
									checked={ticked.has(item.kind)}
									disabled={busy}
									onCheckedChange={(checked) => {
										const next = new Set(ticked);
										if (checked) {
											next.add(item.kind);
										} else {
											next.delete(item.kind);
										}
										setTicked(next);
									}}
								/>
								<FieldContent>
									<FieldLabel htmlFor={`${id}-${item.kind}`}>{ITEM_TITLE[item.kind]}</FieldLabel>
									<FieldDescription>{itemDescription(item)}</FieldDescription>
								</FieldContent>
							</Field>
						))}
					</FieldGroup>
				</FieldSet>
				{failed !== undefined && (
					<QueryErrorAlert title="We could not save your choices" error={failed} />
				)}
			</CardContent>
			<CardFooter className="flex flex-wrap gap-2">
				<Button type="submit" disabled={accepted.length === 0} pending={pending === "save"}>
					{pending === "save" ? "Saving…" : "Save"}
				</Button>
				<Button
					type="button"
					variant="outline"
					disabled={pending === "save"}
					pending={pending === "decline"}
					onClick={onDecline}
				>
					Not now
				</Button>
			</CardFooter>
		</form>
	);
}

const ITEM_TITLE: Record<FirstAgreementItem["kind"], string> = {
	"weekly-reflection": "Weekly reflection",
};

function itemDescription({ schedule }: FirstAgreementItem): string {
	const when = cadenceText(schedule);
	return `${when.charAt(0).toUpperCase()}${when.slice(1)}, Hephaestus names one change in your week's work and asks you one question. You can change the time, pause it or stop it later in Check-ins on Our work.`;
}
