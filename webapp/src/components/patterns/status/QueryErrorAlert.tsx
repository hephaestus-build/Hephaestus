import { AlertCircleIcon, InfoIcon, LockIcon, SearchXIcon } from "lucide-react";
import type * as React from "react";

import { Alert, AlertAction, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import {
	PROBLEM_COPY,
	type ProblemCopy,
	type ProblemKind,
	problemDetailOf,
	problemIsRetryable,
	problemKindOf,
	problemStatusOf,
} from "@/lib/problem-detail";

export type ReadRetry =
	| { onRetry?: undefined; pending?: undefined }
	| { onRetry?: () => void; pending: boolean };

export type QueryErrorAlertProps = ReadRetry & {
	error: unknown;
	title: string;
	/** What Retry loads again. Names the button on a page where more than one read can fail. */
	retrySubject?: string;
	retryDisabled?: boolean;
	/**
	 * A `useFocusOnLeave` ref for Retry. Bound for the button's whole life: unbinding a focused
	 * button reads as the button leaving and moves focus.
	 */
	retryRef?: React.Ref<HTMLButtonElement>;
	className?: string;
};

interface ErrorLook {
	icon: React.ReactNode;
	variant: "destructive" | "warning";
	/** The status already says everything, so the server's wording is not shown. */
	ignoreDetail?: boolean;
}

const LOOK = {
	"no-answer": { icon: <AlertCircleIcon />, variant: "destructive" },
	"signed-out": { icon: <LockIcon />, variant: "warning", ignoreDetail: true },
	"no-access": { icon: <LockIcon />, variant: "destructive" },
	"not-found": { icon: <SearchXIcon />, variant: "destructive" },
	conflict: { icon: <InfoIcon />, variant: "warning" },
	"rate-limited": { icon: <InfoIcon />, variant: "warning" },
	server: { icon: <AlertCircleIcon />, variant: "destructive" },
	rejected: { icon: <AlertCircleIcon />, variant: "destructive" },
} satisfies Record<ProblemKind, ErrorLook>;

function classifyError(status: number | undefined): ErrorLook & ProblemCopy {
	const kind = problemKindOf(status);
	return { ...LOOK[kind], ...PROBLEM_COPY[kind] };
}

const LOAD_TITLE = /^(?:(?:Hephaestus|We) could not|Couldn’t) load (?<what>.+)$/u;

/**
 * The server's generic not-found detail (`EntityNotFoundException`). The title already says "We
 * could not find X" and the 404 line says what to do, so repeating it would say the same thrice.
 */
const GENERIC_NOT_FOUND = /^We could not find that\b.*\bIt may have been deleted\b/u;

/**
 * A detail that names a Java type (`de.tum.….ReviewJobInput`) is the server's diagnostics, not
 * wording it chose for the reader, who can do nothing with it. The status's own cause stands in.
 */
const INTERNAL_DETAIL = /\b(?:[a-z][\da-z_]*\.){2,}[A-Z][\w$]*/u;

function describe(lead: string, next: string): string {
	if (lead.length === 0 || lead === next) {
		return next;
	}
	// A lead that already says what to do must not be followed by a second instruction.
	if (/\btry again\b/iu.test(lead)) {
		return lead;
	}
	return /[.!?]$/u.test(lead) ? `${lead} ${next}` : `${lead}. ${next}`;
}

/**
 * A read or a write that failed, in the place where its result would stand: what happened, what to do, and Retry where a retry can help.
 *
 * **Use it** in each region that loads over the network, and beside a form whose save failed. The caller gives the title, because only the caller knows what the reader was doing.
 * **Not for** a page that cannot be shown at all: use `PageError`. Not for a field the reader filled in wrongly: use the field's error and `FormErrorSummary`.
 *
 * The HTTP status sets the tone, the guidance and whether Retry is offered. A 403 or a 404 changes the title,
 * because neither is a failed load. The server's `detail` leads when it says something the reader can use.
 * A pending Retry keeps its focus until the read settles. It always arrives as an alert.
 */
export function QueryErrorAlert({
	error,
	title,
	onRetry,
	pending = false,
	retrySubject,
	retryDisabled,
	retryRef,
	className,
}: QueryErrorAlertProps) {
	const status = problemStatusOf(error);
	const { icon, cause, next, variant, retitle, ignoreDetail } = classifyError(status);
	const raw = ignoreDetail === true ? "" : problemDetailOf(error, "").trim();
	const detail =
		(status === 404 && GENERIC_NOT_FOUND.test(raw)) || INTERNAL_DETAIL.test(raw) ? "" : raw;
	const showRetry = onRetry != null && (pending || problemIsRetryable(error));
	const retryLabel = pending ? "Retrying…" : "Retry";
	const what = LOAD_TITLE.exec(title)?.groups?.what;
	const shownTitle = what != null && retitle != null ? retitle(what) : title;

	return (
		<Alert variant={variant} urgent className={className}>
			{icon}
			<AlertTitle className="min-w-0 break-words">{shownTitle}</AlertTitle>
			<AlertDescription className="min-w-0 break-words">
				{describe(detail || (cause ?? ""), next)}
			</AlertDescription>
			{showRetry && (
				<AlertAction>
					<Button
						ref={retryRef}
						pending={pending}
						disabled={retryDisabled}
						focusableWhenDisabled={retryDisabled}
						type="button"
						variant="outline"
						size="sm"
						aria-label={retrySubject === undefined ? undefined : `${retryLabel} (${retrySubject})`}
						onClick={onRetry}
					>
						{retryLabel}
					</Button>
				</AlertAction>
			)}
		</Alert>
	);
}
