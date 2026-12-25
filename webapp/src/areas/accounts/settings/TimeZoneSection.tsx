import { useId } from "react";

import { TimeZoneCombobox } from "@/components/common/TimeZoneCombobox";
import { Button } from "@/components/ui/button";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Skeleton } from "@/components/ui/skeleton";
import { Spinner } from "@/components/ui/spinner";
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
	error?: boolean;
	onChangeTimeZone: (timeZone: string) => void;
}

/** The zone for the dates in the conversation and in a role-change email. */
export function TimeZoneSection({
	timeZone,
	suggestedTimeZone,
	zones,
	loading = false,
	pending = false,
	error = false,
	onChangeTimeZone,
}: TimeZoneSectionProps) {
	const id = useId();
	const showSpinner = usePendingSpinner(pending);
	const busy = pending || showSpinner;
	const offerSuggestion = timeZone === undefined && suggestedTimeZone !== "UTC";
	return (
		<section className="space-y-4" aria-labelledby={`${id}-heading`}>
			<div className="space-y-1">
				<div className="flex flex-wrap items-center gap-x-3 gap-y-1">
					<h2 id={`${id}-heading`} className="text-xl font-semibold">
						Time zone
					</h2>
					<p role="status" className="flex items-center gap-2 text-sm text-muted-foreground">
						{showSpinner && (
							<>
								<Spinner />
								Saving…
							</>
						)}
					</p>
				</div>
				<p className="text-sm text-muted-foreground">
					Hephaestus uses your time zone for the dates in your conversation with Hephaestus. It also
					sets the time in an email about a change to your role. Until you choose one, it uses UTC.
				</p>
			</div>
			{loading ? (
				<div className="space-y-2" aria-hidden>
					<Skeleton className="h-4 w-32" />
					<Skeleton className="h-10 w-full" />
				</div>
			) : (
				<>
					<Field orientation="responsive">
						<FieldContent>
							<FieldLabel htmlFor={`${id}-zone`}>Time zone</FieldLabel>
							<FieldDescription>
								A change applies to new answers. It does not change an answer that Hephaestus
								already gave.
							</FieldDescription>
						</FieldContent>
						<TimeZoneCombobox
							id={`${id}-zone`}
							value={timeZone ?? "UTC"}
							zones={zones}
							savesOnChange
							disabled={busy}
							onChange={onChangeTimeZone}
						/>
					</Field>
					{offerSuggestion && (
						<p className="flex flex-wrap items-center gap-2 text-sm text-muted-foreground">
							Your browser reports {suggestedTimeZone}.
							<Button
								variant="outline"
								size="sm"
								disabled={busy}
								data-agent-confirm={`Saves ${suggestedTimeZone} as your time zone.`}
								onClick={() => onChangeTimeZone(suggestedTimeZone)}
							>
								Use {suggestedTimeZone}
							</Button>
						</p>
					)}
					{error && (
						<p className="text-sm text-destructive" role="alert">
							We could not save your time zone. Try again.
						</p>
					)}
				</>
			)}
		</section>
	);
}
