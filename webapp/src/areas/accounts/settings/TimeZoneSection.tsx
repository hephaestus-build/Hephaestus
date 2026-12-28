import { useId } from "react";

import { TimeZoneSelect } from "@/components/patterns/forms/TimeZoneSelect";
import { Section } from "@/components/patterns/page/Section";
import { Button } from "@/components/ui/button";
import {
	FieldGroup,
	Field,
	FieldContent,
	FieldDescription,
	FieldLabel,
} from "@/components/ui/field";
import { Skeleton } from "@/components/ui/skeleton";
import { Spinner } from "@/components/ui/spinner";
import { timeZoneLabel } from "@/lib/dates";
import { usePendingSpinner } from "@/lib/use-pending-spinner";

export interface TimeZoneSectionProps {
	/** The account's saved IANA time zone. Absent means none is saved, and Hephaestus uses UTC. */
	timeZone?: string;
	/** The zone this browser reports. It is offered, never saved on its own. */
	suggestedTimeZone: string;
	zones: readonly string[];
	loading?: boolean;
	pending?: boolean;
	/** The last save failed. */
	saveFailed?: boolean;
	onChangeTimeZone: (timeZone: string) => void;
}

/** The zone for the dates in the conversation and in a role-change email. */
export function TimeZoneSection({
	timeZone,
	suggestedTimeZone,
	zones,
	loading = false,
	pending = false,
	saveFailed = false,
	onChangeTimeZone,
}: TimeZoneSectionProps) {
	const id = useId();
	const showSpinner = usePendingSpinner(pending);
	const busy = pending || showSpinner;
	const suggestion = timeZoneLabel(suggestedTimeZone);
	const offerSuggestion = timeZone === undefined && suggestedTimeZone !== "UTC";
	return (
		<Section
			title="Time zone"
			size="lg"
			aria-busy={loading || pending}
			actions={
				<p role="status" className="flex items-center gap-2 text-sm text-muted-foreground">
					{showSpinner && (
						<>
							<Spinner />
							Saving…
						</>
					)}
				</p>
			}
			description="Conversations and role change emails use this time zone. The default is UTC."
		>
			{loading ? (
				<div className="space-y-2" aria-hidden>
					<Skeleton className="h-4 w-32" />
					<Skeleton className="h-10 w-full" />
				</div>
			) : (
				<>
					<FieldGroup>
						<Field orientation="responsive">
							<FieldContent>
								<FieldLabel htmlFor={`${id}-zone`}>Time zone</FieldLabel>
								<FieldDescription>
									A change applies to new answers. Earlier answers stay the same.
								</FieldDescription>
							</FieldContent>
							<TimeZoneSelect
								id={`${id}-zone`}
								value={timeZone ?? "UTC"}
								zones={zones}
								savesOnChange
								disabled={busy}
								onChange={onChangeTimeZone}
							/>
						</Field>
					</FieldGroup>
					{offerSuggestion && (
						<p className="flex flex-wrap items-center gap-2 text-sm wrap-anywhere text-muted-foreground">
							Your browser uses {suggestion}.
							<Button
								variant="outline"
								size="sm"
								disabled={busy}
								data-agent-confirm={`Saves ${suggestion} as your time zone.`}
								onClick={() => onChangeTimeZone(suggestedTimeZone)}
							>
								Use {suggestion}
							</Button>
						</p>
					)}
					{saveFailed && (
						<p className="text-sm text-destructive" role="alert">
							We could not save your time zone. Try again.
						</p>
					)}
				</>
			)}
		</Section>
	);
}
