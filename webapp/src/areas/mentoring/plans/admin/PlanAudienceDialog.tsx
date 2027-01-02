import { type SubmitEvent, useId, useState } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";

import type { MentoringPlan } from "@/api/types.gen";
import { FacetMultiSelect } from "@/components/patterns/results/FacetMultiSelect";
import { RemovableToken } from "@/components/patterns/results/RemovableToken";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import {
	Dialog,
	DialogBody,
	DialogClose,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogForm,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldLabel,
	FieldLegend,
	FieldSet,
	FieldTitle,
} from "@/components/ui/field";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { Skeleton } from "@/components/ui/skeleton";
import type { ProviderReference } from "@/domain/items/item-reference";
import { group, writeSentence, sentence } from "@/domain/items/phrasing";
import { RefGroup } from "@/domain/items/RefGroup";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";
import type { PanelState } from "@/lib/panel-state";
import { nameOrder } from "@/lib/text";

type Audience = MentoringPlan["audience"];

/** A current member of the workspace. */
export interface PlanMember {
	accountId: string;
	name: string;
	identities: readonly ProviderReference[];
	/** Has signed in to Hephaestus. A plan can be for somebody who has not. */
	signedIn: boolean;
}

/** Facet search and selected names must include every disclosed identity. */
export function memberLabel({
	accountId,
	name,
	identities,
}: Pick<PlanMember, "accountId" | "name" | "identities">) {
	const visible = identities.filter(isVisibleReference);
	const fallback = `Member ${accountId}`;
	const details =
		visible.length === 0 ? fallback : writeSentence(sentence(group(visible, { level: "placed" })));
	return {
		label: `${name} (${details})`,
		content: (
			<>
				{name}{" "}
				<span className="text-xs text-muted-foreground">
					{visible.length === 0 ? (
						fallback
					) : (
						<RefGroup items={visible} level="placed" interactive={false} />
					)}
				</span>
			</>
		),
	};
}

export interface PlanAudienceDialogProps {
	/** The plan whose people are being chosen; `null` keeps the dialog closed. */
	plan: Pick<MentoringPlan, "id" | "audience" | "people" | "status"> | null;
	members: PanelState<{ members: readonly PlanMember[] }>;
	pending: boolean;
	/** Why the server refused the last try. */
	error?: unknown;
	/** The last try was refused because the plan had changed. `plan` holds its state now. */
	changedElsewhere?: boolean;
	onSave: (audience: Audience, accountIds: string[]) => void;
	onClose: () => void;
}

/** The most people one plan names: `SetMentoringPlanAudienceRequestDTO`. */
const MOST_PEOPLE = 500;

/** Chooses who a plan is for. A change counts at once, because the people are not part of the draft. */
export function PlanAudienceDialog({ plan, onClose, ...rest }: PlanAudienceDialogProps) {
	return (
		<Dialog
			open={plan !== null}
			onOpenChange={(open) => {
				if (!open && !rest.pending) {
					onClose();
				}
			}}
		>
			{plan !== null && <AudienceContent key={plan.id} plan={plan} {...rest} />}
		</Dialog>
	);
}

function audienceText({ audience, people }: Pick<MentoringPlan, "audience" | "people">): string {
	if (audience === "WORKSPACE") {
		return "The plan is for the whole workspace now.";
	}
	return people.length === 1
		? "The plan is for 1 named person now."
		: `The plan is for ${people.length} named people now.`;
}

