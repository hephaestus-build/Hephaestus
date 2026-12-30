import { CheckIcon } from "lucide-react";

import { cn } from "cn";
import { CurrentList, CurrentListItem } from "@/components/ui/current-list";

export interface StepIndicatorProps {
	/** The names of the steps, in order. */
	steps: readonly string[];
	/** The step that is open, counted from 1. */
	current: number;
}

/** Where a person is in a sequence of steps. */
export function StepIndicator({ steps, current: currentStep }: StepIndicatorProps) {
	return (
		<CurrentList
			currentId={String(currentStep)}
			kind="step"
			render={<ol aria-label="Steps" className="flex items-center gap-2" />}
		>
			{steps.map((label, index) => {
				const stepNumber = index + 1;
				const isCompleted = stepNumber < currentStep;

				return (
					<CurrentListItem
						key={label}
						render={<li className="group/step flex items-center gap-2" />}
						itemId={String(stepNumber)}
					>
						<span
							className={cn(
								"flex size-6 shrink-0 items-center justify-center rounded-full text-xs font-medium",
								isCompleted && "bg-primary text-primary-foreground",
								!isCompleted &&
									"border border-muted-foreground/30 text-muted-foreground group-data-current/step:border-2 group-data-current/step:border-primary group-data-current/step:text-primary",
							)}
						>
							{isCompleted ? (
								<>
									<CheckIcon className="size-3.5" aria-hidden="true" />
									<span className="sr-only">
										Step {stepNumber}: {label}, completed
									</span>
								</>
							) : (
								<>
									<span aria-hidden="true">{stepNumber}</span>
									<span className="sr-only">
										Step {stepNumber}: {label}
									</span>
								</>
							)}
						</span>
						<span
							aria-hidden
							className="hidden text-sm text-muted-foreground group-data-current/step:font-medium group-data-current/step:text-foreground sm:inline"
						>
							{label}
						</span>
						{index < steps.length - 1 && (
							<span
								className={cn(
									"h-px w-6 sm:w-8",
									isCompleted ? "bg-primary" : "bg-muted-foreground/30",
								)}
							/>
						)}
					</CurrentListItem>
				);
			})}
		</CurrentList>
	);
}
