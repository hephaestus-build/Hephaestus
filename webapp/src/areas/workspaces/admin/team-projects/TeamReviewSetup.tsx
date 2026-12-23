import { REVIEWED_BY_LABELS } from "@/areas/practices/admin/practice-editor/reviewed-by";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";

import {
	isReviewedByHephaestus,
	type TeamReviewPractice,
	type TeamReviewSetupRow,
} from "./team-projects";

export interface TeamReviewSetupProps {
	teamName: string;
	/** Absent while the team has none. */
	setup?: TeamReviewSetupRow;
	/** Every practice in use, to name the setup's practices and show who reviews each. */
	practices: readonly TeamReviewPractice[];
	/** Opens the offer. A new offer replaces the setup. */
	onOffer: () => void;
	/** Asks before the setup is withdrawn; see `WithdrawReviewSetupDialog`. */
	onWithdraw: () => void;
	/** A change to this team is in flight. */
	pending?: boolean;
}

/**
 * The review setup a team project is offered: the practices that review its work, each by name with who reviews it.
 * A practice that is stopped, or that People or Nobody review, stays in the setup, and says it gets no review from Hephaestus.
 */
export function TeamReviewSetup({
	teamName,
	setup,
	practices,
	onOffer,
	onWithdraw,
	pending = false,
}: TeamReviewSetupProps) {
	const named = setup?.practiceSlugs.map((slug) => ({
		slug,
		practice: practices.find((practice) => practice.slug === slug),
	}));
	// A practice the list lacks is not known to be stopped, so it never makes the setup look stopped.
	const noneReviewed =
		named !== undefined &&
		named.every(({ practice }) => practice !== undefined && !isReviewedByHephaestus(practice));
	return (
		<section aria-label={`Review setup of Team ${teamName}`} className="flex flex-col gap-2">
			<h3 className="text-sm font-medium">Review setup</h3>
			{named === undefined ? (
				<p className="text-sm text-muted-foreground">
					No review setup. Offer practices, so members can submit this team’s work for review.
				</p>
			) : (
				<>
					<ul
						aria-label={`Practices in the review setup of Team ${teamName}`}
						className="flex flex-col gap-2"
					>
						{named.map(({ slug, practice }) => (
							<li key={slug} className="flex flex-col gap-1 text-sm">
								<div className="flex flex-wrap items-center gap-2">
									<span className="min-w-0 truncate font-medium">{practice?.name ?? slug}</span>
									{practice !== undefined && (
										<Badge variant={isReviewedByHephaestus(practice) ? "outline" : "warning"}>
											{practice.stopped
												? "Stopped"
												: `Reviewed by ${REVIEWED_BY_LABELS[practice.reviewedBy]}`}
										</Badge>
									)}
								</div>
								{practice !== undefined && !isReviewedByHephaestus(practice) && (
									<p className="text-muted-foreground">
										Hephaestus gives no review for this practice. A review request skips it.
									</p>
								)}
							</li>
						))}
					</ul>
					{noneReviewed && (
						<p className="text-sm text-warning">
							Hephaestus reviews none of these practices, so a review request is refused.
						</p>
					)}
				</>
			)}
			<div className="flex flex-wrap gap-2" data-agent-hidden>
				<Button variant="outline" size="sm" disabled={pending} onClick={onOffer}>
					{setup === undefined ? "Offer a review setup" : "Replace review setup"}
				</Button>
				{setup !== undefined && (
					<Button variant="ghost" size="sm" disabled={pending} onClick={onWithdraw}>
						Withdraw review setup
					</Button>
				)}
			</div>
		</section>
	);
}
