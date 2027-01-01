import { Link } from "@tanstack/react-router";
import { AlertCircleIcon, LockIcon, RefreshCwIcon, SearchXIcon } from "lucide-react";

import { EmptyState } from "@/components/patterns/status/EmptyState";
import { Button, buttonVariants } from "@/components/ui/button";
import { copyToClipboard } from "@/lib/clipboard";
import { PROBLEM_COPY } from "@/lib/problem-detail";

/** Why the page cannot be shown. Only a failed load offers a retry, and only where one can help. */
export type PageErrorProps =
	| { cause: "not-found" }
	| { cause: "no-access" }
	| { cause: "failed"; onRetry?: () => void; reference?: string }
	/** The page's code did not load, most often because a newer build replaced it; a reload can load it. */
	| { cause: "outdated"; onReload: () => void };

const NOT_FOUND = PROBLEM_COPY["not-found"];
const NO_ACCESS = PROBLEM_COPY["no-access"];

function copyOf(props: PageErrorProps) {
	switch (props.cause) {
		case "not-found": {
			return {
				icon: <SearchXIcon />,
				title: NOT_FOUND.retitle("this page"),
				// Not the shared `next`, which says to go back: this page offers the home page instead.
				description: "It may have been deleted or moved. Go to the home page to continue.",
			};
		}
		case "no-access": {
			return {
				icon: <LockIcon />,
				title: NO_ACCESS.retitle("this page"),
				description: NO_ACCESS.next,
			};
		}
		case "outdated": {
			return {
				icon: <RefreshCwIcon />,
				title: "This page needs a reload",
				description:
					"Hephaestus may have been updated since you opened this page. Reload it for the latest version.",
			};
		}
		case "failed": {
			return {
				icon: <AlertCircleIcon />,
				title: "Couldn’t load this page",
				// A failure that a retry cannot fix, such as a refused request, sends the reader on instead.
				description:
					props.onRetry === undefined
						? "Go to the home page to continue. If it keeps failing, contact your instance operator."
						: "Try again. If it keeps failing, contact your instance operator.",
			};
		}
	}
}

/**
 * A page that cannot be shown, in place of its content: the cause, what to do, and a way on.
 *
 * **Use it** when the whole page is missing, refused, failed or outdated.
 * **Not for** one region that failed while the rest of the page stands: use `QueryErrorAlert` in that region.
 *
 * Retry appears only on a failed load that running the page again can fix. A failed request names its
 * reference, which the reader can copy for the operator. The title is the heading of the page. A caller
 * announces an error as an alert. A missing page is not an error and is not announced.
 */
export function PageError(props: PageErrorProps) {
	const onRetry = props.cause === "failed" ? props.onRetry : undefined;
	const onReload = props.cause === "outdated" ? props.onReload : undefined;
	const reference = props.cause === "failed" ? props.reference : undefined;
	return (
		<EmptyState
			variant="plain"
			headingLevel={1}
			{...copyOf(props)}
			action={
				<div className="flex flex-col items-center gap-3">
					<div className="flex flex-wrap justify-center gap-2">
						{onRetry && <Button onClick={onRetry}>Retry</Button>}
						{onReload && <Button onClick={onReload}>Reload page</Button>}
						<Link
							to="/"
							className={buttonVariants({ variant: onRetry || onReload ? "outline" : "default" })}
						>
							Go to the home page
						</Link>
					</div>
					{reference !== undefined && (
						// The first eight characters are enough to read out; the copy is the whole reference.
						<p className="flex items-center gap-1 text-sm text-muted-foreground">
							Reference <span className="font-mono">{reference.slice(0, 8)}</span>
							<Button
								variant="ghost"
								size="sm"
								onClick={() => {
									copyToClipboard(reference, "Reference copied");
								}}
							>
								Copy reference
							</Button>
						</p>
					)}
				</div>
			}
		/>
	);
}