function AudienceContent({
	plan,
	members,
	pending,
	error,
	changedElsewhere = false,
	onSave,
}: Omit<PlanAudienceDialogProps, "plan" | "onClose"> & {
	plan: NonNullable<PlanAudienceDialogProps["plan"]>;
}) {
	const id = useId();
	const [audience, setAudience] = useState(plan.audience);
	const [chosen, setChosen] = useState<readonly string[]>(() =>
		plan.people.map((person) => person.accountId),
	);
	const known = members.status === "ready" ? members.members : [];
	// Somebody whom the plan names can have left the member list, and must stay visible to be removed.
	const names = new Map([
		...plan.people.map((person): [string, string] => [person.accountId, person.name]),
		...known.map((member): [string, string] => [member.accountId, member.name]),
	]);
	const options = [...known]
		.sort((one, other) => nameOrder.compare(one.name, other.name))
		.map((member) => ({ value: member.accountId, ...memberLabel(member) }));
	const labels = new Map(options.map(({ value, label, content }) => [value, { label, content }]));
	function labelOf(accountId: string) {
		const name = names.get(accountId) ?? "Unknown member";
		const shared = chosen.some((other) => other !== accountId && names.get(other) === name);
		if (!shared) {
			return { label: name };
		}
		return labels.get(accountId) ?? { label: `${name} (Member ${accountId})` };
	}
	const named = audience === "NAMED_PEOPLE";
	const tooMany = named && chosen.length > MOST_PEOPLE;
	const nobody = named && chosen.length === 0 && plan.status === "PUBLISHED";

	function submit(event: SubmitEvent<HTMLFormElement>) {
		event.preventDefault();
		if (!pending && !tooMany && !nobody) {
			onSave(audience, named ? [...chosen] : []);
		}
	}

	return (
		<DialogContent data-agent-hidden showCloseButton={!pending} className="sm:max-w-lg">
			<DialogForm onSubmit={submit}>
				<DialogHeader>
					<DialogTitle>Change who the plan is for</DialogTitle>
					<DialogDescription>
						{plan.status === "PUBLISHED"
							? "The plan is published, so your change counts at once."
							: "Your change is saved at once. It counts for people when the plan is published."}
					</DialogDescription>
				</DialogHeader>
				<DialogBody className="space-y-4 py-1">
					<FieldSet>
						<FieldLegend variant="label">The plan is for</FieldLegend>
						<RadioGroup value={audience} onValueChange={setAudience} disabled={pending}>
							<AudienceOption
								id={`${id}-workspace`}
								value="WORKSPACE"
								title="The whole workspace"
								description="Every member, also those who join later."
							/>
							<AudienceOption
								id={`${id}-named`}
								value="NAMED_PEOPLE"
								title="Named people"
								description="Only the members that you choose."
							/>
						</RadioGroup>
					</FieldSet>
					{named && (
						<>
							{members.status === "loading" && (
								<LoadingRegion label="Loading members">
									<Skeleton className="h-8 w-full" />
								</LoadingRegion>
							)}
							{members.status === "error" && (
								<QueryErrorAlert
									title="We could not load the members"
									retrySubject="members"
									error={members.error}
									pending={members.pending}
									onRetry={members.onRetry}
								/>
							)}
							{members.status === "ready" && (
								<FacetMultiSelect
									variant="field"
									title="Members"
									options={options}
									// People who are not in the list keep their place beside a new choice.
									selected={chosen}
									onChange={(values) =>
										setChosen((current) => [
											...current.filter((accountId) => !labels.has(accountId)),
											...values.filter((accountId) => labels.has(accountId)),
										])
									}
									disabled={pending}
									emptyLabel="This workspace has no members yet."
								/>
							)}
							{chosen.length > 0 && (
								<ul aria-label="Chosen people" className="flex flex-wrap gap-2">
									{chosen.map((accountId) => {
										const selected = labelOf(accountId);
										return (
											<li key={accountId}>
												<RemovableToken
													{...selected}
													removeLabel={`Remove ${selected.label}`}
													disabled={pending}
													onRemove={() =>
														setChosen((current) => current.filter((other) => other !== accountId))
													}
												/>
											</li>
										);
									})}
								</ul>
							)}
							<p aria-live="polite" className="text-sm text-muted-foreground">
								{tooMany &&
									`One plan can name at most ${MOST_PEOPLE} people. You chose ${chosen.length}.`}
								{nobody && "Choose at least one person, or withdraw the plan first."}
							</p>
						</>
					)}
					<AlertRegion>
						{changedElsewhere && (
							<Alert variant="warning">
								<AlertTitle>Somebody changed this plan while you chose</AlertTitle>
								<AlertDescription>
									{audienceText(plan)} Your choice here is not saved yet. Check it, then save again.
								</AlertDescription>
							</Alert>
						)}
					</AlertRegion>
					{error != null && (
						<QueryErrorAlert title="We could not save who the plan is for" error={error} />
					)}
				</DialogBody>
				<DialogFooter>
					<DialogClose render={<Button type="button" variant="outline" disabled={pending} />}>
						Cancel
					</DialogClose>
					<Button type="submit" pending={pending} disabled={tooMany || nobody}>
						{pending ? "Saving…" : "Save people"}
					</Button>
				</DialogFooter>
			</DialogForm>
		</DialogContent>
	);
}

function AudienceOption({
	id,
	value,
	title,
	description,
}: {
	id: string;
	value: Audience;
	title: string;
	description: string;
}) {
	return (
		<FieldLabel htmlFor={id}>
			<Field orientation="horizontal">
				<RadioGroupItem id={id} value={value} aria-labelledby={`${id}-title`} />
				<FieldContent>
					<FieldTitle id={`${id}-title`}>{title}</FieldTitle>
					<FieldDescription>{description}</FieldDescription>
				</FieldContent>
			</Field>
		</FieldLabel>
	);
}
