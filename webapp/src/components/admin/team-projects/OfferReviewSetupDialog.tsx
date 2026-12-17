import { type SubmitEvent, useState } from "react";

import { REVIEWED_BY_LABELS } from "@/components/admin/practice-editor/reviewed-by";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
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
	FieldError,
	FieldLabel,
	FieldLegend,
	FieldSet,
} from "@/components/ui/field";

import {
	isReviewedByHephaestus,
	type TeamProjectRow,
	type TeamReviewPractice,
} from "./team-projects";

export interface OfferReviewSetupDialogProps {
	/** The team that is offered a setup; `null` keeps the dialog closed. */
	team: TeamProjectRow | null;
	/** Every active practice. The dialog lists those that review team work. */
	practices: readonly TeamReviewPractice[];
	pending: boolean;
	/** The server's reason for refusing the offer, shown beside the choice that earned it. */
	error?: string | null;
	onOffer: (team: TeamProjectRow, practiceIds: readonly number[]) => void;
	onClose: () => void;
}

/**
 * Offers a team project a set of practices as its review setup. The admin sees what the offer names before it is
 * sent. A new offer replaces the last setup, and a review that already started keeps its own.
 */
export function OfferReviewSetupDialog({ team, onClose, ...rest }: OfferReviewSetupDialogProps) {
	return (
		<Dialog
			open={team !== null}
			onOpenChange={(open) => {
				if (!open) {
					onClose();
				}
			}}
		>
			{/* Keyed on the team, so a new team never starts with the last team's choice. */}
			{team !== null && <OfferContent key={team.id} team={team} {...rest} />}
		</Dialog>
	);
}

function OfferContent({
	team,
	practices,
	pending,
	error = null,
	onOffer,
}: Omit<OfferReviewSetupDialogProps, "team" | "onClose"> & { team: TeamProjectRow }) {
	const teamPractices = practices.filter((practice) => practice.teamWork);
	const [chosen, setChosen] = useState<ReadonlySet<number>>(
		() =>
			new Set(
				teamPractices
					.filter(
						(practice) =>
							isReviewedByHephaestus(practice) &&
							team.reviewSetup?.practiceSlugs.includes(practice.slug) === true,
					)
					.map((practice) => practice.id),
			),
	);
	const offered = teamPractices.filter((practice) => chosen.has(practice.id));

	function submit(event: SubmitEvent<HTMLFormElement>) {
		event.preventDefault();
		if (offered.length > 0) {
			onOffer(
				team,
				offered.map((practice) => practice.id),
			);
		}
	}

	return (
		<DialogContent data-agent-hidden>
			<DialogForm onSubmit={submit}>
				<DialogHeader>
					<DialogTitle>Offer a review setup to Team {team.name}</DialogTitle>
					<DialogDescription>
						Choose practices that review the same kind of team work. A new offer replaces the team’s
						last setup. A review that already started keeps its setup.
					</DialogDescription>
				</DialogHeader>
				<DialogBody className="py-1">
					{teamPractices.length === 0 ? (
						<p className="text-sm text-muted-foreground">
							No active practice reviews team work yet. Add one in Practice setup first.
						</p>
					) : (
						<FieldSet data-invalid={error !== null}>
							<FieldLegend variant="label">Practices</FieldLegend>
							{teamPractices.map((practice) => (
								<Field key={practice.id} orientation="horizontal">
									<Checkbox
										checked={chosen.has(practice.id)}
										disabled={pending || !isReviewedByHephaestus(practice)}
										onCheckedChange={(checked) =>
											setChosen((current) => {
												const next = new Set(current);
												if (checked) {
													next.add(practice.id);
												} else {
													next.delete(practice.id);
												}
												return next;
											})
										}
									/>
									<FieldContent>
										<FieldLabel>{practice.name}</FieldLabel>
										<FieldDescription>
											Reviewed by {REVIEWED_BY_LABELS[practice.reviewedBy]}
											{isReviewedByHephaestus(practice)
												? "."
												: ". Hephaestus gives no review for it, so it cannot join a setup."}
										</FieldDescription>
									</FieldContent>
								</Field>
							))}
							{error !== null && <FieldError match>{error}</FieldError>}
						</FieldSet>
					)}
					<p className="mt-3 text-sm" aria-live="polite">
						{offered.length === 0
							? "Choose at least one practice."
							: `You offer ${offered.map((practice) => practice.name).join(", ")}.`}
					</p>
				</DialogBody>
				<DialogFooter>
					<DialogClose render={<Button type="button" variant="outline" />}>Cancel</DialogClose>
					<Button type="submit" pending={pending} disabled={offered.length === 0}>
						{team.reviewSetup === undefined ? "Offer review setup" : "Replace review setup"}
					</Button>
				</DialogFooter>
			</DialogForm>
		</DialogContent>
	);
}
