import { cn } from "cn";
import type { Reviewer } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";

import { ItemReference } from "@/integrations/items/ItemReference";
import { describeText, referenceScope } from "@/integrations/items/ladder";
import { ACTIVITY_TONES } from "./activity-tones";
import { UNKNOWN_REVIEWER_STATE_DEF, REVIEWER_STATE_DEFS } from "./work-state-defs";

import { useArtwork } from "@/integrations/registry";
import { isAvailableReference } from "@/lib/item-reference";

function Verdict({ person }: { person: Reviewer }) {
	const def = definitionFor(REVIEWER_STATE_DEFS, person.state, UNKNOWN_REVIEWER_STATE_DEF);
	const { reference } = person.user;
	const provider = isAvailableReference(reference) ? reference.origin.provider : undefined;
	const native = useArtwork(provider)?.state?.("scm.pull_request_review", person.state);
	const Icon = native?.icon ?? def.icon;
	return <Icon size={12} className={cn("shrink-0", native?.ink ?? ACTIVITY_TONES[def.tone])} />;
}

const SHOWN = 4;

/** The stack keeps each recorded verdict with its reviewer, including reviewers in the overflow. */
export function PeopleStack({ people }: { people: readonly Reviewer[] }) {
	const scope = referenceScope(people.map((person) => person.user.reference));
	function describe(person: Reviewer) {
		const name = describeText(person.user.reference, "placed", undefined, scope);
		return `${name} ${definitionFor(REVIEWER_STATE_DEFS, person.state, UNKNOWN_REVIEWER_STATE_DEF).label}`;
	}
	const shown = people.slice(0, SHOWN);
	const rest = people.slice(SHOWN);
	return (
		<ul aria-label="Reviewers" className="flex min-w-0 flex-wrap items-center gap-1.5">
			{shown.map((person) => (
				<li key={person.user.id} className="flex">
					<Tooltip>
						<TooltipTrigger
							render={<span role="img" aria-label={describe(person)} />}
							className="relative flex"
						>
							<ItemReference to={person.user.reference} level="mark" interactive={false} />
							<span
								aria-hidden
								className="absolute -right-1.5 -bottom-1.5 flex size-3.5 items-center justify-center rounded-full bg-card"
							>
								<Verdict person={person} />
							</span>
						</TooltipTrigger>
						<TooltipContent>{describe(person)}</TooltipContent>
					</Tooltip>
				</li>
			))}
			{rest.length > 0 && (
				<li className="flex">
					<Tooltip>
						<TooltipTrigger
							render={
								<span
									role="img"
									aria-label={`and ${rest.map((person) => describe(person)).join(", ")}`}
								/>
							}
							className="flex h-6 min-w-6 items-center justify-center px-1 text-xs"
						>
							<span className="text-muted-foreground tabular-nums">+{rest.length}</span>
						</TooltipTrigger>
						<TooltipContent>{rest.map((person) => describe(person)).join(", ")}</TooltipContent>
					</Tooltip>
				</li>
			)}
		</ul>
	);
}
